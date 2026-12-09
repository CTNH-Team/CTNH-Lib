package tech.vixhentx.mcmod.ctnhlib.radiation;

import com.gregtechceu.gtceu.api.capability.GTCapabilityHelper;
import com.gregtechceu.gtceu.api.capability.IMedicalConditionTracker;
import com.gregtechceu.gtceu.common.data.GTMedicalConditions;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import org.jetbrains.annotations.Nullable;

/**
 * 剂量 → 症状阶梯。
 *
 * <p>
 * <b>为什么不用 GT 的 {@code CARCINOGEN}</b>：GT 的 {@code MedicalConditionTracker#calculateStage} 用
 * {@code threshold × maxProgression × stages} 作除数，凡 {@code threshold × stages > 1} 的症状永远到不了第 2
 * 期。CARCINOGEN 的阈值是 0.1、三期，于是表现成"毫无征兆 → 满进度直接 DEATH"。接管辐射之后不能把这套当后果，
 * 所以在这里按现实急性放射病的刻度自己分五档。
 *
 * <p>
 * 两个阶段来源取较大值：
 *
 * <ul>
 * <li><b>慢性</b>：累积剂量（Sv）跨过 {@link RadiationConfig#symptomThresholds()} 的哪一档。</li>
 * <li><b>急性</b>：按当前剂量率<b>多久攒满致死量</b>。这比直接卡 Sv/h 更贴近直觉——1 Sv/h 意味着 8 小时后
 * 必死，而 50 Sv/h 是 10 分钟，两者的症状严重程度本来就不一样。</li>
 * </ul>
 *
 * <p>
 * 阶段效果每 {@code effectRefreshTicks} 刷新、持续 {@code effectDurationTicks}，离开阶段后自然消退；
 * 死亡只在累积剂量达到 {@link RadiationConfig#svPerFullProgression()}（默认 8 Sv，LD100 量级）时发生，
 * 且必须先经过 1~5 档。
 */
public final class RadiationSymptoms {

    /** 阶段 0（无症状）到 5（临终）。 */
    public static final int MAX_STAGE = 5;

    /** 急性档位：照当前速率还要多少小时攒满致死量。 */
    private static final double[] ACUTE_HOURS = { 48.0D, 8.0D, 1.0D, 0.25D, 0.05D };

    private RadiationSymptoms() {}

    /** 由累积剂量与当前剂量率算出阶段（0~5）。 */
    public static int stageOf(double careerSv, double svPerHour) {
        return Math.max(chronicStage(careerSv), acuteStage(careerSv, svPerHour));
    }

    /** 累积剂量对应的档位。 */
    public static int chronicStage(double careerSv) {
        double[] thresholds = RadiationConfig.symptomThresholds();
        int stage = 0;
        for (int index = 0; index < thresholds.length; index++) {
            if (careerSv >= thresholds[index]) stage = index + 1;
        }
        return Math.min(stage, MAX_STAGE);
    }

    /** 剂量率对应的档位：剩余致死量 ÷ 当前速率 = 还有多少小时。 */
    public static int acuteStage(double careerSv, double svPerHour) {
        if (!(svPerHour > 0.0D)) return 0;
        double remaining = RadiationConfig.svPerFullProgression() - careerSv;
        if (!(remaining > 0.0D)) return MAX_STAGE;
        double hours = remaining / svPerHour;
        for (int index = 0; index < ACUTE_HOURS.length; index++) {
            if (hours > ACUTE_HOURS[index]) return index;
        }
        return MAX_STAGE;
    }

    /**
     * 每个采样区间调用：施加阶段效果、播报档位变化、以及唯一的致死判定。
     *
     * @param player  受照玩家（创造/旁观已在调用方排除）
     * @param dose    本次采样后的累积剂量与平滑速率
     * @param svDelta 本区间新吸收的剂量，用于折算 GT 医疗条件进度
     */
    public static void apply(ServerPlayer player, Dose dose, double svDelta) {
        double careerSv = dose.svTotal();
        int stage = stageOf(careerSv, dose.svPerHour());

        if (RadiationConfig.symptomStageEffects() && stage > 0) {
            punish(player, stage);
        }
        announce(player, stage, dose);
        applyToGtCondition(player, svDelta);

        if (RadiationConfig.symptomLethal() && careerSv >= RadiationConfig.svPerFullProgression()) {
            kill(player);
        }
    }

    /** 阶段效果。持续时间短于刷新周期时症状会闪烁，所以刷新时必须检查剩余时长。 */
    private static void punish(Player player, int stage) {
        int duration = RadiationConfig.symptomDurationTicks();
        int refresh = RadiationConfig.symptomRefreshTicks();

        // 常驻类：恶心（视觉）、虚弱、饥饿、挖掘疲劳、缓慢
        apply(player, MobEffects.CONFUSION, duration, stage >= 3 ? 1 : 0, refresh);
        apply(player, MobEffects.WEAKNESS, duration, Math.min(stage - 1, 3), refresh);
        if (stage >= 2) {
            apply(player, MobEffects.HUNGER, duration, Math.min(stage - 2, 2), refresh);
            apply(player, MobEffects.DIG_SLOWDOWN, duration, Math.min(stage - 2, 1), refresh);
        }
        if (stage >= 3) {
            apply(player, MobEffects.MOVEMENT_SLOWDOWN, duration, Math.min(stage - 3, 2), refresh);
        }
        if (stage >= 5) {
            apply(player, MobEffects.BLINDNESS, Math.min(duration, 60), 0, refresh);
        }

        // 伤害类：故意用短时长，让它"一波一波"而不是持续掉血
        if (stage >= 3) {
            apply(player, MobEffects.POISON, Math.min(duration, 100), Math.min(stage - 3, 1), refresh);
        }
        if (stage >= 4) {
            apply(player, MobEffects.WITHER, Math.min(duration, 100), Math.min(stage - 4, 2), refresh);
        }
    }

    /** 只在剩余时间不足一个刷新周期时续杯，避免每 5 tick 重置效果时长。 */
    private static void apply(Player player, MobEffect effect, int duration, int amplifier, int refresh) {
        MobEffectInstance active = player.getEffect(effect);
        if (active != null && active.getDuration() > refresh && active.getAmplifier() >= amplifier) return;
        player.addEffect(new MobEffectInstance(effect, duration, amplifier, false, false, true));
    }

    /** 档位变化时播报一次（阶段名走 lang，避免服务端语言污染客户端）。 */
    private static void announce(ServerPlayer player, int stage, Dose dose) {
        int previous = player.getPersistentData().getInt(RadiationIds.NBT_STAGE);
        if (previous == stage) return;
        player.getPersistentData().putInt(RadiationIds.NBT_STAGE, stage);
        if (!RadiationConfig.symptomWarnings()) return;

        String key = stage <= 0 ? "message.ctnhlib.radiation.recovered" : "message.ctnhlib.radiation.stage";
        Component message = stage <= 0 ?
                Component.translatable(key) :
                Component.translatable(key, stageComponent(stage), dose.formatTotal());
        player.displayClientMessage(message, false);
    }

    /** 阶段名（0~5）的本地化组件。 */
    public static Component stageComponent(int stage) {
        int clamped = Math.max(0, Math.min(MAX_STAGE, stage));
        return Component.translatable("command.ctnhlib.radiation.stage." + clamped);
    }

    private static void kill(ServerPlayer player) {
        if (!player.isAlive()) return;
        player.hurt(player.damageSources().generic(), Float.MAX_VALUE);
    }

    /**
     * 可选的 GT 医疗条件桥：仍然把累积剂量折算成 CARCINOGEN 进度，让 GT 的医疗界面能看到"辐射"这一项。
     *
     * <p>
     * 它不再是唯一后果——可见症状由 {@link #punish} 负责。GT 那边满进度也会 DEATH，和我们自己的致死判定撞在
     * 同一个剂量点上（8 Sv），没有副作用。
     */
    public static void applyToGtCondition(LivingEntity entity, double svDelta) {
        if (!(svDelta > 0.0D)) return;
        if (!RadiationConfig.medicalBridgeEnabled()) return;
        if (!(entity instanceof Player player)) return;
        if (player.isCreative() || player.isSpectator()) return;

        double svPerFull = RadiationConfig.svPerFullProgression();
        if (!(svPerFull > 0.0D)) return;

        IMedicalConditionTracker tracker = GTCapabilityHelper.getMedicalConditionTracker(player);
        if (tracker == null) return;

        double fullProgression = GTMedicalConditions.CARCINOGEN.maxProgression;
        double amount = svDelta * fullProgression / svPerFull;
        if (!(amount > 0.0D)) return;
        tracker.progressCondition(GTMedicalConditions.CARCINOGEN, (float) Math.min(amount, Float.MAX_VALUE));
    }

    /** 调试用：当前玩家的阶段（无会话数据时返回 0）。 */
    public static int stageOf(@Nullable Player player) {
        if (player == null) return 0;
        Dose dose = RadiationDoseStore.get(player);
        return stageOf(dose.svTotal(), dose.svPerHour());
    }
}
