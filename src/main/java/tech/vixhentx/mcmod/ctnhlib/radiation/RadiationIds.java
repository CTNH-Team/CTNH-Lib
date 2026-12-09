package tech.vixhentx.mcmod.ctnhlib.radiation;

/**
 * 辐射系统的全部标识符集中点。
 *
 * <p>
 * 数据路径、NBT 键、将来的 capability / config / lang / tag 前缀都从这里取，避免散落在各处；
 * 需要整体搬迁命名空间时只改这一个类。
 */
public final class RadiationIds {

    /** 本模块 mod id，lang/tag 前缀沿用宿主模块。 */
    public static final String MOD_ID = "ctnhlib";

    /** 数据包根目录：{@code data/<namespace>/radiation/...}。 */
    public static final String DATA_ROOT = "radiation";
    /** 同位素定义目录名。 */
    public static final String PATH_ISOTOPES = "isotopes";
    /** 物品/方块/流体 → 同位素绑定目录名。 */
    public static final String PATH_BINDINGS = "bindings";
    /** 方块屏蔽系数目录名。 */
    public static final String PATH_SHIELDING = "shielding";
    /** 护甲防护系数目录名。 */
    public static final String PATH_ARMOR_PROTECTION = "armor_protection";

    /** 实体累积剂量（Sv）。 */
    public static final String NBT_SV_TOTAL = "ctnhlib_radiation_sv_total";
    /** 实体瞬时剂量率（Sv/h，EMA 平滑）。 */
    public static final String NBT_SV_PER_HOUR = "ctnhlib_radiation_sv_per_hour";
    /** 上次采样 tick。 */
    public static final String NBT_LAST_TICK = "ctnhlib_radiation_last_tick";
    /** 体内沉积污染（{@code isotopeId → atoms}）。 */
    public static final String NBT_INTERNAL = "ctnhlib_radiation_internal";
    /** 上次播报的症状阶段，用来只在阶段变化时提示一次。 */
    public static final String NBT_STAGE = "ctnhlib_radiation_stage";

    private RadiationIds() {}
}
