package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 本底辐射 provider 链。
 *
 * <p>
 * 注册发生在启动期（各模块 {@code FXMLLoadCompleteEvent} 之前），{@link #freeze()} 之后拒绝新增。
 * 查询按优先级从高到低遍历，第一个返回非 null 的 provider 决定结果；全都不表态时用
 * {@link RadiationConfig#defaultBackgroundSvPerHour()}。
 *
 * <p>
 * 典型用法（Astral）：把自身行星/轨道环境里的辐射分量换算成 Sv/h 注册为 priority 100 的 provider，
 * 这样"太空本底"与"世界里的源场"在同一套剂量管线里相加，而不是各算一套。
 */
public final class RadiationBackground {

    private record Provider(int priority, IBackgroundRadiation source) {}

    private static final List<Provider> PROVIDERS = new CopyOnWriteArrayList<>();

    private static volatile List<Provider> sorted = List.of();
    private static volatile boolean frozen;

    private RadiationBackground() {}

    /**
     * 注册一个本底 provider。
     *
     * @param priority 优先级，数值越大越先询问；同优先级按注册顺序
     */
    public static void register(int priority, IBackgroundRadiation provider) {
        if (provider == null) {
            throw new IllegalArgumentException("Background radiation provider must not be null");
        }
        if (frozen) {
            throw new IllegalStateException("Background radiation providers are frozen");
        }
        PROVIDERS.add(new Provider(priority, provider));
        resort();
    }

    public static void freeze() {
        frozen = true;
        resort();
    }

    /** 仅供测试/重载；冻结后调用会抛异常。 */
    public static void clear() {
        if (frozen) {
            throw new IllegalStateException("Background radiation providers are frozen");
        }
        PROVIDERS.clear();
        resort();
    }

    public static int size() {
        return PROVIDERS.size();
    }

    /**
     * 该位置的环境本底剂量率（Sv/h）。永不返回负数。
     */
    public static double svPerHour(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return 0.0D;
        ResourceKey<Biome> biome = level.getBiome(pos).unwrapKey().orElse(null);
        for (Provider provider : sorted) {
            Double value;
            try {
                value = provider.source().svPerHour(level, pos, biome);
            } catch (RuntimeException broken) {
                // 单个 provider 出错不能拖垮整条剂量管线。
                continue;
            }
            if (value == null) continue;
            return Double.isFinite(value) && value > 0.0D ? value : 0.0D;
        }
        return RadiationConfig.defaultBackgroundSvPerHour();
    }

    /** 调试/命令用：列出已注册 provider 的优先级顺序。 */
    public static List<String> describe() {
        List<String> out = new ArrayList<>(sorted.size());
        for (Provider provider : sorted) {
            out.add(provider.priority() + " -> " + provider.source().getClass().getSimpleName());
        }
        return out;
    }

    private static void resort() {
        List<Provider> copy = new ArrayList<>(PROVIDERS);
        copy.sort(Comparator.comparingInt(Provider::priority).reversed());
        sorted = List.copyOf(copy);
    }

    /** 便捷：把"只按维度/群系给常量"的 provider 包一层，避免每个模块都写匿名类。 */
    public static IBackgroundRadiation constant(double svPerHour) {
        double value = Math.max(0.0D, svPerHour);
        return (level, pos, biome) -> value;
    }

    /** 便捷：只在指定维度生效的常量 provider。 */
    public static IBackgroundRadiation dimension(ResourceKey<net.minecraft.world.level.Level> dimension,
                                                 double svPerHour) {
        double value = Math.max(0.0D, svPerHour);
        return (level, pos, biome) -> level.dimension().equals(dimension) ? value : null;
    }

    /** 便捷：按群系查表，未命中返回 null 交给下一个 provider。 */
    public static IBackgroundRadiation biomes(java.util.Map<ResourceKey<Biome>, Double> table) {
        return (@Nullable ServerLevel level, @Nullable BlockPos pos, @Nullable ResourceKey<Biome> biome) -> {
            if (biome == null) return null;
            return table.get(biome);
        };
    }
}
