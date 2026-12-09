package tech.vixhentx.mcmod.ctnhlib.radiation;

import com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper;
import com.gregtechceu.gtceu.api.data.chemical.Element;
import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.chemical.material.stack.MaterialEntry;
import com.gregtechceu.gtceu.api.data.chemical.material.stack.MaterialStack;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * GT 材料 → 辐射成分的绑定表。这是辐射引擎与 GT 注册数据之间唯一的桥。
 *
 * <p>
 * <b>为什么不是按物品登记</b>：GT 的材料派生物品（锭/粉/板/块/矿石……）是注册期批量生成的，逐个登记等于
 * 把 GT 的物品表抄一遍。这里改成两级：
 *
 * <ol>
 * <li>材料 → <b>同位素占比</b>（share，总和归一到 1）；</li>
 * <li>物品 → 材料 + 形态（{@link ChemicalHelper#getMaterialEntry}）→ 形态含料量
 * （{@code TagPrefix#getMaterialAmount}）× 堆叠数 × {@link RadiationConfig#atomsPerMaterialUnit()}。</li>
 * </ol>
 *
 * <p>
 * 占比默认<b>自动推导</b>：GT 材料自己知道元素（{@link Material#getElement()}）与合金成分
 * （{@link Material#getMaterialComponents()}），所以 {@code GTMaterials.Uranium}、{@code Pu239}、
 * {@code Radium} 这类不需要任何人工登记就能拿到正确成分；显式 {@link #bind} 只用来覆盖特例
 * （贫铀/浓缩铀配比、自定义材料等）。
 *
 * <p>
 * 查询结果按材料缓存，注册与首次查询都发生在启动期（{@code MaterialEvent} 之后），之后只读。
 */
public final class MaterialRadiationBinding {

    /** 显式登记：材料 → 同位素占比（总和应为 1，构造时会归一化）。 */
    private static final Map<Material, Map<String, Double>> EXPLICIT = new ConcurrentHashMap<>();
    /** 解析结果缓存（显式登记优先，否则自动推导）。 */
    private static final Map<Material, Map<String, Double>> RESOLVED = new ConcurrentHashMap<>();
    /** 方块 → 是否放射性，供区块扫描的 section 调色板预筛使用（必须极便宜）。 */
    private static final Map<Block, Boolean> BLOCK_RADIOACTIVE = new ConcurrentHashMap<>();

    /** 流体按"一格 = 1000 材料单位"折算（GT 的 mB 语义）。 */
    private static final double FLUID_UNITS_PER_BLOCK = 1000.0D;
    /** 合金递归深度上限，防止异常材料图把调用栈打穿。 */
    private static final int MAX_DEPTH = 8;

    private MaterialRadiationBinding() {}

    /**
     * 显式登记一个材料的同位素占比（覆盖自动推导）。
     *
     * @param shares {@code isotopeId → 占比}，非正数会被丢弃，最后按总和归一化
     */
    public static void bind(Material material, Map<String, Double> shares) {
        if (material == null || material.isNull()) return;
        Map<String, Double> normalized = normalize(shares);
        if (normalized.isEmpty()) {
            EXPLICIT.remove(material);
            RESOLVED.remove(material);
        } else {
            EXPLICIT.put(material, normalized);
            RESOLVED.put(material, normalized);
        }
    }

    /** 便捷：单同位素材料的登记（例如纯 Pu-239 的 1.0 占比）。 */
    public static void bind(Material material, String isotopeId, double share) {
        bind(material, Map.of(isotopeId, share));
    }

    public static boolean has(Material material) {
        return !sharesOf(material).isEmpty();
    }

    /**
     * 材料的 NuclearCraft 辐射标度（每物品 Rad/tick，按同位素占比加权）。
     *
     * <p>
     * 0 表示这个材料的同位素在 NC 里都没有数值——此时只走 Bq 物理通道。
     */
    public static double nuclearCraftRadiation(@Nullable Material material) {
        Map<String, Double> shares = sharesOf(material);
        if (shares.isEmpty()) return 0.0D;
        double sum = 0.0D;
        for (Map.Entry<String, Double> entry : shares.entrySet()) {
            Isotope isotope = IsotopeRegistry.get(entry.getKey());
            if (isotope == null) continue;
            sum += entry.getValue() * isotope.nuclearCraftRadiation();
        }
        return sum;
    }

    /** 物品栈的 NuclearCraft 辐射标度（Rad/tick，未乘堆叠数）。 */
    public static double nuclearCraftRadiation(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0.0D;
        MaterialEntry entry = ChemicalHelper.getMaterialEntry(stack.getItem());
        if (entry == null || entry.isEmpty()) return 0.0D;
        return nuclearCraftRadiation(entry.material());
    }

    /**
     * 方块状态是否可能带辐射（按方块缓存）。
     *
     * <p>
     * 这是区块扫描的热路径判定：{@code LevelChunkSection#maybeHas} 会拿它对整个 16³ section 的调色板做判断，
     * 所以必须只是"一次 map 查表"，绝不能在里面构造 {@link RadiationProfile}。
     */
    public static boolean isRadioactiveState(@Nullable BlockState state) {
        if (state == null || state.isAir()) return false;
        Block block = state.getBlock();
        Boolean cached = BLOCK_RADIOACTIVE.get(block);
        if (cached != null) return cached;
        boolean radioactive = isRadioactiveBlock(block);
        BLOCK_RADIOACTIVE.put(block, radioactive);
        return radioactive;
    }

    private static boolean isRadioactiveBlock(Block block) {
        MaterialEntry entry = ChemicalHelper.getMaterialEntry(block);
        return entry != null && !entry.isEmpty() && has(entry.material());
    }

    /** 材料的同位素占比；无辐射成分时返回空表。 */
    public static Map<String, Double> sharesOf(@Nullable Material material) {
        if (material == null || material.isNull()) return Map.of();
        Map<String, Double> cached = RESOLVED.get(material);
        if (cached != null) return cached;
        Map<String, Double> explicit = EXPLICIT.get(material);
        Map<String, Double> resolved = explicit != null ? explicit : normalize(derive(material, 0, new HashSet<>()));
        RESOLVED.put(material, resolved);
        return resolved;
    }

    /**
     * 材料的辐射成分。
     *
     * @param materialUnits GT 材料量（1 锭 ≈ {@code TagPrefix.ingot.getMaterialAmount()} 单位），
     *                      乘上 {@link RadiationConfig#atomsPerMaterialUnit()} 得到原子数
     */
    @Nullable
    public static RadiationProfile profileOf(@Nullable Material material, double materialUnits, long now) {
        if (!(materialUnits > 0.0D)) return null;
        Map<String, Double> shares = sharesOf(material);
        if (shares.isEmpty()) return null;
        double atomsPerUnit = RadiationConfig.atomsPerMaterialUnit();
        if (!(atomsPerUnit > 0.0D)) return null;

        RadiationProfile profile = RadiationProfile.empty();
        for (Map.Entry<String, Double> entry : shares.entrySet()) {
            Isotope isotope = IsotopeRegistry.get(entry.getKey());
            if (isotope == null) continue;
            double atoms = entry.getValue() * materialUnits * atomsPerUnit;
            if (!(atoms > 0.0D)) continue;
            profile.put(new IsotopeStack(isotope, atoms, now));
        }
        return profile.isEmpty() ? null : profile;
    }

    /**
     * 物品栈的辐射成分：材料来自 {@link ChemicalHelper#getMaterialEntry}，数量来自
     * {@code TagPrefix#getMaterialAmount} × 堆叠数。
     */
    @Nullable
    public static RadiationProfile profileOf(ItemStack stack, long now) {
        if (stack == null || stack.isEmpty()) return null;
        MaterialEntry entry = ChemicalHelper.getMaterialEntry(stack.getItem());
        if (entry == null || entry.isEmpty()) return null;
        long perItem = Math.max(1L, entry.tagPrefix().getMaterialAmount(entry.material()));
        return profileOf(entry.material(), (double) perItem * stack.getCount(), now);
    }

    /** 方块状态的辐射成分（方块 → 对应物品 → 材料）。 */
    @Nullable
    public static RadiationProfile profileOf(BlockState state, long now) {
        if (state == null || state.isAir()) return null;
        MaterialEntry entry = ChemicalHelper.getMaterialEntry(state.getBlock());
        if (entry == null || entry.isEmpty()) return null;
        long perItem = Math.max(1L, entry.tagPrefix().getMaterialAmount(entry.material()));
        return profileOf(entry.material(), (double) perItem, now);
    }

    /** 流体的辐射成分（一格 = 1000 材料单位）。 */
    @Nullable
    public static RadiationProfile profileOf(FluidState state, long now) {
        if (state == null || state.isEmpty()) return null;
        Material material = ChemicalHelper.getMaterial(state.getType());
        if (material == null || material.isNull()) return null;
        return profileOf(material, FLUID_UNITS_PER_BLOCK, now);
    }

    /** 材料 → 同位素占比的自动推导。 */
    private static Map<String, Double> derive(Material material, int depth, Set<Material> visiting) {
        if (material == null || material.isNull() || depth > MAX_DEPTH) return Map.of();
        if (!visiting.add(material)) return Map.of();
        try {
            Element element = material.getElement();
            if (element != null) {
                String isotopeId = BuiltinIsotopes.isotopeForElement(element);
                return isotopeId == null ? Map.of() : Map.of(isotopeId, 1.0D);
            }

            List<MaterialStack> components = material.getMaterialComponents();
            if (components == null || components.isEmpty()) return Map.of();

            double total = 0.0D;
            for (MaterialStack component : components) {
                if (component == null || component.isEmpty()) continue;
                total += component.amount();
            }
            if (!(total > 0.0D)) return Map.of();

            Map<String, Double> merged = new HashMap<>();
            for (MaterialStack component : components) {
                if (component == null || component.isEmpty()) continue;
                double fraction = component.amount() / total;
                Map<String, Double> child = derive(component.material(), depth + 1, visiting);
                for (Map.Entry<String, Double> entry : child.entrySet()) {
                    merged.merge(entry.getKey(), entry.getValue() * fraction, Double::sum);
                }
            }
            return merged.isEmpty() ? Map.of() : Map.copyOf(merged);
        } finally {
            visiting.remove(material);
        }
    }

    private static Map<String, Double> normalize(@Nullable Map<String, Double> shares) {
        if (shares == null || shares.isEmpty()) return Map.of();
        double total = 0.0D;
        Map<String, Double> positive = new HashMap<>();
        for (Map.Entry<String, Double> entry : shares.entrySet()) {
            double value = entry.getValue() == null ? 0.0D : entry.getValue();
            if (entry.getKey() == null || !(value > 0.0D)) continue;
            positive.put(entry.getKey(), value);
            total += value;
        }
        if (!(total > 0.0D)) return Map.of();
        Map<String, Double> normalized = new HashMap<>(positive.size());
        for (Map.Entry<String, Double> entry : positive.entrySet()) {
            normalized.put(entry.getKey(), entry.getValue() / total);
        }
        return Map.copyOf(normalized);
    }

    /** 仅供测试/重载：清掉缓存但不丢显式登记。 */
    public static void invalidateCache() {
        RESOLVED.clear();
        RESOLVED.putAll(EXPLICIT);
    }

    /** 仅供测试/重载：清空全部登记。 */
    public static void clear() {
        EXPLICIT.clear();
        RESOLVED.clear();
        BLOCK_RADIOACTIVE.clear();
    }

    /** 已解析出辐射成分的材料数（不含"查过但没有辐射"的材料）。 */
    public static int size() {
        int count = 0;
        for (Map<String, Double> shares : RESOLVED.values()) {
            if (!shares.isEmpty()) count++;
        }
        return count;
    }
}
