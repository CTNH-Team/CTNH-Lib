package tech.vixhentx.mcmod.ctnhlib.radiation;

import com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper;
import com.gregtechceu.gtceu.api.data.chemical.Element;
import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.chemical.material.stack.MaterialEntry;
import com.gregtechceu.gtceu.api.data.chemical.material.stack.MaterialStack;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 射线屏蔽：从眼睛到源方向做体素 DDA，沿途累加衰减系数 μ，按 Beer–Lambert 得到透过率。
 *
 * <p>
 * 公式极简但要紧：
 * 
 * <pre>
 * 每个方块贡献 μ（1/格）；穿过整条路径的透过率 = exp(-Σμ)
 * </pre>
 * 
 * 这条路径只处理 **γ 与中子**：α/β 在空气里几厘米就没了，本来就不进世界场（背包与污染各自用自己的
 * 透过率常数）。
 *
 * <p>
 * <b>μ 从哪来</b>：GT 方块用 {@code Material.getProtons()} 当有效原子序数，{@code μ_γ ≈ 0.0045 × Z}
 * 自动推导（铅 82 → 0.37/格、铁 26 → 0.12/格、混凝土 ~11 → 0.05/格）；中子只看含氢量
 * {@code μ_n ≈ 0.01 + 1.2 × w_H}（水/聚乙烯挡中子，铅几乎不挡）。非 GT 方块的实心方块退到配置里的
 * 默认值——不这么做的话"躲进山洞"会完全没有意义。
 *
 * <p>
 * 单次射线最多 {@value #MAX_STEPS} 步（约 512 格），沿途只碰已加载区块；未加载区块按"无屏蔽"处理，
 * 与"看不见就不算"一致。
 */
public final class ShieldingResolver {

    /** 一条射线的步数上限，防止异常坐标把主线程拖死。 */
    private static final int MAX_STEPS = 512;

    private static final double[] ZERO_COEFFS = { 0.0D, 0.0D };

    /** 显式覆盖（比自动推导优先）。 */
    private static final Map<Block, double[]> OVERRIDES = new ConcurrentHashMap<>();
    /** 自动推导缓存：{@code [μ_γ, μ_n]}。 */
    private static final Map<Block, double[]> COEFFS = new ConcurrentHashMap<>();

    /** 衰减结果：两通道各自的透过率（0..1）。 */
    public record Attenuation(double xRayPass, double neutronPass) {

        public static final Attenuation NONE = new Attenuation(1.0D, 1.0D);
    }

    private ShieldingResolver() {}

    /** 显式指定某个方块的衰减系数（1/格），覆盖自动推导。 */
    public static void bindBlock(Block block, double xRayMu, double neutronMu) {
        if (block == null) return;
        double x = Math.max(0.0D, xRayMu);
        double n = Math.max(0.0D, neutronMu);
        OVERRIDES.put(block, new double[] { x, n });
        COEFFS.put(block, new double[] { x, n });
    }

    public static void clear() {
        OVERRIDES.clear();
        COEFFS.clear();
    }

    /** 某个方块的衰减系数 {@code [μ_γ, μ_n]}（1/格）。 */
    public static double[] coeffsOf(BlockState state) {
        if (state == null || state.isAir()) return ZERO_COEFFS;
        Block block = state.getBlock();
        double[] cached = COEFFS.get(block);
        if (cached != null) return cached;
        double[] computed = compute(block, state);
        COEFFS.put(block, computed);
        return computed;
    }

    /** 从 {@code from} 到 {@code to} 的屏蔽透过率。 */
    public static Attenuation cast(ServerLevel level, Vec3 from, Vec3 to) {
        if (!RadiationConfig.rayShieldingEnabled()) return Attenuation.NONE;

        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist <= 1.0e-6D) return Attenuation.NONE;

        double rdx = dx / dist;
        double rdy = dy / dist;
        double rdz = dz / dist;

        int x = (int) Math.floor(from.x);
        int y = (int) Math.floor(from.y);
        int z = (int) Math.floor(from.z);
        int endX = (int) Math.floor(to.x);
        int endY = (int) Math.floor(to.y);
        int endZ = (int) Math.floor(to.z);

        int stepX = rdx > 0 ? 1 : (rdx < 0 ? -1 : 0);
        int stepY = rdy > 0 ? 1 : (rdy < 0 ? -1 : 0);
        int stepZ = rdz > 0 ? 1 : (rdz < 0 ? -1 : 0);

        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0D / rdx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0D / rdy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0D / rdz);
        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY :
                (stepX > 0 ? (x + 1 - from.x) : (from.x - x)) / Math.abs(rdx);
        double tMaxY = stepY == 0 ? Double.POSITIVE_INFINITY :
                (stepY > 0 ? (y + 1 - from.y) : (from.y - y)) / Math.abs(rdy);
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY :
                (stepZ > 0 ? (z + 1 - from.z) : (from.z - z)) / Math.abs(rdz);

        double sumXRay = 0.0D;
        double sumNeutron = 0.0D;

        int cachedCx = Integer.MIN_VALUE;
        int cachedCz = Integer.MIN_VALUE;
        ChunkAccess chunk = null;

        for (int step = 0; step < MAX_STEPS; step++) {
            int cx = x >> 4;
            int cz = z >> 4;
            if (cx != cachedCx || cz != cachedCz) {
                chunk = level.getChunkSource().getChunkNow(cx, cz);
                cachedCx = cx;
                cachedCz = cz;
            }
            if (chunk != null) {
                int sectionIndex = level.getSectionIndex(y);
                LevelChunkSection[] sections = chunk.getSections();
                if (sectionIndex >= 0 && sectionIndex < sections.length) {
                    LevelChunkSection section = sections[sectionIndex];
                    if (section != null && !section.hasOnlyAir()) {
                        double[] coeffs = coeffsOf(section.getBlockState(x & 15, y & 15, z & 15));
                        sumXRay += coeffs[0];
                        sumNeutron += coeffs[1];
                    }
                }
            }

            if (x == endX && y == endY && z == endZ) break;
            double tNext = Math.min(Math.min(tMaxX, tMaxY), tMaxZ);
            if (tNext >= dist) break;
            if (tMaxX < tMaxY) {
                if (tMaxX < tMaxZ) {
                    x += stepX;
                    tMaxX += tDeltaX;
                } else {
                    z += stepZ;
                    tMaxZ += tDeltaZ;
                }
            } else {
                if (tMaxY < tMaxZ) {
                    y += stepY;
                    tMaxY += tDeltaY;
                } else {
                    z += stepZ;
                    tMaxZ += tDeltaZ;
                }
            }
        }

        return new Attenuation(Math.exp(-sumXRay), Math.exp(-sumNeutron));
    }

    /** 便捷：从眼睛到某个方块的透过率。 */
    public static Attenuation castToBlock(ServerLevel level, Vec3 eye, BlockPos pos) {
        return cast(level, eye, Vec3.atCenterOf(pos));
    }

    private static double[] compute(Block block, BlockState state) {
        if (state.getFluidState() != null && !state.getFluidState().isEmpty()) return ZERO_COEFFS;

        Material material = materialOf(block);
        if (material != null) {
            double zEff = Math.max(1.0D, material.getProtons());
            double muXRay = clamp(RadiationConfig.shieldingMaterialFactor() * zEff, 0.01D, 0.95D);
            double muNeutron = 0.01D + 1.2D * hydrogenShare(material, 0);
            return new double[] { muXRay, muNeutron };
        }

        // 非 GT 方块：只有能挡视线的实心方块才给默认衰减，否则"躲进洞"没有意义。
        if (!state.canOcclude()) return ZERO_COEFFS;
        return new double[] { RadiationConfig.defaultBlockXRayMu(), RadiationConfig.defaultBlockNeutronMu() };
    }

    @Nullable
    private static Material materialOf(Block block) {
        MaterialEntry entry = ChemicalHelper.getMaterialEntry(block);
        if (entry == null || entry.isEmpty()) return null;
        Material material = entry.material();
        return material.isNull() ? null : material;
    }

    /** 材料的氢质量占比（递归到组件），中子衰减只认它。 */
    private static double hydrogenShare(@Nullable Material material, int depth) {
        if (material == null || material.isNull() || depth > 6) return 0.0D;
        Element element = material.getElement();
        if (element != null) return element.protons() == 1L ? 1.0D : 0.0D;

        List<MaterialStack> components = material.getMaterialComponents();
        if (components == null || components.isEmpty()) return 0.0D;

        double total = 0.0D;
        double hydrogen = 0.0D;
        for (MaterialStack component : components) {
            if (component == null || component.isEmpty()) continue;
            total += component.amount();
            hydrogen += component.amount() * hydrogenShare(component.material(), depth + 1);
        }
        return total > 0.0D ? hydrogen / total : 0.0D;
    }

    private static double clamp(double value, double min, double max) {
        if (!Double.isFinite(value)) return min;
        return Math.max(min, Math.min(max, value));
    }
}
