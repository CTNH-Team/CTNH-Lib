package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import org.jetbrains.annotations.Nullable;

/**
 * 世界源的生命周期接线：区块加载排队扫描、卸载撤源、掉落物登记、工作线程启停。
 *
 * <p>
 * 与 {@link RadiationTicker}（节拍与剂量）分开：这里只处理"什么时候有源"，那里处理"多久算一次"。
 */
public final class RadiationWorldEvents {

    private RadiationWorldEvents() {}

    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        RadiationField.startWorker();
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        RadiationField.stopWorker();
        RadiationSourceRegistry.unloadAll();
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            RadiationField.unload(level);
            RadiationSourceRegistry.unload(level);
        }
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        RadiationSourceRegistry.get(level).untrackChunk(event.getChunk().getPos());
    }

    /**
     * 方块被放置：立刻登记为源。
     *
     * <p>
     * <b>为什么必须有这条</b>：区块扫描只在 {@link ChunkEvent.Load} 排队，而玩家放方块时区块早已加载完毕，
     * 扫描窗口早就过去了。没有这条钩子，任何"亲手放下去的放射性方块"都永远不会成为源——扫描只能兜住
     * "区块重新加载时已经存在"的方块。
     */
    @SubscribeEvent
    public static void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!RadiationConfig.worldSourcesEnabled()) return;
        BlockState state = event.getPlacedBlock();
        if (!MaterialRadiationBinding.isRadioactiveState(state)) return;
        long now = level.getGameTime();
        RadiationProfile profile = MaterialRadiationBinding.profileOf(state, now);
        if (profile == null) return;
        RadiationSourceRegistry.get(level).registerBlock(event.getPos(), profile, now);
    }

    /** 方块被破坏：撤源。 */
    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        RadiationSourceRegistry.get(level).removeBlock(event.getPos());
    }

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!RadiationConfig.droppedItemRadiationEnabled()) return;
        if (!(event.getEntity() instanceof ItemEntity itemEntity)) return;

        RadiationProfile profile = profileOf(itemEntity.getItem(), level.getGameTime());
        if (profile == null) return;
        RadiationSourceRegistry.get(level).registerItemEntity(itemEntity.getUUID(),
                itemEntity.blockPosition(), profile, level.getGameTime());
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getEntity() instanceof ItemEntity itemEntity)) return;
        RadiationSourceRegistry.get(level).removeItemEntity(itemEntity.getUUID());
    }

    @Nullable
    private static RadiationProfile profileOf(ItemStack stack, long now) {
        RadiationProfile explicit = RadiationBindings.of(stack, now);
        return explicit != null ? explicit : MaterialRadiationBinding.profileOf(stack, now);
    }

    /** 便捷：把一块位置显式登记为世界源（机器/多方块泄漏时调用）。 */
    public static void registerBlockSource(ServerLevel level, BlockPos pos, RadiationProfile profile) {
        RadiationSourceRegistry.get(level).registerBlock(pos, profile, level.getGameTime());
    }

    public static void unregisterBlockSource(ServerLevel level, BlockPos pos) {
        RadiationSourceRegistry.get(level).removeBlock(pos);
    }

    /** 便捷：把一个实体的当前位置同步给源表（移动后调用）。 */
    public static void moveSource(ServerLevel level, Entity entity) {
        RadiationSourceRegistry.get(level).moveItemEntity(entity.getUUID(), entity.blockPosition());
    }
}
