package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;

import org.jetbrains.annotations.Nullable;

/**
 * 本底辐射 provider：回答"这个位置的环境本底是多少 Sv/h"。
 *
 * <p>
 * 依赖倒置缝：Lib 不能依赖任何内容模块，所以维度/群系本底由消费模块注册进来。
 * 返回 {@code null} 表示"我不表态"，交给下一个（更低优先级的）provider；返回 {@code 0.0} 表示
 * "我明确保证这里没有本底"，会**终止**后续 provider 的查询。
 *
 * <p>
 * 没有 provider 表态时使用 {@link RadiationConfig#defaultBackgroundSvPerHour()}。
 *
 * <p>
 * 实现必须是只读且无副作用的：它会被每个玩家每个采样间隔调用一次。
 */
@FunctionalInterface
public interface IBackgroundRadiation {

    /**
     * @param level 服务端世界
     * @param pos   采样位置（实体脚部方块）
     * @param biome 该位置的群系 key，未注册的群系为 null
     * @return 本底剂量率（Sv/h）；null 表示不表态
     */
    @Nullable
    Double svPerHour(ServerLevel level, BlockPos pos, @Nullable ResourceKey<Biome> biome);
}
