package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 背包辐射源：实体携带的物品放出的剂量。
 *
 * <p>
 * 两条并列通道：
 *
 * <ul>
 * <li><b>Bq 物理通道</b>：由同位素活度算出四通道活度，乘品质因数得 Sv（α 透过率 0、β 0.2）。</li>
 * <li><b>NuclearCraft 兼容通道</b>：若物品的同位素在 NC 里有辐射标度
 * （{@link Isotope#nuclearCraftRadiation()}），则直接按"Rad/tick × 1 NC-Rad 的 Sv 当量"给剂量。
 * 两条通道按物品二选一，不叠加。</li>
 * </ul>
 *
 * <p>
 * 实现上按实体缓存快照，只有物品构成（item + count）变化时才重扫；默认每 5 tick 采一次。
 */
public final class RadiationInventorySource {

    private record Snapshot(int hash, double xRayBq, double alphaBq, double betaBq, double neutronBq,
                            double ncRadsPerTick) {

        boolean isEmpty() {
            return !(xRayBq > 0.0D) && !(alphaBq > 0.0D) && !(betaBq > 0.0D) && !(neutronBq > 0.0D) &&
                    !(ncRadsPerTick > 0.0D);
        }

        double svPerSecond(double gyPerBqSecond) {
            return doseRatePerSecond(xRayBq, alphaBq, betaBq, neutronBq, gyPerBqSecond) +
                    ncRadsPerTick * RadiationCompat.svPerRad() * RadiationUnits.TICKS_PER_SECOND;
        }
    }

    private static final Map<UUID, Snapshot> CACHE = new ConcurrentHashMap<>();

    private RadiationInventorySource() {}

    /** 单个物品对剂量率的贡献，供 {@code /ctnh radiation} 之类的调试输出使用。 */
    public record Contribution(ItemStack stack, double totalBq, double ncRads, double svPerHour) {}

    /** 实体背包贡献的剂量率（Sv/h）；未开启或不是玩家时返回 0。 */
    public static double svPerHour(LivingEntity entity, long now) {
        if (!RadiationConfig.inventoryRadiationEnabled()) return 0.0D;
        if (!(entity instanceof Player player)) return 0.0D;
        Snapshot snapshot = snapshot(player, now);
        if (snapshot.isEmpty()) return 0.0D;
        return snapshot.svPerSecond(RadiationConfig.gyPerBqSecond()) * RadiationUnits.SECONDS_PER_HOUR;
    }

    /**
     * 逐物品拆解背包辐射，按剂量率从高到低排序（空列表表示背包干净）。
     *
     * <p>
     * 与 {@link #svPerHour} 走同一套换算，因此"贡献之和"恒等于背包总剂量率——调试时可以直接拿来对账。
     */
    public static List<Contribution> contributions(LivingEntity entity, long now) {
        if (!(entity instanceof Player player)) return List.of();
        double gyPerBqSecond = RadiationConfig.gyPerBqSecond();

        List<Contribution> out = new ArrayList<>();
        Inventory inventory = player.getInventory();
        collect(inventory.items, out, gyPerBqSecond, now);
        collect(inventory.armor, out, gyPerBqSecond, now);
        collect(inventory.offhand, out, gyPerBqSecond, now);
        out.sort((a, b) -> Double.compare(b.svPerHour(), a.svPerHour()));
        return out;
    }

    /** 四通道活度 → 剂量率（Sv/h），使用与背包路径相同的 α/β 透过率。 */
    public static double svPerHourOfChannels(double xRayBq, double alphaBq, double betaBq, double neutronBq) {
        double gyPerBqSecond = RadiationConfig.gyPerBqSecond();
        if (!(gyPerBqSecond > 0.0D)) return 0.0D;
        return doseRatePerSecond(xRayBq, alphaBq, betaBq, neutronBq, gyPerBqSecond) * RadiationUnits.SECONDS_PER_HOUR;
    }

    /** 背包变化后主动失效（换装、丢东西等时机；不调用也能靠 hash 自行发现）。 */
    public static void invalidate(LivingEntity entity) {
        if (entity != null) CACHE.remove(entity.getUUID());
    }

    public static void clear() {
        CACHE.clear();
    }

    private static Snapshot snapshot(Player player, long now) {
        int hash = hashOf(player);
        Snapshot cached = CACHE.get(player.getUUID());
        if (cached != null && cached.hash() == hash) return cached;

        double[] sums = new double[5];
        Inventory inventory = player.getInventory();
        scan(inventory.items, sums, now);
        scan(inventory.armor, sums, now);
        scan(inventory.offhand, sums, now);

        Snapshot fresh = new Snapshot(hash, sums[0], sums[1], sums[2], sums[3], sums[4]);
        CACHE.put(player.getUUID(), fresh);
        return fresh;
    }

    private static void scan(List<ItemStack> stacks, double[] sums, long now) {
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            accumulate(stack, sums, now);
        }
    }

    /**
     * 把一个物品计入五元累加器：{@code [γ, α, β, 中子, NC-Rad/tick]}。
     *
     * <p>
     * NC 通道优先：只要该物品的同位素在 NC 表里有值，就按 NC 的标度计，避免与 Bq 通道重复计剂量。
     */
    private static void accumulate(ItemStack stack, double[] sums, long now) {
        if (RadiationConfig.useNuclearCraftValues()) {
            double ncRads = MaterialRadiationBinding.nuclearCraftRadiation(stack);
            if (ncRads > 0.0D) {
                sums[4] += ncRads * stack.getCount();
                return;
            }
        }
        RadiationProfile profile = profileOf(stack, now);
        if (profile == null) return;
        sums[0] += profile.xRayActivityBq();
        sums[1] += profile.alphaActivityBq();
        sums[2] += profile.betaActivityBq();
        sums[3] += profile.neutronActivityBq();
    }

    private static void collect(List<ItemStack> stacks, List<Contribution> out, double gyPerBqSecond, long now) {
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            double[] sums = new double[5];
            accumulate(stack, sums, now);
            double ncRads = sums[4];
            double bq = 0.0D;
            double svPerSecond;
            if (ncRads > 0.0D) {
                svPerSecond = ncRads * RadiationCompat.svPerRad() * RadiationUnits.TICKS_PER_SECOND;
            } else {
                RadiationProfile profile = profileOf(stack, now);
                if (profile == null) continue;
                bq = profile.totalActivityBq();
                svPerSecond = doseRatePerSecond(profile.xRayActivityBq(), profile.alphaActivityBq(),
                        profile.betaActivityBq(), profile.neutronActivityBq(), gyPerBqSecond);
            }
            double svPerHour = svPerSecond * RadiationUnits.SECONDS_PER_HOUR;
            if (!(svPerHour > 0.0D)) continue;
            out.add(new Contribution(stack.copy(), bq, ncRads, svPerHour));
        }
    }

    /** 直接绑定的物品（{@link RadiationBindings}）优先，其次才是 GT 材料推导。 */
    @Nullable
    private static RadiationProfile profileOf(ItemStack stack, long now) {
        RadiationProfile explicit = RadiationBindings.of(stack, now);
        if (explicit != null) return explicit;
        return MaterialRadiationBinding.profileOf(stack, now);
    }

    /**
     * 背包路径的吸收剂量率（Gy/s）：γ 与中子按 100% 透过（护甲衰减在后续阶段接入），α/β 按"物品自身 +
     * 容器 + 衣物"的透过率削减。
     *
     * <p>
     * α 默认 0——一张纸就能挡住，任何实体物品的 α 都打不到人；把它当 100% 透过会让每一个超铀锭都瞬间致死，
     * 这是同类 mod 最常见的数值事故。
     */
    private static double doseRatePerSecond(double xRayBq, double alphaBq, double betaBq, double neutronBq,
                                            double gyPerBqSecond) {
        RadiationQuality quality = RadiationQuality.DEFAULT;
        double xRay = xRayBq * gyPerBqSecond * quality.xRay();
        double alpha = alphaBq * gyPerBqSecond * quality.alpha() * RadiationConfig.inventoryAlphaPass();
        double beta = betaBq * gyPerBqSecond * quality.beta() * RadiationConfig.inventoryBetaPass();
        double neutron = neutronBq * gyPerBqSecond * quality.neutron();
        return xRay + alpha + beta + neutron;
    }

    private static int hashOf(Player player) {
        int hash = 1;
        Inventory inventory = player.getInventory();
        hash = hash(hash, inventory.items);
        hash = hash(hash, inventory.armor);
        hash = hash(hash, inventory.offhand);
        return hash;
    }

    private static int hash(int seed, List<ItemStack> stacks) {
        int hash = seed;
        for (ItemStack stack : stacks) {
            hash = 31 * hash +
                    (stack == null || stack.isEmpty() ? 0 : stack.getItem().hashCode() * 31 + stack.getCount());
        }
        return hash;
    }
}
