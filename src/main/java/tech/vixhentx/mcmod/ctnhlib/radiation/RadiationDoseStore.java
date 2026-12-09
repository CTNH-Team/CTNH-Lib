package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.LivingEntity;

/**
 * 实体辐射剂量的存取。
 *
 * <p>
 * 存放位置是实体自带的 {@code getPersistentData()}（Forge 提供的持久化 CompoundTag）：它随实体存档、
 * 随实体死亡/复制行为走原版语义，不需要额外注册 capability。代价是三个 double 明文键，收益是零注册风险
 * 且立刻可用；等剂量真正需要网络同步与外部模块读写时，再换成 capability（键名已集中在
 * {@link RadiationIds}）。
 *
 * <p>
 * 写入只发生在采样间隔（默认 5 tick），不是每 tick。
 */
public final class RadiationDoseStore {

    /** 剂量率的指数平滑系数：0.2 意味着约 5 个采样周期收敛，避免数字跳变。 */
    private static final double EMA_ALPHA = 0.2D;

    private RadiationDoseStore() {}

    public static Dose get(LivingEntity entity) {
        if (entity == null) return Dose.ZERO;
        CompoundTag data = entity.getPersistentData();
        return new Dose(
                data.getDouble(RadiationIds.NBT_SV_TOTAL),
                data.getDouble(RadiationIds.NBT_SV_PER_HOUR));
    }

    public static void reset(LivingEntity entity) {
        if (entity == null) return;
        CompoundTag data = entity.getPersistentData();
        data.remove(RadiationIds.NBT_SV_TOTAL);
        data.remove(RadiationIds.NBT_SV_PER_HOUR);
        data.remove(RadiationIds.NBT_LAST_TICK);
    }

    /** 忽略实体是否真的在暴露，直接写入一个剂量率（治疗/调试用）。 */
    public static void setSvPerHour(LivingEntity entity, double svPerHour) {
        if (entity == null) return;
        entity.getPersistentData().putDouble(RadiationIds.NBT_SV_PER_HOUR, clampRate(svPerHour));
    }

    /**
     * 记入一个采样区间的吸收剂量，并更新平滑后的剂量率。
     *
     * @param svDelta         本区间累积的剂量（Sv），负数按 0 处理
     * @param intervalSeconds 本区间时长（秒）
     * @return 更新后的剂量
     */
    public static Dose addExposure(LivingEntity entity, double svDelta, double intervalSeconds) {
        if (entity == null) return Dose.ZERO;
        CompoundTag data = entity.getPersistentData();

        double total = clampTotal(data.getDouble(RadiationIds.NBT_SV_TOTAL) + sanitizeDelta(svDelta));
        double instant = RadiationUnits.rateOfInterval(sanitizeDelta(svDelta), intervalSeconds);
        double previous = data.getDouble(RadiationIds.NBT_SV_PER_HOUR);
        double rate = previous + EMA_ALPHA * (instant - previous);

        data.putDouble(RadiationIds.NBT_SV_TOTAL, total);
        data.putDouble(RadiationIds.NBT_SV_PER_HOUR, clampRate(rate));
        return new Dose(total, clampRate(rate));
    }

    /** 生涯剂量的线性恢复（治疗/代谢），按游戏小时计。返回更新后的剂量。 */
    public static Dose recover(LivingEntity entity, double hours) {
        if (entity == null) return Dose.ZERO;
        double loss = RadiationConfig.careerDecayPerHourSv() * Math.max(0.0D, hours);
        if (!(loss > 0.0D)) return get(entity);
        CompoundTag data = entity.getPersistentData();
        double total = clampTotal(data.getDouble(RadiationIds.NBT_SV_TOTAL) - loss);
        data.putDouble(RadiationIds.NBT_SV_TOTAL, total);
        return new Dose(total, clampRate(data.getDouble(RadiationIds.NBT_SV_PER_HOUR)));
    }

    private static double sanitizeDelta(double svDelta) {
        if (!Double.isFinite(svDelta) || svDelta <= 0.0D) return 0.0D;
        return svDelta;
    }

    private static double clampTotal(double svTotal) {
        if (!Double.isFinite(svTotal) || svTotal <= 0.0D) return 0.0D;
        return Math.min(svTotal, RadiationConfig.maxCareerSv());
    }

    private static double clampRate(double svPerHour) {
        if (!Double.isFinite(svPerHour) || svPerHour <= 0.0D) return 0.0D;
        return svPerHour;
    }
}
