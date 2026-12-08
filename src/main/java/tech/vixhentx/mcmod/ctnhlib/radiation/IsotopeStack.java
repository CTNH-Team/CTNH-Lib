package tech.vixhentx.mcmod.ctnhlib.radiation;

/**
 * 一个同位素在某个容器（物品 / 方块 / 区块空气 / 实体体内）里的存量。
 *
 * <p>
 * 只存"原子数 + 时间戳"，活度按需现算（{@link #currentActivityBq()}）。时间戳是衰减的基准点，
 * 任何推进都通过 {@link #advanceDecay(long)} 完成，外部不直接改时间戳。
 */
public final class IsotopeStack {

    private final Isotope isotope;
    private double atoms;
    private long timestamp;

    public IsotopeStack(Isotope isotope, double atoms, long timestamp) {
        if (isotope == null) {
            throw new IllegalArgumentException("IsotopeStack requires an isotope");
        }
        this.isotope = isotope;
        this.atoms = atoms;
        this.timestamp = timestamp;
    }

    public Isotope isotope() {
        return isotope;
    }

    public double atoms() {
        return atoms;
    }

    public long timestamp() {
        return timestamp;
    }

    public boolean isEmpty() {
        return !(atoms > 0.0D);
    }

    public void setAtoms(double value) {
        this.atoms = value;
    }

    public void addAtoms(double delta) {
        this.atoms += delta;
    }

    /**
     * 当前活度（Bq）。
     *
     * <p>
     * 注意：<b>静态同位素照样有活度</b>。{@link #isStatic(Isotope)} 只表示"不做衰变数学、不生成子体、
     * 不算过期"，不表示"不放射"——U-238 的半衰期长得游戏内看不到变化，但它的一锭铀仍然是实打实的
     * 几百 Bq。早期版本这里返回 0 会把整条铀链变成绝对安全，属于错上加错。
     */
    public double currentActivityBq() {
        return RadiationUnits.atomsToBq(atoms, isotope.halfLifeTicks());
    }

    /**
     * 从上次时间戳推进到 {@code now}。
     *
     * @return 本次衰变掉的原子数，供 {@link RadiationProfile} 做子体注入；静态同位素返回 0
     */
    public double advanceDecay(long now) {
        long delta = now - timestamp;
        if (delta <= 0L) return 0.0D;
        if (!(atoms > 0.0D)) {
            timestamp = now;
            return 0.0D;
        }
        if (isStatic(isotope)) {
            timestamp = now;
            return 0.0D;
        }
        double multiplier = RadiationConfig.isotopeDecayMultiplier();
        double before = atoms;
        double effectiveDelta = delta * Math.max(0.0D, multiplier);
        atoms = RadiationUnits.decayAtoms(atoms, isotope.halfLifeTicks(), effectiveDelta);
        timestamp = now;
        double decayed = before - atoms;
        return decayed > 0.0D ? decayed : 0.0D;
    }

    /**
     * 活度衰减到 {@code floorBq} 的时刻；{@link Long#MAX_VALUE} 表示永不（静态同位素或无下限）。
     */
    public long expiryTick(double floorBq) {
        if (!(atoms > 0.0D)) return timestamp;
        if (isStatic(isotope)) return Long.MAX_VALUE;
        long ticks = RadiationUnits.ticksUntilActivityFloor(currentActivityBq(), isotope.halfLifeTicks(), floorBq);
        if (ticks == Long.MAX_VALUE) return Long.MAX_VALUE;
        long expiry = timestamp + ticks;
        return expiry < timestamp ? Long.MAX_VALUE : expiry;
    }

    /**
     * 半衰期长到"实际不动"的同位素：不做衰变数学、不注入子体、不算过期。
     *
     * <p>
     * 判据是"游戏内有效半衰期"（半衰期 / 加速倍率）超过 {@link RadiationConfig#staticHalfLifeYears()}。
     * U-238 / U-235 / Pu-239 这类默认落进静态档，避免长期存档里出现无意义的浮点漂移。
     */
    public static boolean isStatic(Isotope isotope) {
        if (isotope.halfLifeTicks() <= 0L) return true;
        double multiplier = RadiationConfig.isotopeDecayMultiplier();
        if (!(multiplier > 0.0D)) return true;
        double thresholdTicks = RadiationConfig.staticHalfLifeYears() * RadiationUnits.TICKS_PER_YEAR;
        return isotope.halfLifeTicks() / multiplier > thresholdTicks;
    }
}
