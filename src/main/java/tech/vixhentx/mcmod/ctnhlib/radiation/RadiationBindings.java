package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;

import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 物品 / 方块 / 流体 → 辐射成分的绑定表。
 *
 * <p>
 * 注册进来的是"模板"（{@code Supplier<RadiationProfile>}，每次取用时深拷贝并重置时间戳），所以模板本身
 * 不会被任何地方意外衰减。查询完全无锁，可以安全地在将来的 worker 线程里调用。
 *
 * <p>
 * 现阶段只支持直接登记对象；tag 绑定（{@code #c:isotopes/uranium} 这类）留给数据层实现，届时只需在
 * {@link #of(ItemStack, long)} 的查表后面追加一次 tag 解析，不需要改调用方。
 *
 * <p>
 * <b>刻意不做的事</b>：这里不认识 GT 的 {@code Material}。材料 → 同位素的换算放在消费模块（或后续的
 * {@code MaterialRadiationBinding}），因为那需要依赖 GT API，而本包只该依赖 Minecraft/Forge。
 */
public final class RadiationBindings {

    private static final Map<Item, Supplier<RadiationProfile>> ITEMS = new ConcurrentHashMap<>();
    private static final Map<Block, Supplier<RadiationProfile>> BLOCKS = new ConcurrentHashMap<>();
    private static final Map<Fluid, Supplier<RadiationProfile>> FLUIDS = new ConcurrentHashMap<>();

    private RadiationBindings() {}

    public static void bindItem(Item item, Supplier<RadiationProfile> template) {
        ITEMS.put(Objects.requireNonNull(item, "item"), Objects.requireNonNull(template, "template"));
    }

    /** 便捷：绑定一份固定成分（会被深拷贝，可复用同一个模板实例）。 */
    public static void bindItem(Item item, RadiationProfile template) {
        bindItem(item, () -> template);
    }

    public static void bindBlock(Block block, Supplier<RadiationProfile> template) {
        BLOCKS.put(Objects.requireNonNull(block, "block"), Objects.requireNonNull(template, "template"));
    }

    public static void bindBlock(Block block, RadiationProfile template) {
        bindBlock(block, () -> template);
    }

    public static void bindFluid(Fluid fluid, Supplier<RadiationProfile> template) {
        FLUIDS.put(Objects.requireNonNull(fluid, "fluid"), Objects.requireNonNull(template, "template"));
    }

    public static void bindFluid(Fluid fluid, RadiationProfile template) {
        bindFluid(fluid, () -> template);
    }

    /**
     * 物品的辐射成分。
     *
     * @param now 当前游戏 tick，作为返回副本的衰减基准
     * @return 未绑定或成分为空时返回 null
     */
    @Nullable
    public static RadiationProfile of(ItemStack stack, long now) {
        if (stack == null || stack.isEmpty()) return null;
        return resolve(ITEMS.get(stack.getItem()), now);
    }

    /** 方块（方块状态 → 方块对象）的辐射成分。 */
    @Nullable
    public static RadiationProfile of(BlockState state, long now) {
        if (state == null) return null;
        return resolve(BLOCKS.get(state.getBlock()), now);
    }

    /** 流体的辐射成分。 */
    @Nullable
    public static RadiationProfile of(FluidState state, long now) {
        if (state == null || state.isEmpty()) return null;
        return resolve(FLUIDS.get(state.getType()), now);
    }

    public static boolean isRadioactive(ItemStack stack) {
        return of(stack, 0L) != null;
    }

    @Nullable
    private static RadiationProfile resolve(@Nullable Supplier<RadiationProfile> template, long now) {
        if (template == null) return null;
        RadiationProfile profile = template.get();
        if (profile == null || profile.isEmpty()) return null;
        return profile.copy(now);
    }

    /** 仅供测试/数据包重载使用。 */
    public static void clear() {
        ITEMS.clear();
        BLOCKS.clear();
        FLUIDS.clear();
    }

    public static int size() {
        return ITEMS.size() + BLOCKS.size() + FLUIDS.size();
    }
}
