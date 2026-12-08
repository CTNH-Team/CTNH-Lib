package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 世界辐射场：把"一堆点源"离散成"每个 16³ 子区块六个方向的向量"，供实体按需采样。
 *
 * <p>
 * 三个刻意的设计：
 *
 * <ol>
 * <li><b>只为有活体实体的子区块算</b>。没有任何生物的地方不需要场——这是把 O(世界) 降到 O(身边) 的关键。
 * 方块/机器将来要读场时，再用显式请求补算，而不是全图铺开。</li>
 * <li><b>独立工作线程</b>。主线程只做快照（纯数据），worker 算完把结果丢回主线程队列，apply 时再写进
 * 缓存。主线程全程不碰世界。</li>
 * <li><b>TTL 而不是失效通知</b>。源变化不需要广播：向量 40 tick 自然过期，重算即可。少一套一致性协议。</li>
 * </ol>
 *
 * <p>
 * 采样（{@link #sampleSvPerHour}）做的是：把每个方向的活度按"到源的距离 vs 到眼睛的距离"重新标定，然后
 * 乘以 γ/中子的品质因数。射线屏蔽是下一步的事，目前"隔墙"不衰减。
 */
public final class RadiationField {

    /** 单次任务最多算多少个子区块，防止异常情况把队列打爆。 */
    private static final int MAX_KEYS_PER_JOB = 512;

    private record SourceData(UUID id, double x, double y, double z, double xRayBq, double neutronBq) {}

    private record Job(ResourceKey<Level> dim, List<SourceData> sources, long[] keys, int radius, long ttl,
                       long tick) {}

    private static final Map<ResourceKey<Level>, RadiationField> BY_DIM = new ConcurrentHashMap<>();

    private static final LinkedBlockingQueue<Job> JOBS = new LinkedBlockingQueue<>();
    private static final Queue<Runnable> MAIN_TASKS = new ConcurrentLinkedQueue<>();
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static Thread worker;

    public static RadiationField get(ServerLevel level) {
        return BY_DIM.computeIfAbsent(level.dimension(), ignored -> new RadiationField());
    }

    public static void unload(Level level) {
        BY_DIM.remove(level.dimension());
    }

    public static void startWorker() {
        if (!RUNNING.compareAndSet(false, true)) return;
        worker = new Thread(RadiationField::workerLoop, "ctnhlib-radiation-field");
        worker.setDaemon(true);
        worker.start();
    }

    public static void stopWorker() {
        if (!RUNNING.compareAndSet(true, false)) return;
        JOBS.clear();
        MAIN_TASKS.clear();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        BY_DIM.clear();
    }

    public static boolean isWorkerRunning() {
        return RUNNING.get();
    }

    private final Map<Long, SubChunkRadVector> vectors = new ConcurrentHashMap<>();

    private RadiationField() {}

    /**
     * 提交一次场计算。主线程调用，只做数据快照。
     *
     * @param sources 活跃源
     * @param keys    需要计算的子区块键
     */
    public void submit(ServerLevel level, List<RadiationSource> sources, Set<Long> keys, long now) {
        if (!RUNNING.get()) return;
        if (sources.isEmpty() || keys.isEmpty()) {
            vectors.clear();
            return;
        }
        if (keys.size() > MAX_KEYS_PER_JOB) {
            keys = new HashSet<>(keys).stream().limit(MAX_KEYS_PER_JOB)
                    .collect(java.util.stream.Collectors.toCollection(HashSet::new));
        }

        List<SourceData> snapshot = new ArrayList<>(sources.size());
        for (RadiationSource source : sources) {
            Vec3 center = source.emissionCenter();
            snapshot.add(new SourceData(source.id(), center.x, center.y, center.z,
                    source.profile().xRayActivityBq(), source.profile().neutronActivityBq()));
        }

        long[] keyArray = new long[keys.size()];
        int index = 0;
        for (long key : keys) keyArray[index++] = key;

        JOBS.offer(new Job(level.dimension(), snapshot, keyArray,
                RadiationConfig.maxSourceRadiusM(),
                RadiationConfig.chunkVectorTtlTicks(),
                now));
    }

    /** 主线程每 tick 调用：把 worker 算好的结果写进缓存并清掉过期的。 */
    public static void drainMainThreadTasks() {
        Runnable task;
        while ((task = MAIN_TASKS.poll()) != null) {
            try {
                task.run();
            } catch (RuntimeException broken) {
                // 单次 apply 失败不能让整个场停摆。
            }
        }
    }

    @Nullable
    public SubChunkRadVector get(int blockX, int blockY, int blockZ) {
        return vectors.get(SubChunkRadVector.keyOf(blockX, blockY, blockZ));
    }

    public int size() {
        return vectors.size();
    }

    /**
     * 一处位置由世界源贡献的剂量率（Sv/h）。没有可用向量时返回 0。
     *
     * <p>
     * 距离重标定：向量记录的是"apex 到源的加权中心"，实际采样点（眼睛）与 apex 不同，所以按
     * {@code (tipApexDist²+1)/(tipEyeDist²+1)} 把活度换算到采样点；这是 1/d² 的近似保留，不是精确积分。
     *
     * <p>
     * 每个方向再做一次体素射线，按沿途方块的 μ 累加得到 {@code exp(-Σμ)} 的透过率——这就是"躲在铅墙后面"
     * 生效的地方。最多 6 条射线/玩家/采样周期，且直接复用 {@link ShieldingResolver} 的方块系数缓存。
     */
    public double sampleSvPerHour(ServerLevel level, Vec3 eye, long now) {
        SubChunkRadVector vector = vectors.get(SubChunkRadVector.keyOf(
                (int) Math.floor(eye.x), (int) Math.floor(eye.y), (int) Math.floor(eye.z)));
        if (vector == null || vector.isEmpty() || vector.isExpired(now)) return 0.0D;

        double gyPerBqSecond = RadiationConfig.gyPerBqSecond();
        if (!(gyPerBqSecond > 0.0D)) return 0.0D;
        RadiationQuality quality = RadiationQuality.DEFAULT;

        double svPerSecond = 0.0D;
        for (int dir = 0; dir < SubChunkRadVector.DIR_COUNT; dir++) {
            double xRayBq = vector.xRayBq[dir];
            double neutronBq = vector.neutronBq[dir];
            if (!(xRayBq > 0.0D) && !(neutronBq > 0.0D)) continue;

            Vec3 tip = vector.tip[dir];
            double scale = (vector.tipApexDist2[dir] + 1.0D) / (tip.distanceToSqr(eye) + 1.0D);
            ShieldingResolver.Attenuation attenuation = ShieldingResolver.cast(level, eye, tip);
            svPerSecond += xRayBq * scale * gyPerBqSecond * quality.xRay() * attenuation.xRayPass() +
                    neutronBq * scale * gyPerBqSecond * quality.neutron() * attenuation.neutronPass();
        }
        return svPerSecond * RadiationUnits.SECONDS_PER_HOUR;
    }

    /** 半径内候选源 + 它到采样点的距离平方。 */
    private record Near(RadiationSource source, double distSq) {}

    /**
     * 直接对**附近的活跃源**逐个采样（当前实体剂量的正式路径）。
     *
     * <p>
     * 为什么不用子区块向量：16³ 的粒度表达不了"东西就在脚下"这种几何。源和玩家跨过 16 的边界就完全没有
     * 贡献，丢在 17 格外和丢在 1 格内在旧实现里是"有/无"的差别——这是手感上最刺眼的错误。
     *
     * <p>
     * 这里逐源计算 {@code 1/(d²+1)}，按距离取最近的 {@link RadiationConfig#nearFieldMaxSources()} 个做
     * 体素射线屏蔽，剩下的（更远的）只按距离衰减累计。β 在近距离按 {@code inventory_beta_pass} 计入
     * （β 的空气射程只有几米，远处本来就会被吸收，所以向量路径不计它）；α 只有在
     * {@code inventory_alpha_pass} 非 0 时才贡献。
     */
    public double sampleDirectSvPerHour(ServerLevel level, Vec3 eye, List<RadiationSource> sources, long now) {
        if (sources.isEmpty()) return 0.0D;
        double gyPerBqSecond = RadiationConfig.gyPerBqSecond();
        if (!(gyPerBqSecond > 0.0D)) return 0.0D;

        double radius = RadiationConfig.maxSourceRadiusM();
        double radiusSq = radius * radius;
        List<Near> nearby = new ArrayList<>();
        for (RadiationSource source : sources) {
            double distSq = source.emissionCenter().distanceToSqr(eye);
            if (distSq > radiusSq) continue;
            nearby.add(new Near(source, distSq));
        }
        if (nearby.isEmpty()) return 0.0D;
        nearby.sort(java.util.Comparator.comparingDouble(Near::distSq));

        RadiationQuality quality = RadiationQuality.DEFAULT;
        double betaPass = RadiationConfig.inventoryBetaPass();
        double alphaPass = RadiationConfig.inventoryAlphaPass();
        int limit = Math.min(nearby.size(), RadiationConfig.nearFieldMaxSources());

        double svPerSecond = 0.0D;
        for (int index = 0; index < limit; index++) {
            Near entry = nearby.get(index);
            RadiationProfile profile = entry.source().profile();
            double falloff = 1.0D / (entry.distSq() + 1.0D);
            ShieldingResolver.Attenuation attenuation = ShieldingResolver.cast(level, eye,
                    entry.source().emissionCenter());

            double xRay = profile.xRayActivityBq() * falloff * gyPerBqSecond * quality.xRay() * attenuation.xRayPass();
            double alpha = profile.alphaActivityBq() * falloff * gyPerBqSecond * quality.alpha() * alphaPass *
                    attenuation.xRayPass();
            double beta = profile.betaActivityBq() * falloff * gyPerBqSecond * quality.beta() * betaPass *
                    attenuation.xRayPass();
            double neutron = profile.neutronActivityBq() * falloff * gyPerBqSecond * quality.neutron() *
                    attenuation.neutronPass();
            svPerSecond += xRay + alpha + beta + neutron;
        }
        return svPerSecond * RadiationUnits.SECONDS_PER_HOUR;
    }

    private void apply(Map<Long, SubChunkRadVector> updates, long now) {
        vectors.values().removeIf(vector -> vector.isExpired(now));
        if (updates.isEmpty()) {
            vectors.clear();
            return;
        }
        vectors.putAll(updates);
    }

    // ---- worker ----------------------------------------------------------------

    private static void workerLoop() {
        while (RUNNING.get()) {
            try {
                Job job = JOBS.take();
                Map<Long, SubChunkRadVector> updates = compute(job);
                RadiationField field = BY_DIM.get(job.dim());
                if (field == null) continue;
                MAIN_TASKS.offer(() -> field.apply(updates, job.tick()));
            } catch (InterruptedException interrupted) {
                if (!RUNNING.get()) return;
            } catch (RuntimeException broken) {
                // 单次任务失败不影响后续任务。
            }
        }
    }

    private static Map<Long, SubChunkRadVector> compute(Job job) {
        Map<Long, SubChunkRadVector> updates = new java.util.HashMap<>();
        int radius = job.radius();
        double radiusSq = (double) radius * radius;

        for (long key : job.keys()) {
            int cx = SubChunkRadVector.unpackCx(key);
            int cy = SubChunkRadVector.unpackCy(key);
            int cz = SubChunkRadVector.unpackCz(key);
            double apexX = cx * 16.0D + 8.0D;
            double apexY = cy * 16.0D + 8.0D;
            double apexZ = cz * 16.0D + 8.0D;

            Accumulator accumulator = null;
            for (SourceData source : job.sources()) {
                double dx = source.x() - apexX;
                double dy = source.y() - apexY;
                double dz = source.z() - apexZ;
                if (dx * dx + dy * dy + dz * dz > radiusSq) continue;
                if (accumulator == null) accumulator = new Accumulator(apexX, apexY, apexZ);
                accumulator.contribute(source);
            }
            if (accumulator != null) {
                updates.put(key, accumulator.toVector(job.tick(), job.ttl()));
            }
        }
        return updates;
    }

    /** 单方向累加器：活度按 1/(d²+1) 衰减后按主轴分桶，并记录活度加权中心。 */
    private static final class Accumulator {

        private final double apexX;
        private final double apexY;
        private final double apexZ;

        private final double[] sumXRay = new double[SubChunkRadVector.DIR_COUNT];
        private final double[] sumNeutron = new double[SubChunkRadVector.DIR_COUNT];
        private final double[] weightSum = new double[SubChunkRadVector.DIR_COUNT];
        private final double[] weightedX = new double[SubChunkRadVector.DIR_COUNT];
        private final double[] weightedY = new double[SubChunkRadVector.DIR_COUNT];
        private final double[] weightedZ = new double[SubChunkRadVector.DIR_COUNT];
        private final Set<UUID> processed = new HashSet<>();
        private double maxBq;

        private Accumulator(double apexX, double apexY, double apexZ) {
            this.apexX = apexX;
            this.apexY = apexY;
            this.apexZ = apexZ;
        }

        private void contribute(SourceData source) {
            if (!processed.add(source.id())) return;
            double dx = source.x() - apexX;
            double dy = source.y() - apexY;
            double dz = source.z() - apexZ;
            double falloff = 1.0D / (dx * dx + dy * dy + dz * dz + 1.0D);
            double xRay = source.xRayBq() * falloff;
            double neutron = source.neutronBq() * falloff;
            if (!(xRay > 0.0D) && !(neutron > 0.0D)) return;
            int dir = SubChunkRadVector.classify(dx, dy, dz);
            sumXRay[dir] += xRay;
            sumNeutron[dir] += neutron;
            double weight = xRay + neutron;
            weightSum[dir] += weight;
            weightedX[dir] += source.x() * weight;
            weightedY[dir] += source.y() * weight;
            weightedZ[dir] += source.z() * weight;
            if (weight > maxBq) maxBq = weight;
        }

        private SubChunkRadVector toVector(long tick, long ttl) {
            SubChunkRadVector vector = new SubChunkRadVector();
            vector.apexX = apexX;
            vector.apexY = apexY;
            vector.apexZ = apexZ;
            vector.maxBq = maxBq;
            vector.computedTick = tick;
            vector.ttlTicks = ttl;
            for (int dir = 0; dir < SubChunkRadVector.DIR_COUNT; dir++) {
                vector.xRayBq[dir] = sumXRay[dir];
                vector.neutronBq[dir] = sumNeutron[dir];
                if (weightSum[dir] > 0.0D) {
                    double tx = weightedX[dir] / weightSum[dir];
                    double ty = weightedY[dir] / weightSum[dir];
                    double tz = weightedZ[dir] / weightSum[dir];
                    vector.tip[dir] = new Vec3(tx, ty, tz);
                    double dax = tx - apexX;
                    double day = ty - apexY;
                    double daz = tz - apexZ;
                    vector.tipApexDist2[dir] = dax * dax + day * day + daz * daz;
                } else {
                    double[] normal = SubChunkRadVector.DIR_NORMALS[dir];
                    vector.tip[dir] = new Vec3(apexX + normal[0], apexY + normal[1], apexZ + normal[2]);
                    vector.tipApexDist2[dir] = 1.0D;
                }
            }
            return vector;
        }
    }
}
