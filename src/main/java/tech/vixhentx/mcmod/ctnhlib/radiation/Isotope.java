package tech.vixhentx.mcmod.ctnhlib.radiation;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 一种放射性同位素：半衰期 + 四条发射分支 + 品质因数 + 衰变出边。
 *
 * <p>
 * 这里只描述"物理常数"，不含任何存量；存量在 {@link IsotopeStack}。实例一经构造即不可变，注册进
 * {@link IsotopeRegistry} 后可由数据包按 id 引用。
 */
public final class Isotope {

    private final String id;
    private final float xRay;
    private final float alpha;
    private final float beta;
    private final float neutron;
    private final long halfLifeTicks;
    private final RadiationQuality quality;
    private final List<DecayEdge> branches;
    private final double nuclearCraftRadiation;

    private Isotope(Builder builder) {
        this.id = builder.id;
        this.xRay = builder.xRay;
        this.alpha = builder.alpha;
        this.beta = builder.beta;
        this.neutron = builder.neutron;
        this.halfLifeTicks = builder.halfLifeTicks;
        this.quality = builder.quality;
        this.branches = List.copyOf(builder.branches);
        this.nuclearCraftRadiation = builder.nuclearCraftRadiation;
    }

    /** 开始构造一个同位素，参数必填。 */
    public static Builder of(String id) {
        return new Builder(id);
    }

    public String id() {
        return id;
    }

    /** X/γ 发射分支强度（每次衰变平均放出的份额，0..1）。 */
    public float xRay() {
        return xRay;
    }

    /** α 发射分支强度。 */
    public float alpha() {
        return alpha;
    }

    /** β 发射分支强度。 */
    public float beta() {
        return beta;
    }

    /** 中子发射分支强度（自发裂变 / (α,n)）。 */
    public float neutron() {
        return neutron;
    }

    public long halfLifeTicks() {
        return halfLifeTicks;
    }

    public RadiationQuality quality() {
        return quality;
    }

    public List<DecayEdge> branches() {
        return branches;
    }

    public boolean hasBranches() {
        return !branches.isEmpty();
    }

    /**
     * NuclearCraft（Neoteric）给这个同位素的辐射标度：<b>每个该同位素物品的 Rad/tick</b>。
     *
     * <p>
     * 来源是 {@code igentuman.nc.setup.entries.Isotopes#addIsotope(name, radiation)}。它是纯游戏化数值，
     * <b>不与比活度成正比</b>（例如 U-238 的比活度比 Am-241 低六个数量级，但 NC 给的 0.0002 与 0.02 只差
     * 100 倍），所以不能反过来折算成 Bq，只能作为一条独立的"NC 兼容剂量通道"使用。
     *
     * <p>
     * 0 表示"NC 没有这个同位素的数值"，此时只有 Bq 物理通道有效。
     */
    public double nuclearCraftRadiation() {
        return nuclearCraftRadiation;
    }

    @Override
    public String toString() {
        return "Isotope[" + id + ", T1/2=" + halfLifeTicks + "t]";
    }

    /** {@link Isotope} 的可变构造器，只在启动期使用。 */
    public static final class Builder {

        private final String id;
        private float xRay;
        private float alpha;
        private float beta;
        private float neutron;
        private long halfLifeTicks;
        private RadiationQuality quality = RadiationQuality.DEFAULT;
        private final List<DecayEdge> branches = new ArrayList<>();
        private double nuclearCraftRadiation;

        private Builder(String id) {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("Isotope id must not be blank");
            }
            this.id = id;
        }

        public Builder xRay(float value) {
            this.xRay = nonNegative("xRay", value);
            return this;
        }

        public Builder alpha(float value) {
            this.alpha = nonNegative("alpha", value);
            return this;
        }

        public Builder beta(float value) {
            this.beta = nonNegative("beta", value);
            return this;
        }

        public Builder neutron(float value) {
            this.neutron = nonNegative("neutron", value);
            return this;
        }

        /** 一次给出四条发射分支。 */
        public Builder emissions(float xRay, float alpha, float beta, float neutron) {
            return xRay(xRay).alpha(alpha).beta(beta).neutron(neutron);
        }

        public Builder halfLifeTicks(long ticks) {
            if (ticks <= 0L) {
                throw new IllegalArgumentException("Isotope half life must be positive: " + id);
            }
            this.halfLifeTicks = ticks;
            return this;
        }

        public Builder halfLifeSeconds(double seconds) {
            if (!(seconds > 0.0D)) {
                throw new IllegalArgumentException("Isotope half life must be positive: " + id);
            }
            return halfLifeTicks(Math.max(1L, Math.round(seconds * RadiationUnits.TICKS_PER_SECOND)));
        }

        /** 以现实年为单位给半衰期，便于照抄核数据表。 */
        public Builder halfLifeYears(double years) {
            if (!(years > 0.0D)) {
                throw new IllegalArgumentException("Isotope half life must be positive: " + id);
            }
            return halfLifeTicks(Math.max(1L, Math.round(years * RadiationUnits.TICKS_PER_YEAR)));
        }

        public Builder quality(RadiationQuality value) {
            this.quality = java.util.Objects.requireNonNull(value, "quality");
            return this;
        }

        public Builder quality(float qXRay, float qBeta, float qAlpha, float qNeutron) {
            return quality(new RadiationQuality(qXRay, qBeta, qAlpha, qNeutron));
        }

        /** 追加一条衰变出边；{@code target} 在解析时按 id 查 {@link IsotopeRegistry}，可前向引用。 */
        public Builder branch(String target, double probability) {
            this.branches.add(new DecayEdge(target, probability));
            return this;
        }

        /**
         * 贴上 NuclearCraft 的辐射标度（每物品 Rad/tick），见 {@link Isotope#nuclearCraftRadiation()}。
         */
        public Builder nuclearCraftRadiation(double radsPerTick) {
            if (!Double.isFinite(radsPerTick) || radsPerTick < 0.0D) {
                throw new IllegalArgumentException("NuclearCraft radiation must be finite and >= 0: " + id);
            }
            this.nuclearCraftRadiation = radsPerTick;
            return this;
        }

        public Isotope build() {
            if (halfLifeTicks <= 0L) {
                throw new IllegalStateException("Isotope half life not set: " + id);
            }
            return new Isotope(this);
        }

        private static float nonNegative(String name, float value) {
            if (!Float.isFinite(value) || value < 0.0F) {
                throw new IllegalArgumentException("Isotope emission strength must be finite and >= 0: " + name);
            }
            return value;
        }
    }

    /** 便捷：未被 {@link IsotopeRegistry} 命中的引用统一返回 null，调用方按"空 profile"处理。 */
    @Nullable
    public static Isotope byIdOrNull(@Nullable String id) {
        return id == null ? null : IsotopeRegistry.get(id);
    }
}
