package tech.vixhentx.mcmod.ctnhlib.radiation;

/**
 * 辐射品质因数：把吸收剂量 Gy 折算成生物剂量 Sv（{@code Sv = Gy · Q}）。
 *
 * <p>
 * 默认值与 ICRP 的缩小版对齐：γ/X 与 β 取 1，α 取 20，中子取 10。单个同位素可以覆盖自己的
 * Q（{@link Isotope.Builder#quality(RadiationQuality)}），未指定时用 {@link #DEFAULT}。
 */
public record RadiationQuality(float xRay, float beta, float alpha, float neutron) {

    /** 未指定时的默认品质因数。 */
    public static final RadiationQuality DEFAULT = new RadiationQuality(1.0F, 1.0F, 20.0F, 10.0F);

    public RadiationQuality {
        if (xRay < 0.0F || beta < 0.0F || alpha < 0.0F || neutron < 0.0F) {
            throw new IllegalArgumentException("Radiation quality factors must not be negative");
        }
    }
}
