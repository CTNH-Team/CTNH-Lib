package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * 一个世界辐射源：位置 + 成分 + 过期时刻。
 *
 * <p>
 * 与 {@link RadiationSourceRegistry} 的关系：registry 负责"谁在哪里、什么时候失效"，本类只描述单个源。
 * 源自己持有可变的 {@link RadiationProfile}——衰减会就地削减原子数，因此"源变弱"与"区块污染变弱"用的是
 * 同一套 {@link IsotopeStack#advanceDecay(long)} 数学。
 */
public final class RadiationSource {

    public enum Kind {
        /** 放置的放射性方块。 */
        BLOCK,
        /** 放射性流体（当前扫描未覆盖，留给显式注册）。 */
        FLUID,
        /** 掉落的放射性物品。 */
        ITEM_ENTITY
    }

    private final Kind kind;
    private final BlockPos pos;
    @Nullable
    private final UUID entityId;
    /** 源的稳定身份：物品源用实体 UUID，方块源在注册时生成一次。供场任务快照去重使用。 */
    private final UUID id;
    private final long createdTick;
    private RadiationProfile profile;
    private long expiryTick;

    public RadiationSource(Kind kind, BlockPos pos, RadiationProfile profile, long now, @Nullable UUID entityId) {
        this.kind = kind;
        this.pos = pos.immutable();
        this.profile = profile;
        this.createdTick = now;
        this.entityId = entityId;
        // 只在这里定一次身份。方块源直接用坐标派生（UUID msb = 0，与实体 UUID 天然不冲突），
        // 既避免每 5 tick 一次 SecureRandom，也避免"扫一大片放射性方块"时几千次随机数。
        this.id = entityId != null ? entityId : new UUID(0L, pos.asLong());
        this.expiryTick = profile == null ? Long.MIN_VALUE :
                profile.expiryTick(RadiationConfig.activityFloorBq());
    }

    public Kind kind() {
        return kind;
    }

    /** 稳定身份，供场任务快照对同一源去重。 */
    public UUID id() {
        return id;
    }

    public BlockPos pos() {
        return pos;
    }

    @Nullable
    public UUID entityId() {
        return entityId;
    }

    public long createdTick() {
        return createdTick;
    }

    public RadiationProfile profile() {
        return profile;
    }

    public double activityBq() {
        return profile == null ? 0.0D : profile.totalActivityBq();
    }

    public Vec3 emissionCenter() {
        return Vec3.atCenterOf(pos);
    }

    public boolean isActive(long now) {
        return now < expiryTick && profile != null && !profile.isEmpty();
    }

    /** 推进衰变；源衰到地板以下即失效。 */
    public void advanceDecay(long now) {
        if (profile == null) return;
        profile.advanceDecay(now, RadiationConfig.activityFloorBq());
        expiryTick = profile.expiryTick(RadiationConfig.activityFloorBq());
    }

    /** 用新成分刷新（方块/物品内容变化时），保留原创建时刻。 */
    public void refresh(RadiationProfile newProfile, long now) {
        this.profile = newProfile;
        this.expiryTick = newProfile == null ? Long.MIN_VALUE :
                newProfile.expiryTick(RadiationConfig.activityFloorBq());
    }
}
