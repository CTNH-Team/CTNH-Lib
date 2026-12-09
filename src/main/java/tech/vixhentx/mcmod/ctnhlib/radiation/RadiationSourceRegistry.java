package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每个维度的世界辐射源表 + 区块扫描 + 污染沉积。
 *
 * <p>
 * 三种来源的分工：
 *
 * <ul>
 * <li><b>放置方块</b>：玩家/实体放下的放射性方块由 {@link RadiationWorldEvents} 立即登记；其余已经存在的
 * 方块由"玩家附近区块扫描"补上。区块卸载时撤掉该区块的源。</li>
 * <li><b>掉落物</b>：实体加入/离开时登记/撤销，坐标每个世界周期同步一次。</li>
 * <li><b>容器内容</b>：尚未实现（需要周期性重扫），留待后续。</li>
 * </ul>
 *
 * <p>
 * 扫描只围绕玩家：场本来只为玩家所在子区块计算，没人去的区块扫了也没用。候选区块按"到玩家的距离"从近到远
 * 编号，每 5 tick 消耗一个预算，因此跨维度/传送之后的辐射覆盖能在几秒内恢复，而不是排几分钟队。
 *
 * <p>
 * 每个 section 先用 {@code LevelChunkSection#maybeHas} 让对方用调色板判断"这 16³ 里到底有没有放射性方块"，
 * 绝大多数 section 会在不读任何方块的情况下被排掉；只有命中的才逐格取状态。
 */
public final class RadiationSourceRegistry {

    private static final Map<ServerLevel, RadiationSourceRegistry> BY_LEVEL = new ConcurrentHashMap<>();

    public static RadiationSourceRegistry get(ServerLevel level) {
        return BY_LEVEL.computeIfAbsent(level, ignored -> new RadiationSourceRegistry());
    }

    public static void unload(ServerLevel level) {
        BY_LEVEL.remove(level);
    }

    public static void unloadAll() {
        BY_LEVEL.clear();
    }

    private final Map<BlockPos, RadiationSource> blockSources = new HashMap<>();
    private final Map<UUID, RadiationSource> itemSources = new HashMap<>();
    /** chunkKey → 该区块内的方块源坐标。区块卸载时按区块取，避免遍历全部源。 */
    private final Map<Long, Set<BlockPos>> blockSourcesByChunk = new HashMap<>();

    /** 已经扫过的区块（卸载时清除），防止同一区块反复扫。 */
    private final Set<Long> scannedChunks = new HashSet<>();

    /** 玩家半径内的候选偏移，按距离从近到远排好序（玩家脚下那一格优先）。 */
    private static final int MAX_PLAYER_RADIUS = 16;
    private static final int[][] PLAYER_OFFSETS = buildPlayerOffsets();

    /** 一次区块扫描的结果，供 {@code /ctnh radiation scan} 之类的人工排查使用。 */
    public record ScanReport(int radioactiveBlocks, int registeredSources, double totalBq, double threshold) {}

    private RadiationSourceRegistry() {}

    private static int[][] buildPlayerOffsets() {
        List<int[]> offsets = new ArrayList<>();
        for (int dz = -MAX_PLAYER_RADIUS; dz <= MAX_PLAYER_RADIUS; dz++) {
            for (int dx = -MAX_PLAYER_RADIUS; dx <= MAX_PLAYER_RADIUS; dx++) {
                offsets.add(new int[] { dx, dz });
            }
        }
        offsets.sort(java.util.Comparator.comparingInt(offset -> offset[0] * offset[0] + offset[1] * offset[1]));
        return offsets.toArray(new int[0][]);
    }

    // ---- 区块扫描 ----------------------------------------------------------------

    /** 区块卸载：撤掉该区块内的方块源，并允许下次靠近时重新扫描。 */
    public synchronized void untrackChunk(ChunkPos pos) {
        long key = pos.toLong();
        scannedChunks.remove(key);
        Set<BlockPos> inChunk = blockSourcesByChunk.remove(key);
        if (inChunk != null) {
            for (BlockPos sourcePos : inChunk) {
                blockSources.remove(sourcePos);
            }
        }
    }

    /**
     * 只扫描**玩家附近**尚未扫过的区块，按距离从近到远，最多 {@code budget} 个。
     *
     * <p>
     * 早先版本是"区块加载就排队、按 FIFO 每 5 tick 扫 2 个"：跨维度回来时一屏上千个区块要几十分钟才扫完，
     * 而离玩家很远的区块其实永远不会被采样。改成围绕玩家取候选之后，一次维度切换的辐射覆盖恢复时间是
     * "几秒"（半径 4 → 81 个候选区块 / 预算 8 ≈ 10 个世界周期 ≈ 2.5 s）。
     *
     * <p>
     * 代价是"玩家不在场时不扫描"——这正是想要的：没人就不需要算。
     */
    public int scanAroundPlayers(ServerLevel level, int budget) {
        if (!RadiationConfig.worldSourcesEnabled()) return 0;
        List<ServerPlayer> players = level.players();
        if (players.isEmpty()) return 0;

        int radius = RadiationConfig.chunksPerPlayerRadius();
        int scanned = 0;
        for (int[] offset : PLAYER_OFFSETS) {
            if (Math.abs(offset[0]) > radius || Math.abs(offset[1]) > radius) continue;
            for (ServerPlayer player : players) {
                if (scanned >= budget) return scanned;
                ChunkPos pos = new ChunkPos((player.getBlockX() >> 4) + offset[0],
                        (player.getBlockZ() >> 4) + offset[1]);
                if (!markScanned(pos)) continue;
                scanChunk(level, pos);
                scanned++;
            }
        }
        return scanned;
    }

    /** 标记为已扫描；已经扫过返回 false。 */
    private synchronized boolean markScanned(ChunkPos pos) {
        return scannedChunks.add(pos.toLong());
    }

    /**
     * 立即扫描一个区块（不排队、不走预算），并返回明细。
     *
     * <p>
     * 给命令用的同步入口：玩家放了一个方块却看不到源时，可以立刻知道"到底扫到了几个放射性方块、
     * 为什么没登记"（通常是活度低于 {@link RadiationConfig#worldSourceMinBq()}）。
     */
    public ScanReport scanChunkNow(ServerLevel level, ChunkPos pos) {
        return scanChunk(level, pos);
    }

    private ScanReport scanChunk(ServerLevel level, ChunkPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk == null) {
            synchronized (this) {
                scannedChunks.remove(pos.toLong());
            }
            return new ScanReport(0, 0, 0.0D, RadiationConfig.worldSourceMinBq());
        }
        long now = level.getGameTime();
        LevelChunkSection[] sections = chunk.getSections();
        int minSection = chunk.getMinSection();
        int baseX = pos.getMinBlockX();
        int baseZ = pos.getMinBlockZ();
        double threshold = RadiationConfig.worldSourceMinBq();
        int found = 0;
        int registered = 0;
        double totalBq = 0.0D;

        for (int index = 0; index < sections.length; index++) {
            LevelChunkSection section = sections[index];
            if (section == null || section.hasOnlyAir()) continue;
            if (!section.maybeHas(MaterialRadiationBinding::isRadioactiveState)) continue;
            int baseY = (minSection + index) << 4;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState state = section.getBlockState(x, y, z);
                        if (state.isAir()) continue;
                        RadiationProfile profile = MaterialRadiationBinding.profileOf(state, now);
                        if (profile == null) continue;
                        found++;
                        double bq = profile.totalActivityBq();
                        totalBq += bq;
                        if (bq < threshold) continue;
                        BlockPos sourcePos = new BlockPos(baseX + x, baseY + y, baseZ + z);
                        registerBlock(sourcePos, profile, now);
                        registered++;
                    }
                }
            }
        }
        return new ScanReport(found, registered, totalBq, threshold);
    }

    // ---- 源的登记与撤销 ------------------------------------------------------------

    public synchronized void registerBlock(BlockPos pos, RadiationProfile profile, long now) {
        if (profile == null || profile.isEmpty()) return;
        if (profile.totalActivityBq() < RadiationConfig.worldSourceMinBq()) return;
        BlockPos immutable = pos.immutable();
        blockSources.put(immutable, new RadiationSource(RadiationSource.Kind.BLOCK, immutable, profile, now, null));
        blockSourcesByChunk.computeIfAbsent(chunkKeyOf(immutable), ignored -> new HashSet<>()).add(immutable);
    }

    public synchronized void removeBlock(BlockPos pos) {
        RadiationSource removed = blockSources.remove(pos);
        if (removed == null) return;
        long key = chunkKeyOf(removed.pos());
        Set<BlockPos> inChunk = blockSourcesByChunk.get(key);
        if (inChunk != null) {
            inChunk.remove(removed.pos());
            if (inChunk.isEmpty()) blockSourcesByChunk.remove(key);
        }
    }

    private static long chunkKeyOf(BlockPos pos) {
        return ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
    }

    public synchronized void registerItemEntity(UUID entityId, BlockPos pos, RadiationProfile profile, long now) {
        if (profile == null || profile.isEmpty()) return;
        // 掉落物用独立门槛：它有真实坐标、会吃 1/d² 衰减，不会像背包那样无限叠加。
        if (profile.totalActivityBq() < RadiationConfig.droppedItemMinBq()) return;
        itemSources.put(entityId,
                new RadiationSource(RadiationSource.Kind.ITEM_ENTITY, pos, profile, now, entityId));
    }

    public synchronized void removeItemEntity(UUID entityId) {
        itemSources.remove(entityId);
    }

    public synchronized void moveItemEntity(UUID entityId, BlockPos pos) {
        RadiationSource source = itemSources.get(entityId);
        if (source == null) return;
        if (source.pos().equals(pos)) return;
        itemSources.put(entityId, new RadiationSource(RadiationSource.Kind.ITEM_ENTITY, pos,
                source.profile(), source.createdTick(), entityId));
    }

    /**
     * 把掉落物源的坐标同步到实体当前位置；实体消失则撤源。
     *
     * <p>
     * 掉落物会滚、会被吸走，所以坐标不能只在 join 时取一次。这里按 UUID 反查实体，代价与掉落物数量成正比，
     * 由 world interval 驱动。
     */
    public synchronized void refreshItemSources(ServerLevel level) {
        if (itemSources.isEmpty()) return;
        List<UUID> dead = new ArrayList<>();
        Map<UUID, BlockPos> moved = new HashMap<>();
        for (Map.Entry<UUID, RadiationSource> entry : itemSources.entrySet()) {
            Entity entity = level.getEntities().get(entry.getKey());
            if (!(entity instanceof ItemEntity itemEntity) || !itemEntity.isAlive()) {
                dead.add(entry.getKey());
                continue;
            }
            BlockPos pos = itemEntity.blockPosition();
            if (!pos.equals(entry.getValue().pos())) {
                moved.put(entry.getKey(), pos.immutable());
            }
        }
        for (UUID id : dead) itemSources.remove(id);
        for (Map.Entry<UUID, BlockPos> entry : moved.entrySet()) {
            RadiationSource source = itemSources.get(entry.getKey());
            if (source == null) continue;
            itemSources.put(entry.getKey(), new RadiationSource(RadiationSource.Kind.ITEM_ENTITY,
                    entry.getValue(), source.profile(), source.createdTick(), entry.getKey()));
        }
    }

    /** 当前活跃源快照（字段不可变，可安全交给工作线程）。 */
    public synchronized List<RadiationSource> activeSources(long now) {
        List<RadiationSource> out = new ArrayList<>(blockSources.size() + itemSources.size());
        for (RadiationSource source : blockSources.values()) {
            if (source.isActive(now)) out.add(source);
        }
        for (RadiationSource source : itemSources.values()) {
            if (source.isActive(now)) out.add(source);
        }
        return out;
    }

    public synchronized int size() {
        return blockSources.size() + itemSources.size();
    }

    /** 推进所有源的衰变，并清掉失效的（同时维护区块索引）。 */
    public synchronized void tickDecay(long now) {
        Iterator<Map.Entry<BlockPos, RadiationSource>> blocks = blockSources.entrySet().iterator();
        while (blocks.hasNext()) {
            Map.Entry<BlockPos, RadiationSource> entry = blocks.next();
            RadiationSource source = entry.getValue();
            source.advanceDecay(now);
            if (source.isActive(now)) continue;
            blocks.remove();
            long key = chunkKeyOf(entry.getKey());
            Set<BlockPos> inChunk = blockSourcesByChunk.get(key);
            if (inChunk != null) {
                inChunk.remove(entry.getKey());
                if (inChunk.isEmpty()) blockSourcesByChunk.remove(key);
            }
        }
        Iterator<Map.Entry<UUID, RadiationSource>> items = itemSources.entrySet().iterator();
        while (items.hasNext()) {
            RadiationSource source = items.next().getValue();
            source.advanceDecay(now);
            if (!source.isActive(now)) items.remove();
        }
    }

    // ---- 区块污染 ------------------------------------------------------------------

    /**
     * 把活跃源的一部分原子数沉积进它自己所在的区块（土壤 / 空气）。
     *
     * @param dtSeconds 距上次沉积的秒数，保证"沉积速率"与采样频率无关
     */
    public void contaminate(ServerLevel level, long now, double dtSeconds) {
        if (!RadiationConfig.chunkContaminationEnabled()) return;
        double factor = RadiationConfig.contaminationSpreadFactor();
        if (!(factor > 0.0D) || !(dtSeconds > 0.0D)) return;

        List<RadiationSource> sources = activeSources(now);
        if (sources.isEmpty()) return;

        RadiationSavedData data = RadiationSavedData.get(level);
        double minBq = RadiationConfig.worldSourceMinBq();
        double scale = factor * dtSeconds;
        boolean changed = false;
        for (RadiationSource source : sources) {
            if (source.activityBq() < minBq) continue;
            RadiationChunkData chunk = data.getOrCreate(new ChunkPos(source.pos()));
            double soilShare = 0.7D;
            double airShare = 0.3D;
            if (source.kind() == RadiationSource.Kind.ITEM_ENTITY) {
                soilShare = 0.4D;
                airShare = 0.6D;
            }
            chunk.deposit(source.profile(), scale, soilShare, airShare, 0.0D, now);
            changed = true;
        }
        if (changed) {
            data.setDirty();
        }
    }

    /**
     * 推进区块污染的衰变。
     *
     * <p>
     * 与"沉积"分开：源没了、甚至世界源被关掉时，残留污染也必须按同位素半衰期继续衰减。
     */
    public void decayContamination(ServerLevel level, long now) {
        if (!RadiationConfig.chunkContaminationEnabled()) return;
        RadiationSavedData.get(level).advanceDecay(now);
    }

    /** 一处位置的污染剂量率（Sv/h）。α 不穿透、β 按配置透过，γ 与中子全透。 */
    public static double contaminationSvPerHour(ServerLevel level, BlockPos pos, boolean inWater) {
        if (!RadiationConfig.chunkContaminationEnabled()) return 0.0D;
        RadiationChunkData data = RadiationSavedData.get(level).getAt(pos);
        if (data == null || data.isEmpty()) return 0.0D;

        double xRayBq = data.air().xRayActivityBq() + data.soil().xRayActivityBq();
        double neutronBq = data.air().neutronActivityBq() + data.soil().neutronActivityBq();
        double alphaBq = data.air().alphaActivityBq();
        double betaBq = data.air().betaActivityBq();
        if (inWater) {
            xRayBq = xRayBq * 0.5D + data.water().xRayActivityBq();
            neutronBq = neutronBq * 0.5D + data.water().neutronActivityBq();
            betaBq += data.water().betaActivityBq();
        }
        return RadiationInventorySource.svPerHourOfChannels(xRayBq, alphaBq, betaBq, neutronBq);
    }

    @Nullable
    public synchronized RadiationSource blockSourceAt(BlockPos pos) {
        return blockSources.get(pos);
    }

    /** 调试用：被污染区块数。 */
    public static int contaminatedChunkCount(ServerLevel level) {
        return RadiationSavedData.get(level).size();
    }

    /**
     * 离给定位置最近的活跃源坐标（没有源时返回 null）。
     *
     * <p>
     * 给命令用：玩家想知道"我现在这堵墙到底挡住了多少"，需要一个具体的射线终点。
     */
    @Nullable
    public synchronized BlockPos nearestSourcePos(ServerLevel level, net.minecraft.world.phys.Vec3 from, long now) {
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (RadiationSource source : activeSources(now)) {
            double distSq = source.emissionCenter().distanceToSqr(from);
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = source.pos();
            }
        }
        return best;
    }
}
