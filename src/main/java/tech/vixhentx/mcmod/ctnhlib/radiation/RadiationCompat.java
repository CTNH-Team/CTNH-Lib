package tech.vixhentx.mcmod.ctnhlib.radiation;

/**
 * NuclearCraft（Neoteric）数值兼容层。
 *
 * <p>
 * Neoteric 的辐射系统还没实现玩家剂量（源码里 {@code IsotopeEntry.radiation} 的注释写着 "integrated
 * later"），它提供的唯一数据是 {@code Isotopes#addIsotope(name, radiation)} 的标量——<b>每物品 Rad/tick</b>。
 * 那个标量是纯游戏化数值，不与比活度成正比（U-238 与 Am-241 的真实比活度差六个数量级，NC 只给了 100 倍），
 * 所以无法折算成 Bq，只能作为一条独立通道。
 *
 * <p>
 * 换算锚点：NC 的满刻度 {@code max_player_rads}（默认 1000 Rad）≡ 我们的满进度
 * （{@link RadiationConfig#svPerFullProgression()}，默认 8 Sv）。于是
 * 
 * <pre>
 * 1 NC-Rad = 8 Sv / 1000 = 8 mSv
 * </pre>
 * 
 * 1 Rad/tick 的持续照射 ⇒ 8 mSv/tick = 0.16 Sv/s = 576 Sv/h（约 50 秒致死），与 NC 里"满 1000 Rad
 * 就吃满 debuff 并致死"的节奏一致。
 */
public final class RadiationCompat {

    /** NC {@code radiation} 配置组的默认 {@code max_player_rads}。 */
    public static final double NC_DEFAULT_MAX_PLAYER_RADS = 1000.0D;

    /** NC 玩家 debuff 分档（{@code radiation_player_debuff_lists} 的百分比）。 */
    public static final double[] NC_DEBUFF_PERCENTAGES = { 0.40D, 0.55D, 0.70D, 0.80D, 0.90D };

    /** NC 护甲屏蔽三档（{@code radiation_shielding_level}）。 */
    public static final double[] NC_SHIELDING_LEVELS = { 0.01D, 0.1D, 1.0D };

    private RadiationCompat() {}

    /** 1 NC-Rad 等于多少 Sv。 */
    public static double svPerRad() {
        double maxRads = RadiationConfig.nuclearCraftMaxPlayerRads();
        if (!(maxRads > 0.0D)) return 0.0D;
        return RadiationConfig.svPerFullProgression() / maxRads;
    }

    /** NC 等值的每物品辐射值（Rad/tick）→ 剂量率（Sv/h）。 */
    public static double svPerHourOfRadsPerTick(double radsPerTick, double itemCount) {
        if (!(radsPerTick > 0.0D) || !(itemCount > 0.0D)) return 0.0D;
        return radsPerTick * itemCount * svPerRad() * RadiationUnits.TICKS_PER_SECOND * RadiationUnits.SECONDS_PER_HOUR;
    }

    /** 累积剂量（Sv）→ NC 等值 Rad，供 HUD/命令对照。 */
    public static double toRads(double sv) {
        double perRad = svPerRad();
        return perRad > 0.0D ? sv / perRad : 0.0D;
    }

    /** NC 的满刻度进度（0..1）。 */
    public static double toProgress(double sv) {
        double full = RadiationConfig.svPerFullProgression();
        return full > 0.0D ? Math.min(1.0D, Math.max(0.0D, sv / full)) : 0.0D;
    }

    /** 某个 NC 分档（0..4）对应的 Sv 门槛；用于把 NC 的 40/55/70/80/90% 对齐到我们的阈值。 */
    public static double debuffThresholdSv(int tier) {
        if (tier < 0 || tier >= NC_DEBUFF_PERCENTAGES.length) return Double.NaN;
        return NC_DEBUFF_PERCENTAGES[tier] * RadiationConfig.svPerFullProgression();
    }
}
