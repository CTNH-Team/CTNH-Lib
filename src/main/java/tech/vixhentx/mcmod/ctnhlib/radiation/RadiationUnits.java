package tech.vixhentx.mcmod.ctnhlib.radiation;

/**
 * 时间与活度换算常量。
 *
 * <p>
 * 全系统内部只用两个单位族：<b>tick</b>（时间）与 <b>Sv</b>（剂量）。Bq / Gy 只作为中间量出现，
 * 对外显示才换算成 Sv/h、CPM 等；避免出现"同一个字段既是速率又是累积量"的历史包袱。
 */
public final class RadiationUnits {

    public static final double SECONDS_PER_TICK = 0.05D;
    public static final double TICKS_PER_SECOND = 20.0D;
    public static final double SECONDS_PER_HOUR = 3600.0D;
    public static final double TICKS_PER_HOUR = TICKS_PER_SECOND * SECONDS_PER_HOUR;
    public static final double TICKS_PER_YEAR = TICKS_PER_HOUR * 24.0D * 365.25D;

    public static final double LN2 = 0.6931471805599453D;

    private RadiationUnits() {}

    /** 衰变常量 λ（1/tick）。半衰期非正时按"不衰变"处理，返回 0。 */
    public static double decayConstant(long halfLifeTicks) {
        if (halfLifeTicks <= 0L) return 0.0D;
        return LN2 / halfLifeTicks;
    }

    /** 原子数 → 活度 Bq（1/s）。 */
    public static double atomsToBq(double atoms, long halfLifeTicks) {
        if (halfLifeTicks <= 0L) return 0.0D;
        double lambdaPerSecond = LN2 / (halfLifeTicks * SECONDS_PER_TICK);
        return atoms * lambdaPerSecond;
    }

    /** 衰变 deltaTicks 之后的剩余原子数。 */
    public static double decayAtoms(double atoms, long halfLifeTicks, double deltaTicks) {
        if (halfLifeTicks <= 0L || deltaTicks <= 0.0D) return atoms;
        double lambda = LN2 / halfLifeTicks;
        return atoms * Math.exp(-lambda * deltaTicks);
    }

    /** 从当前活度衰减到 floorBq 还需要多少 tick；{@link Long#MAX_VALUE} 表示永不。 */
    public static long ticksUntilActivityFloor(double currentBq, long halfLifeTicks, double floorBq) {
        if (halfLifeTicks <= 0L || floorBq <= 0.0D) return Long.MAX_VALUE;
        double magnitude = Math.abs(currentBq);
        if (magnitude <= floorBq) return 0L;
        double lambda = LN2 / halfLifeTicks;
        double ticks = Math.log(magnitude / floorBq) / lambda;
        if (!Double.isFinite(ticks) || ticks >= Long.MAX_VALUE) return Long.MAX_VALUE;
        return (long) Math.ceil(ticks);
    }

    /** 一个采样区间的吸收剂量：Sv/h 的速率在 dtSeconds 内累积的 Sv。 */
    public static double doseOfInterval(double svPerHour, double dtSeconds) {
        if (!(svPerHour > 0.0D) || !(dtSeconds > 0.0D)) return 0.0D;
        return svPerHour * dtSeconds / SECONDS_PER_HOUR;
    }

    /** 一个采样区间的吸收剂量换算回 Sv/h 速率。 */
    public static double rateOfInterval(double sv, double dtSeconds) {
        if (!(dtSeconds > 0.0D)) return 0.0D;
        return sv * SECONDS_PER_HOUR / dtSeconds;
    }
}
