package tech.vixhentx.mcmod.ctnhlib.radiation;

/**
 * 衰变链的一条出边：母体衰变时以 {@link #probability()} 的比例生成目标同位素。
 *
 * <p>
 * 子体不会凭空出现，只在 {@link RadiationProfile#advanceDecay(long, double)} 里按母体的实际衰变量
 * 注入，因此"衰变链"与"活度衰减"始终是同一套数学。
 *
 * @param targetIsotopeId 目标同位素 id（{@link Isotope#id()}）
 * @param probability     分支概率，建议 (0, 1]；同一母体的多条出边概率之和不应超过 1
 */
public record DecayEdge(String targetIsotopeId, double probability) {

    public DecayEdge {
        if (targetIsotopeId == null || targetIsotopeId.isBlank()) {
            throw new IllegalArgumentException("Decay edge target isotope id must not be blank");
        }
        if (!(probability > 0.0D) || !Double.isFinite(probability)) {
            throw new IllegalArgumentException("Decay edge probability must be finite and positive");
        }
    }
}
