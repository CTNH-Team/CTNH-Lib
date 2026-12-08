package tech.vixhentx.mcmod.ctnhlib.radiation;

import com.gregtechceu.gtceu.api.GTCEuAPI;
import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.chemical.material.event.PostMaterialEvent;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;

import org.jetbrains.annotations.Nullable;
import tech.vixhentx.mcmod.ctnhlib.CTNHLib;

/**
 * 辐射引擎门面：消费模块只应通过这个类接进来。
 *
 * <p>
 * 对外只暴露五件事：初始化、读剂量、清零剂量、注册本底 provider、查绑定表。
 * 内部实现（{@link IsotopeRegistry}、{@link RadiationBackground}、{@link RadiationDoseStore}、
 * {@link RadiationTicker}）都可在不破坏门面的前提下替换。
 *
 * <p>
 * 初始化时机：由 {@code CommonProxy} 在 mod 构造期调用一次，负责注册配置、挂 Forge 总线、并在
 * {@code FMLLoadCompleteEvent} 冻结注册表（同位素与本底 provider 之后不再接受新增）。
 */
public final class CTNHRadiation {

    private static volatile boolean initialized;

    private CTNHRadiation() {}

    /** 由 {@link tech.vixhentx.mcmod.ctnhlib.common.CommonProxy} 调用，只应为一次。 */
    public static void init(IEventBus modEventBus) {
        if (initialized) return;
        initialized = true;

        RadiationConfig.init();
        BuiltinIsotopes.registerAll();
        MinecraftForge.EVENT_BUS.register(RadiationTicker.class);
        MinecraftForge.EVENT_BUS.register(RadiationWorldEvents.class);
        // GT 的 MaterialEvent 阶段材料表还没 close，不能遍历全量；PostMaterialEvent 才是合法窗口。
        modEventBus.addListener(CTNHRadiation::onPostMaterialEvent);
        modEventBus.addListener(CTNHRadiation::onLoadComplete);
    }

    /**
     * 材料注册完成后，把 GT 每个材料的辐射成分预先解析一遍。
     *
     * <p>
     * 必须挂在 <b>{@link PostMaterialEvent}</b> 而不是 {@code MaterialEvent}：GT 的注册顺序是
     * {@code MaterialEvent → closeRegistries() → PostMaterialEvent → freezeRegistries()}，而
     * {@code getRegisteredMaterials()} 在 phase 不是 CLOSED/FROZEN 时会直接抛
     * {@code IllegalStateException: Cannot retrieve all materials before registration}。也就是说
     * "遍历全量材料"的合法窗口只有 PostMaterialEvent 及之后。
     *
     * <p>
     * 解析本身是惰性的（首次查询才推导），这里主动预热有两个好处：把 {@code ChemicalHelper} 的潜在首次
     * 开销挪到加载期，以及能在日志里给出"到底有多少材料被识别为放射性"这一条可观测信息——这正是 GT 原
     * 方案最缺的东西。整个预热包在 try/catch 里：日志统计失败不值得让服务端起不来。
     */
    private static void onPostMaterialEvent(PostMaterialEvent event) {
        try {
            int resolved = 0;
            var manager = GTCEuAPI.materialManager;
            if (manager != null) {
                for (Material material : manager.getRegisteredMaterials()) {
                    if (MaterialRadiationBinding.has(material)) resolved++;
                }
            }
            CTNHLib.LOGGER.info("[radiation] material bindings resolved: {} radioactive material(s)", resolved);
        } catch (RuntimeException broken) {
            CTNHLib.LOGGER.warn("[radiation] material warm-up skipped ({}), bindings will resolve lazily",
                    broken.toString());
        }
    }

    private static void onLoadComplete(FMLLoadCompleteEvent event) {
        event.enqueueWork(() -> {
            IsotopeRegistry.freeze();
            RadiationBackground.freeze();
            CTNHLib.LOGGER.info(
                    "[radiation] engine ready: {} isotope(s), {} material binding(s), {} background provider(s), takeover={}",
                    IsotopeRegistry.size(), MaterialRadiationBinding.size(), RadiationBackground.size(),
                    RadiationTakeover.isActive());
        });
    }

    public static boolean isEnabled() {
        return RadiationConfig.enabled();
    }

    /** 实体的当前剂量（累积 Sv + 平滑 Sv/h）。未暴露过的实体返回 {@link Dose#ZERO}。 */
    public static Dose doseOf(LivingEntity entity) {
        return RadiationDoseStore.get(entity);
    }

    public static void resetDose(LivingEntity entity) {
        RadiationDoseStore.reset(entity);
    }

    /** 该位置的环境本底剂量率（Sv/h）。未注册 provider 时返回配置的全局本底。 */
    public static double backgroundSvPerHour(ServerLevel level, BlockPos pos) {
        return RadiationBackground.svPerHour(level, pos);
    }

    /** 注册本底 provider；必须在 {@code FMLLoadCompleteEvent} 之前调用（各模块 init 即可）。 */
    public static void registerBackground(int priority, IBackgroundRadiation provider) {
        RadiationBackground.register(priority, provider);
    }

    /**
     * 覆盖某个 GT 材料的同位素占比。
     *
     * <p>
     * 只在自动推导不够用时才需要：<b>纯元素材料默认已经能推导出来</b>（{@link BuiltinIsotopes} 按
     * 质子数/质量数匹配），这里用来处理贫铀/浓缩铀配比、人为富集的燃料、以及想给某个材料特殊毒性的场合。
     *
     * @param shares {@code isotopeId → 占比}（总和会归一化）
     */
    public static void bindMaterial(Material material, java.util.Map<String, Double> shares) {
        MaterialRadiationBinding.bind(material, shares);
    }

    /** 便捷：单同位素占比。 */
    public static void bindMaterial(Material material, String isotopeId, double share) {
        MaterialRadiationBinding.bind(material, isotopeId, share);
    }

    /** 材料当前的辐射成分（按 GT 材料量折算原子数）。 */
    @Nullable
    public static RadiationProfile profileOf(Material material, double materialUnits, long now) {
        return MaterialRadiationBinding.profileOf(material, materialUnits, now);
    }

    @Nullable
    public static RadiationProfile profileOf(ItemStack stack, long now) {
        RadiationProfile explicit = RadiationBindings.of(stack, now);
        return explicit != null ? explicit : MaterialRadiationBinding.profileOf(stack, now);
    }

    @Nullable
    public static RadiationProfile profileOf(BlockState state, long now) {
        RadiationProfile explicit = RadiationBindings.of(state, now);
        return explicit != null ? explicit : MaterialRadiationBinding.profileOf(state, now);
    }

    @Nullable
    public static RadiationProfile profileOf(FluidState state, long now) {
        RadiationProfile explicit = RadiationBindings.of(state, now);
        return explicit != null ? explicit : MaterialRadiationBinding.profileOf(state, now);
    }

    /** 实体背包贡献的剂量率（Sv/h）。 */
    public static double inventorySvPerHour(LivingEntity entity, long now) {
        return RadiationInventorySource.svPerHour(entity, now);
    }

    /** 背包辐射的逐物品拆解，按剂量率降序（空表示背包干净）。 */
    public static java.util.List<RadiationInventorySource.Contribution> inventoryContributions(LivingEntity entity,
                                                                                               long now) {
        return RadiationInventorySource.contributions(entity, now);
    }

    /** 已识别为放射性的 GT 材料数（调试/命令用）。 */
    public static int radioactiveMaterialCount() {
        return MaterialRadiationBinding.size();
    }

    /** 已注册同位素数。 */
    public static int isotopeCount() {
        return IsotopeRegistry.size();
    }

    /** GT 物料辐射是否已被本引擎接管。 */
    public static boolean isGtTakeoverActive() {
        return RadiationTakeover.isActive();
    }

    /** 世界源（方块/掉落物）在该位置贡献的剂量率（Sv/h）。 */
    public static double fieldSvPerHour(ServerLevel level, net.minecraft.world.phys.Vec3 eye, long now) {
        if (!RadiationConfig.worldSourcesEnabled()) return 0.0D;
        return RadiationField.get(level).sampleDirectSvPerHour(level, eye,
                RadiationSourceRegistry.get(level).activeSources(now), now);
    }

    /** 从眼睛到某点的屏蔽透过率（γ / 中子），接护甲与 HUD 时用得上。 */
    public static ShieldingResolver.Attenuation attenuation(ServerLevel level,
                                                            net.minecraft.world.phys.Vec3 from,
                                                            net.minecraft.world.phys.Vec3 to) {
        return ShieldingResolver.cast(level, from, to);
    }

    /** 区块污染（空气/水/土壤）在该位置贡献的剂量率（Sv/h）。 */
    public static double contaminationSvPerHour(ServerLevel level, BlockPos pos, boolean inWater) {
        return RadiationSourceRegistry.contaminationSvPerHour(level, pos, inWater);
    }

    /** 当前维度的活跃世界源数量。 */
    public static int worldSourceCount(ServerLevel level) {
        return RadiationSourceRegistry.get(level).size();
    }

    /** 当前维度被污染的区块数。 */
    public static int contaminatedChunkCount(ServerLevel level) {
        return RadiationSourceRegistry.contaminatedChunkCount(level);
    }

    /** 当前维度已缓存辐射向量的子区块数（场的规模）。 */
    public static int fieldSubChunkCount(ServerLevel level) {
        return RadiationField.get(level).size();
    }

    /** 离该位置最近的活跃世界源坐标（无源时 null）。 */
    @Nullable
    public static BlockPos nearestSourcePos(ServerLevel level, net.minecraft.world.phys.Vec3 from) {
        return RadiationSourceRegistry.get(level).nearestSourcePos(level, from, level.getGameTime());
    }

    /**
     * 立即扫描指定位置的区块并返回明细（不排队、不走扫描预算）。
     *
     * <p>
     * 给调试命令用：放了一个放射性方块却看不到源时，靠它能区分"扫不到"（材料没识别）与"活度不够"
     * （低于 {@link RadiationConfig#worldSourceMinBq()}）。
     */
    public static RadiationSourceRegistry.ScanReport scanChunkNow(ServerLevel level, BlockPos pos) {
        return RadiationSourceRegistry.get(level).scanChunkNow(level, new net.minecraft.world.level.ChunkPos(pos));
    }

    /** 该位置所在区块的污染总活度（Bq）。 */
    public static double contaminationBq(ServerLevel level, BlockPos pos) {
        RadiationChunkData data = RadiationSavedData.get(level).getAt(pos);
        return data == null ? 0.0D : data.totalActivityBq();
    }

    /**
     * 一次性把一份成分释放进区块（熔毁 / 爆炸 / 泄漏用）。
     *
     * <p>
     * 与"源缓慢沉积"（{@link RadiationConfig#contaminationSpreadFactor()}）不同，这是<b>事件级</b>释放：
     * 直接把给定比例的原子数写进土壤/空气/水。方块源的慢速沉积在默认参数下几小时内都测不出来——这是
     * 刻意的，因为一块钚放在那里本来就不会污染地面；真正的污染来自这种一次性释放。
     *
     * @param toSoil  进入土壤的比例
     * @param toAir   进入空气的比例
     * @param toWater 进入水的比例
     */
    public static void releaseContamination(ServerLevel level, BlockPos pos, RadiationProfile profile,
                                            double toSoil, double toAir, double toWater) {
        if (profile == null || profile.isEmpty()) return;
        RadiationSavedData saved = RadiationSavedData.get(level);
        long now = level.getGameTime();
        RadiationChunkData chunk = saved.getOrCreate(new net.minecraft.world.level.ChunkPos(pos));
        chunk.deposit(profile, 1.0D, toSoil, toAir, toWater, now);
        saved.setDirty();
    }
}
