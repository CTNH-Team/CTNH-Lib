package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import tech.vixhentx.mcmod.ctnhlib.CTNHLib;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 剂量采样节拍器：世界场与实体剂量两条时钟。
 *
 * <p>
 * 两条时钟刻意分开：
 *
 * <ul>
 * <li><b>世界时钟</b>（{@link RadiationConfig#worldIntervalTicks()}）：扫描排队区块、同步掉落物坐标、源衰变、
 * 区块污染沉积、提交场计算。这一层不需要玩家站在旁边。</li>
 * <li><b>实体时钟</b>（{@link RadiationConfig#entityIntervalTicks()}）：给每个玩家累加一次剂量，来源是本底 +
 * 背包 + 世界场 + 区块污染四项之和。</li>
 * </ul>
 *
 * <p>
 * 工作线程的结果每 tick 回投（{@link RadiationField#drainMainThreadTasks()}），不受辐射开关影响，
 * 否则关掉引擎后残留任务会泄漏。
 */
public final class RadiationTicker {

    private RadiationTicker() {}

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (!(event.level instanceof ServerLevel level)) return;

        RadiationField.drainMainThreadTasks();

        if (!RadiationConfig.enabled()) return;
        long now = level.getGameTime();

        int worldInterval = RadiationConfig.worldIntervalTicks();
        if (now % worldInterval == 0L) {
            tickWorld(level, now, worldInterval);
        }

        int entityInterval = RadiationConfig.entityIntervalTicks();
        if (now % entityInterval != 0L) return;
        double intervalSeconds = entityInterval * RadiationUnits.SECONDS_PER_TICK;
        // 源列表每轮采一次，整轮玩家共用（避免每个玩家各遍历一次源表）。
        List<RadiationSource> sources = RadiationConfig.worldSourcesEnabled() ?
                RadiationSourceRegistry.get(level).activeSources(now) : List.of();
        for (ServerPlayer player : level.players()) {
            if (!isExposed(player)) continue;
            sample(level, player, intervalSeconds, now, sources);
        }
    }

    private static void tickWorld(ServerLevel level, long now, int worldInterval) {
        // 污染衰变独立于"有没有源"：源没了、甚至世界源关掉了，残留污染也要继续按半衰期衰减。
        RadiationSourceRegistry.get(level).decayContamination(level, now);

        if (!RadiationConfig.worldSourcesEnabled()) return;

        RadiationSourceRegistry registry = RadiationSourceRegistry.get(level);
        registry.scanAroundPlayers(level, RadiationConfig.chunksPerScanInterval());
        registry.refreshItemSources(level);
        registry.tickDecay(now);
        registry.contaminate(level, now, worldInterval * RadiationUnits.SECONDS_PER_TICK);

        Set<Long> keys = new HashSet<>();
        for (ServerPlayer player : level.players()) {
            keys.add(SubChunkRadVector.keyOf(player.getBlockX(), player.getBlockY(), player.getBlockZ()));
        }
        if (keys.isEmpty()) return;

        List<RadiationSource> sources = registry.activeSources(now);
        RadiationField.get(level).submit(level, sources, keys, now);
    }

    /** 创造/旁观只做模拟与显示，不累积伤害剂量。 */
    private static boolean isExposed(ServerPlayer player) {
        return !player.isCreative() && !player.isSpectator() && player.isAlive();
    }

    private static void sample(ServerLevel level, ServerPlayer player, double intervalSeconds, long now,
                               List<RadiationSource> sources) {
        BlockPos pos = player.blockPosition();
        double background = RadiationBackground.svPerHour(level, pos);
        double inventory = RadiationInventorySource.svPerHour(player, now);
        double field = RadiationField.get(level).sampleDirectSvPerHour(level, player.getEyePosition(), sources, now);
        double contamination = RadiationSourceRegistry.contaminationSvPerHour(level, pos, player.isInWater());
        double svPerHour = background + inventory + field + contamination;

        double sv = RadiationUnits.doseOfInterval(svPerHour, intervalSeconds);
        RadiationDoseStore.addExposure(player, sv, intervalSeconds);
        // 生涯剂量恢复必须真的被调用：阶梯症状、致死判定都读这个累积值，只涨不降会让症状变成永久状态。
        Dose dose = RadiationDoseStore.recover(player, intervalSeconds / RadiationUnits.SECONDS_PER_HOUR);
        RadiationSymptoms.apply(player, dose, sv);

        if (RadiationConfig.logDose()) {
            CTNHLib.LOGGER.debug("[radiation] {} @ {} bg={} inv={} field={} cont={} => {} / {}",
                    player.getGameProfile().getName(), pos,
                    Dose.formatRate(background), Dose.formatRate(inventory),
                    Dose.formatRate(field), Dose.formatRate(contamination),
                    dose.formatTotal(), dose.formatRate());
        }
    }
}
