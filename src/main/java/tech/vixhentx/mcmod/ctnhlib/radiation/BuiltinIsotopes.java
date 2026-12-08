package tech.vixhentx.mcmod.ctnhlib.radiation;

import com.gregtechceu.gtceu.api.data.chemical.Element;

import java.util.HashMap;
import java.util.Map;

/**
 * 内置同位素表：真实半衰期 + 四通道发射强度 + NuclearCraft 的辐射标度。
 *
 * <p>
 * 放在代码里而不是数据包里，是因为它们是<b>物理常数</b>而不是玩法内容：GT 的 {@code GTElements} 表同样
 * 硬编码在代码里。数据包覆盖留给后续阶段（{@code data/ctnhlib/radiation/isotopes/*.json}），届时同名 id
 * 以数据包为准。
 *
 * <p>
 * 同时提供"元素 (质子数, 质量数) → 同位素 id"的映射，这是 {@link MaterialRadiationBinding} 自动推导
 * GT 材料辐射成分的依据：只要 GT 说这个材料的元素是 U-238，我们不需要任何人工登记就知道它有多毒。
 *
 * <p>
 * <b>NuclearCraft 标度</b>：第三组数值来自 {@code igentuman/NuclearCraft-Neoteric} 的
 * {@code igentuman.nc.setup.entries.Isotopes#addIsotope(name, radiation)}（每物品 Rad/tick）。它只用于
 * {@link RadiationCompat} 那条兼容通道；0 表示 NC 没有这个同位素的数据，只能走 Bq 物理通道。
 */
public final class BuiltinIsotopes {

    public static final String U238 = id("u238");
    public static final String U235 = id("u235");
    public static final String TH232 = id("th232");
    public static final String RA226 = id("ra226");
    public static final String RN222 = id("rn222");
    public static final String PU239 = id("pu239");
    public static final String PU241 = id("pu241");
    public static final String AM241 = id("am241");
    public static final String NP237 = id("np237");
    public static final String CS137 = id("cs137");
    public static final String SR90 = id("sr90");
    public static final String I131 = id("i131");
    public static final String CO60 = id("co60");
    public static final String H3 = id("h3");
    public static final String C14 = id("c14");
    public static final String PM147 = id("pm147");

    /** (质子数, 质量数) → 同位素 id。用于 GT 显式注册过的同位素元素。 */
    private static final Map<Long, String> BY_ELEMENT = new HashMap<>();

    /**
     * 质子数 → "最常见的天然同位素" id。用于 GT 里**非同位素**的天然元素。
     *
     * <p>
     * 为什么不按 GT 的质量数匹配：GT 的天然元素中子数并不可靠——Rn 写成 220（实际 222）、Th 写成 230
     * （实际 232）、Ra 写成 224（实际 226）、Na 写成 22（实际 23）。按质子数查这张表才稳。
     *
     * <p>
     * 表里只放**天然放射性**的元素；没登记的（H/C/Co/Na/Ir…）一律视为稳定、不产生辐射。Co-60、Cs-137、
     * Sr-90、Na-22、Ir-192 这些活化/裂变产物不是天然元素，只能由 {@code bindMaterial} 或数据包显式指定。
     */
    private static final Map<Long, String> NATURAL_ISOTOPE = new HashMap<>();

    /** 真实世界里"稳定"的同位素在游戏里给一个足够长的半衰期占位，仍会被判为静态同位素。 */
    private static final double PRACTICALLY_STABLE_YEARS = 1.0e9D;

    private static volatile boolean registered;

    private BuiltinIsotopes() {}

    private static String id(String path) {
        return RadiationIds.MOD_ID + ":" + path;
    }

    /** 启动期调用一次；重复调用无副作用。 */
    public static synchronized void registerAll() {
        if (registered) return;
        registered = true;

        // ---- 天然铀/钍链 ----
        add("u238", 92, 238, 4.468e9D, 0.0002D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("u235", 92, 235, 7.04e8D, 0.02D, 0.15F, 1.0F, 0.0F, 0.0F);
        add("u234", 92, 234, 2.455e5D, 0.013D, 0.05F, 1.0F, 0.0F, 0.0F);
        add("u233", 92, 233, 1.592e5D, 0.003D, 0.05F, 1.0F, 0.0F, 0.0F);
        add("th232", 90, 232, 1.405e10D, 0.002D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("th230", 90, 230, 7.54e4D, 0.0009D, 0.03F, 1.0F, 0.0F, 0.0F);
        add("ra226", 88, 226, 1600.0D, 0.0D, 0.04F, 1.0F, 0.0F, 0.0F, RN222, 1.0D);
        add("rn222", 86, 222, 3.8235D / 365.25D, 0.0D, 0.01F, 1.0F, 0.0F, 0.0F);

        // ---- 超铀 ----
        add("np236", 93, 236, 1.54e5D, 0.006D, 0.03F, 1.0F, 0.0F, 0.0F);
        add("np237", 93, 237, 2.144e6D, 0.00047D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("pu238", 94, 238, 87.7D, 0.011D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("pu239", 94, 239, 24110.0D, 0.05D, 0.03F, 1.0F, 0.0F, 0.001F);
        add("pu241", 94, 241, 14.35D, 0.071D, 0.001F, 0.0002F, 1.0F, 0.0F);
        add("pu242", 94, 242, 3.75e5D, 0.002D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("am241", 95, 241, 432.2D, 0.02D, 0.36F, 1.0F, 0.0F, 0.0F);
        add("am242", 95, 242, 16.02D / 24.0D, 0.07D, 0.1F, 1.0F, 0.0F, 0.0F);
        add("am243", 95, 243, 7370.0D, 0.0013D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("cm243", 96, 243, 29.1D, 0.034D, 0.05F, 1.0F, 0.0F, 0.0F);
        add("cm245", 96, 245, 8500.0D, 0.0012D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("cm246", 96, 246, 4760.0D, 0.0021D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("cm247", 96, 247, 1.56e7D, 0.0004D, 0.02F, 1.0F, 0.0F, 0.0F);
        add("bk247", 97, 247, 1380.0D, 0.0075D, 0.03F, 1.0F, 0.0F, 0.0F);
        add("bk248", 97, 248, 9.0D, 0.003D, 0.05F, 0.0001F, 1.0F, 0.0F);
        add("cf249", 98, 249, 351.0D, 0.002D, 0.03F, 1.0F, 0.0F, 0.0F);
        add("cf250", 98, 250, 13.08D, 0.076D, 0.05F, 1.0F, 0.0F, 0.0F);
        add("cf251", 98, 251, 898.0D, 0.005D, 0.03F, 1.0F, 0.0F, 0.0F);
        add("cf252", 98, 252, 2.645D, 0.38D, 0.05F, 1.0F, 0.0F, 0.03F);

        // ---- 裂变产物 / 医用 / 工业 ----
        add("cs137", 55, 137, 30.17D, 0.0D, 0.85F, 0.0F, 1.0F, 0.0F);
        add("sr90", 38, 90, 28.79D, 0.0D, 0.0F, 0.0F, 1.0F, 0.0F);
        add("i131", 53, 131, 8.0252D / 365.25D, 0.0D, 0.8F, 0.0F, 1.0F, 0.0F);
        add("co60", 27, 60, 5.2713D, 0.1D, 2.0F, 0.0F, 1.0F, 0.0F);
        add("ir192", 77, 192, 73.83D / 365.25D, 0.1D, 2.0F, 0.0F, 1.0F, 0.0F);
        add("na22", 11, 22, 2.6018D, 0.1D, 1.8F, 0.0F, 1.0F, 0.0F);
        add("pm147", 61, 147, 2.62D, 0.0D, 0.0F, 0.0F, 1.0F, 0.0F);
        add("be7", 4, 7, 53.22D / 365.25D, 0.1D, 0.5F, 0.0F, 1.0F, 0.0F);
        add("h3", 1, 3, 12.32D, 0.0D, 0.0F, 0.0F, 1.0F, 0.0F);
        add("c14", 6, 14, 5730.0D, 0.0D, 0.0F, 0.0F, 1.0F, 0.0F);

        // ---- NC 里有数值、但真实世界里几乎稳定的核素（游戏内视为静态） ----
        add("li6", 3, 6, PRACTICALLY_STABLE_YEARS, 0.002D, 0.0F, 0.0F, 0.0F, 0.0F);
        add("li7", 3, 7, PRACTICALLY_STABLE_YEARS, 0.002D, 0.0F, 0.0F, 0.0F, 0.0F);
        add("b10", 5, 10, PRACTICALLY_STABLE_YEARS, 0.001D, 0.0F, 0.0F, 0.0F, 0.0F);
        add("b11", 5, 11, PRACTICALLY_STABLE_YEARS, 0.007D, 0.0F, 0.0F, 0.0F, 0.0F);
        add("mg24", 12, 24, PRACTICALLY_STABLE_YEARS, 0.1D, 0.0F, 0.0F, 0.0F, 0.0F);
        add("mg26", 12, 26, PRACTICALLY_STABLE_YEARS, 0.1D, 0.0F, 0.0F, 0.0F, 0.0F);
        add("ca48", 20, 48, 4.4e19D, 0.1D, 0.0F, 0.0F, 0.0F, 0.0F);

        // 天然放射性元素的"最常见天然同位素"。GT 的天然元素中子数不可靠，按质子数查这张表。
        NATURAL_ISOTOPE.put(92L, U238); // 铀：天然铀 99.3% 是 U-238
        NATURAL_ISOTOPE.put(90L, TH232);
        NATURAL_ISOTOPE.put(88L, RA226);
        NATURAL_ISOTOPE.put(86L, RN222);
        NATURAL_ISOTOPE.put(93L, NP237);
        NATURAL_ISOTOPE.put(94L, PU239); // 钚：最常用/最长寿的代表
        NATURAL_ISOTOPE.put(95L, id("am243"));
        NATURAL_ISOTOPE.put(96L, id("cm247"));
        NATURAL_ISOTOPE.put(97L, id("bk247"));
        NATURAL_ISOTOPE.put(98L, id("cf251"));
        NATURAL_ISOTOPE.put(61L, PM147); // 钷没有稳定同位素
    }

    /**
     * 注册一个同位素并登记元素映射。
     *
     * @param path          id 的 path 部分
     * @param halfLifeYears 真实半衰期（年）
     * @param ncRadiation   NuclearCraft 标度（每物品 Rad/tick），0 表示无
     */
    private static void add(String path, long protons, long mass, double halfLifeYears,
                            double ncRadiation, float xRay, float alpha, float beta, float neutron) {
        Isotope.Builder builder = Isotope.of(id(path))
                .emissions(xRay, alpha, beta, neutron)
                .halfLifeYears(halfLifeYears)
                .nuclearCraftRadiation(ncRadiation);
        register(builder, protons, mass);
    }

    /** 同上，另外登记一条衰变出边（必须在 build 之前加，否则注册出去的实例没有这条边）。 */
    private static void add(String path, long protons, long mass, double halfLifeYears,
                            double ncRadiation, float xRay, float alpha, float beta, float neutron,
                            String daughter, double probability) {
        Isotope.Builder builder = Isotope.of(id(path))
                .emissions(xRay, alpha, beta, neutron)
                .halfLifeYears(halfLifeYears)
                .nuclearCraftRadiation(ncRadiation)
                .branch(daughter, probability);
        register(builder, protons, mass);
    }

    private static void register(Isotope.Builder builder, long protons, long mass) {
        Isotope isotope = builder.build();
        IsotopeRegistry.register(isotope);
        BY_ELEMENT.put(key(protons, mass), isotope.id());
    }

    /**
     * 元素 → 同位素 id（GT 材料自动推导入口）。
     *
     * <p>
     * 分两种，对应 GT 的 {@code Element#isIsotope()}：
     *
     * <ul>
     * <li><b>同位素元素</b>（{@code U235}、{@code Pu241}、{@code T}…）：GT 注册时指定了中子数，按
     * {@code (质子数, 质量数)} 精确匹配。质量数优先取名称里的 {@code -<数字>}，因为 GT 有些条目的中子数
     * 写错了——{@code Pu241} 写成 94+149=243。</li>
     * <li><b>天然元素</b>（{@code Co}、{@code Na}、{@code U}…）：GT 的中子数不可靠（Rn 写成 220、Th 写成
     * 230、Ra 写成 224、Na 写成 22），所以按质子数查 {@link #NATURAL_ISOTOPE} 取最常见的天然同位素；
     * 没登记的视为稳定元素，返回 null。</li>
     * </ul>
     *
     * <p>
     * 这样天然钴（Co-59）不会被匹配成 Co-60，天然钠（22）也不会撞上 Na-22——那些是活化/裂变产物，
     * 只能由 {@code bindMaterial} 或数据包显式指定。
     */
    public static String isotopeForElement(Element element) {
        if (element == null) return null;
        long protons = element.protons();
        if (element.isIsotope()) {
            long mass = massFromName(element.name());
            if (mass <= 0L) mass = element.mass();
            return BY_ELEMENT.get(key(protons, mass));
        }
        return NATURAL_ISOTOPE.get(protons);
    }

    /** 从 "Plutonium-241" 之类的名称里取质量数；没有则返回 -1。 */
    private static long massFromName(String name) {
        if (name == null) return -1L;
        int dash = name.lastIndexOf('-');
        if (dash < 0 || dash == name.length() - 1) return -1L;
        int index = dash + 1;
        long value = 0L;
        while (index < name.length()) {
            char c = name.charAt(index++);
            if (c < '0' || c > '9') return -1L;
            value = value * 10L + (c - '0');
            if (value > 1024L) return -1L;
        }
        return value > 0L ? value : -1L;
    }

    private static long key(long protons, long mass) {
        return (protons << 32) | (mass & 0xFFFFFFFFL);
    }
}
