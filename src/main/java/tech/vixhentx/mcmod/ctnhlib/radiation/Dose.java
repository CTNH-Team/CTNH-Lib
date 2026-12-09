package tech.vixhentx.mcmod.ctnhlib.radiation;

/**
 * 一个实体当前的辐射状态：累积生物剂量 + 瞬时剂量率。
 *
 * <p>
 * 这是辐射系统对外唯一的表现量。下游（医疗条件、HUD、盖革、机器读数）只读它，**不读同位素也不读 Bq**；
 * 想改"辐射有多毒"应该改 {@link RadiationConfig#gyPerBqSecond()} 或阈值，而不是改下游消费方。
 *
 * @param svTotal   累积生涯剂量（Sv），单调递增（除医疗清除外）
 * @param svPerHour 瞬时剂量率（Sv/h），已做 EMA 平滑，仅用于显示与急性危害判定
 */
public record Dose(double svTotal, double svPerHour) {

    public static final Dose ZERO = new Dose(0.0D, 0.0D);

    public Dose {
        if (!Double.isFinite(svTotal)) svTotal = 0.0D;
        if (!Double.isFinite(svPerHour)) svPerHour = 0.0D;
        if (svTotal < 0.0D) svTotal = 0.0D;
        if (svPerHour < 0.0D) svPerHour = 0.0D;
    }

    public boolean isZero() {
        return svTotal == 0.0D && svPerHour == 0.0D;
    }

    public Dose plus(Dose other) {
        if (other == null) return this;
        return new Dose(svTotal + other.svTotal, svPerHour + other.svPerHour);
    }

    public Dose withSvTotal(double value) {
        return new Dose(value, svPerHour);
    }

    public Dose withSvPerHour(double value) {
        return new Dose(svTotal, value);
    }

    /** 显示用：Sv/h 换算成 µSv/h。 */
    public double microSvPerHour() {
        return svPerHour * 1.0e6D;
    }

    /** 显示用：按 mSv / Sv 自动选单位。 */
    public String formatTotal() {
        return formatTotal(svTotal);
    }

    /** 显示用：按 mSv / Sv 自动选单位。 */
    public String formatRate() {
        return formatRate(svPerHour);
    }

    /** 静态版本：供命令/HUD 直接格式化一个累积剂量。 */
    public static String formatTotal(double svTotal) {
        if (svTotal >= 1.0D) return String.format(java.util.Locale.ROOT, "%.3f Sv", svTotal);
        if (svTotal >= 1.0e-3D) return String.format(java.util.Locale.ROOT, "%.3f mSv", svTotal * 1.0e3D);
        return String.format(java.util.Locale.ROOT, "%.3f µSv", svTotal * 1.0e6D);
    }

    /** 静态版本：供命令/HUD 直接格式化一个剂量率。 */
    public static String formatRate(double svPerHour) {
        if (svPerHour >= 1.0D) return String.format(java.util.Locale.ROOT, "%.3f Sv/h", svPerHour);
        if (svPerHour >= 1.0e-3D) return String.format(java.util.Locale.ROOT, "%.3f mSv/h", svPerHour * 1.0e3D);
        return String.format(java.util.Locale.ROOT, "%.3f µSv/h", svPerHour * 1.0e6D);
    }

    /** 静态版本：活度 Bq 的工程单位显示（Bq / kBq / MBq / GBq / TBq）。 */
    public static String formatBq(double bq) {
        double magnitude = Math.abs(bq);
        if (magnitude >= 1.0e12D) return String.format(java.util.Locale.ROOT, "%.3f TBq", bq / 1.0e12D);
        if (magnitude >= 1.0e9D) return String.format(java.util.Locale.ROOT, "%.3f GBq", bq / 1.0e9D);
        if (magnitude >= 1.0e6D) return String.format(java.util.Locale.ROOT, "%.3f MBq", bq / 1.0e6D);
        if (magnitude >= 1.0e3D) return String.format(java.util.Locale.ROOT, "%.3f kBq", bq / 1.0e3D);
        return String.format(java.util.Locale.ROOT, "%.3f Bq", bq);
    }
}
