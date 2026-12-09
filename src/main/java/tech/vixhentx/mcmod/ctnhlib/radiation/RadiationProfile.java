package tech.vixhentx.mcmod.ctnhlib.radiation;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一份辐射成分表：{@code isotopeId → IsotopeStack}。
 *
 * <p>
 * 这是全系统唯一的"物质描述"货币：物品、方块、流体、区块的空气/水/土壤都用它。四条活度分支
 * （xRay / alpha / beta / neutron）直接相加得到，避免调用方自己乘发射强度。
 */
public final class RadiationProfile {

    private final Map<String, IsotopeStack> isotopes;

    public RadiationProfile() {
        this.isotopes = new LinkedHashMap<>();
    }

    private RadiationProfile(Map<String, IsotopeStack> isotopes) {
        this.isotopes = isotopes;
    }

    public static RadiationProfile empty() {
        return new RadiationProfile();
    }

    public boolean isEmpty() {
        for (IsotopeStack stack : isotopes.values()) {
            if (!stack.isEmpty()) return false;
        }
        return true;
    }

    public Map<String, IsotopeStack> isotopes() {
        return java.util.Collections.unmodifiableMap(isotopes);
    }

    public int size() {
        return isotopes.size();
    }

    public void put(IsotopeStack stack) {
        if (stack == null || stack.isEmpty()) return;
        isotopes.put(stack.isotope().id(), stack);
    }

    @Nullable
    public IsotopeStack get(String isotopeId) {
        return isotopes.get(isotopeId);
    }

    /** 总活度（Bq），四通道之和的上界参考值。 */
    public double totalActivityBq() {
        double sum = 0.0D;
        for (IsotopeStack stack : isotopes.values()) sum += stack.currentActivityBq();
        return sum;
    }

    /** X/γ 通道活度（Bq，已乘发射分支强度）。 */
    public double xRayActivityBq() {
        return channelActivity(Channel.X_RAY);
    }

    /** α 通道活度。 */
    public double alphaActivityBq() {
        return channelActivity(Channel.ALPHA);
    }

    /** β 通道活度。 */
    public double betaActivityBq() {
        return channelActivity(Channel.BETA);
    }

    /** 中子通道活度。 */
    public double neutronActivityBq() {
        return channelActivity(Channel.NEUTRON);
    }

    private double channelActivity(Channel channel) {
        double sum = 0.0D;
        for (IsotopeStack stack : isotopes.values()) {
            double bq = stack.currentActivityBq();
            if (bq <= 0.0D) continue;
            sum += bq * channel.strengthOf(stack.isotope());
        }
        return sum;
    }

    /**
     * 把另一份成分按比例并入本表（用于污染扩散、容器内容汇总）。
     *
     * @param other 来源成分
     * @param scale 比例；0 表示不并入
     * @param now   并入时刻，作为新条目的衰减基准
     */
    public void mergeAtoms(RadiationProfile other, double scale, long now) {
        if (other == null || !(scale > 0.0D)) return;
        for (IsotopeStack source : other.isotopes.values()) {
            double atoms = source.atoms() * scale;
            if (!(atoms > 0.0D)) continue;
            IsotopeStack existing = isotopes.get(source.isotope().id());
            if (existing == null) {
                isotopes.put(source.isotope().id(), new IsotopeStack(source.isotope(), atoms, now));
            } else {
                existing.advanceDecay(now);
                existing.addAtoms(atoms);
            }
        }
    }

    /** 整体按倍数削减原子数（物品销毁/残留折半等场景）。 */
    public void reduceAtoms(double divisor) {
        if (!(divisor > 0.0D)) return;
        for (IsotopeStack stack : isotopes.values()) {
            stack.setAtoms(stack.atoms() / divisor);
        }
    }

    /** 深拷贝，并把所有时间戳重置到 {@code now}（复制到新容器时使用）。 */
    public RadiationProfile copy(long now) {
        Map<String, IsotopeStack> copy = new LinkedHashMap<>(isotopes.size());
        for (IsotopeStack stack : isotopes.values()) {
            copy.put(stack.isotope().id(), new IsotopeStack(stack.isotope(), stack.atoms(), now));
        }
        return new RadiationProfile(copy);
    }

    /**
     * 推进衰变并按出边注入子体。
     *
     * @param now     当前游戏 tick
     * @param floorBq 活度地板；低于它即视为过期，用于计算 {@link #expiryTick(double)}
     * @return 本表整体衰减到地板所需的最后时刻；{@link Long#MIN_VALUE} 表示空表，{@link Long#MAX_VALUE} 表示永不
     */
    public long advanceDecay(long now, double floorBq) {
        if (isotopes.isEmpty()) return Long.MIN_VALUE;
        boolean computeExpiry = floorBq > Double.NEGATIVE_INFINITY;
        long maxExpiry = Long.MIN_VALUE;

        List<IsotopeStack> snapshot = new ArrayList<>(isotopes.values());
        Map<String, Double> ingrowth = null;

        for (IsotopeStack stack : snapshot) {
            double decayed = stack.advanceDecay(now);
            if (computeExpiry && maxExpiry != Long.MAX_VALUE) {
                long expiry = stack.expiryTick(floorBq);
                if (expiry == Long.MAX_VALUE) maxExpiry = Long.MAX_VALUE;
                else if (expiry > maxExpiry) maxExpiry = expiry;
            }
            if (!(decayed > 0.0D)) continue;
            List<DecayEdge> branches = stack.isotope().branches();
            if (branches.isEmpty()) continue;
            if (ingrowth == null) ingrowth = new LinkedHashMap<>();
            for (DecayEdge edge : branches) {
                ingrowth.merge(edge.targetIsotopeId(), decayed * edge.probability(), Double::sum);
            }
        }

        if (ingrowth != null) {
            for (Map.Entry<String, Double> entry : ingrowth.entrySet()) {
                double atoms = entry.getValue();
                if (!(atoms > 0.0D)) continue;
                IsotopeStack daughter = isotopes.get(entry.getKey());
                if (daughter == null) {
                    Isotope isotope = IsotopeRegistry.get(entry.getKey());
                    if (isotope == null) continue;
                    daughter = new IsotopeStack(isotope, atoms, now);
                    isotopes.put(isotope.id(), daughter);
                } else {
                    daughter.advanceDecay(now);
                    daughter.addAtoms(atoms);
                }
                if (computeExpiry && maxExpiry != Long.MAX_VALUE) {
                    long expiry = daughter.expiryTick(floorBq);
                    if (expiry == Long.MAX_VALUE) maxExpiry = Long.MAX_VALUE;
                    else if (expiry > maxExpiry) maxExpiry = expiry;
                }
            }
        }

        isotopes.values().removeIf(IsotopeStack::isEmpty);
        return maxExpiry;
    }

    /** 本表衰减到 {@code floorBq} 的时刻。 */
    public long expiryTick(double floorBq) {
        if (isotopes.isEmpty()) return Long.MIN_VALUE;
        long max = Long.MIN_VALUE;
        for (IsotopeStack stack : isotopes.values()) {
            long expiry = stack.expiryTick(floorBq);
            if (expiry == Long.MAX_VALUE) return Long.MAX_VALUE;
            if (expiry > max) max = expiry;
        }
        return max;
    }

    @Override
    public String toString() {
        return "RadiationProfile" + isotopes.keySet();
    }

    private enum Channel {

        X_RAY,
        ALPHA,
        BETA,
        NEUTRON;

        float strengthOf(Isotope isotope) {
            return switch (this) {
                case X_RAY -> isotope.xRay();
                case ALPHA -> isotope.alpha();
                case BETA -> isotope.beta();
                case NEUTRON -> isotope.neutron();
            };
        }
    }
}
