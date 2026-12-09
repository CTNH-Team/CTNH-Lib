package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * 一个区块的放射性污染：空气 / 水 / 土壤三份成分表。
 *
 * <p>
 * 这是"方块级辐射区"的替代物：不存任何方块坐标，只存这个区块里悬浮/沉积的同位素原子数。体积因此与
 * 区块内被污染方块数无关——一个 64³ 的沉降区和一个 3³ 的小坑占的存档一样大。
 *
 * <p>
 * 衰减走 {@link RadiationProfile#advanceDecay(long, double)}：每个同位素各自按半衰期衰减，子体自动生成。
 * {@link #expiryTick(double)} 记录"整体衰到地板"的时刻，用于自动清理。
 */
public final class RadiationChunkData {

    private RadiationProfile air = RadiationProfile.empty();
    private RadiationProfile water = RadiationProfile.empty();
    private RadiationProfile soil = RadiationProfile.empty();

    private long lastDecayTick;
    private long expiryTick = Long.MIN_VALUE;
    private boolean expiryDirty = true;

    public RadiationProfile air() {
        return air;
    }

    public RadiationProfile water() {
        return water;
    }

    public RadiationProfile soil() {
        return soil;
    }

    public long lastDecayTick() {
        return lastDecayTick;
    }

    public boolean isEmpty() {
        return air.isEmpty() && water.isEmpty() && soil.isEmpty();
    }

    public double totalActivityBq() {
        return air.totalActivityBq() + water.totalActivityBq() + soil.totalActivityBq();
    }

    /**
     * 把一份源成分按比例沉积到三个介质里。
     *
     * @param profile    源成分
     * @param scale      比例（源活度 → 沉积原子数的系数）
     * @param soilShare  土壤份额
     * @param airShare   空气份额
     * @param waterShare 水份额
     * @param now        当前 tick
     */
    public void deposit(RadiationProfile profile, double scale, double soilShare, double airShare, double waterShare,
                        long now) {
        if (profile == null || profile.isEmpty() || !(scale > 0.0D)) return;
        if (soilShare > 0.0D) soil.mergeAtoms(profile, scale * soilShare, now);
        if (airShare > 0.0D) air.mergeAtoms(profile, scale * airShare, now);
        if (waterShare > 0.0D) water.mergeAtoms(profile, scale * waterShare, now);
        lastDecayTick = now;
        markExpiryDirty();
    }

    /** 推进三个介质的衰变；返回本区块是否仍然存在污染。 */
    public boolean advanceDecay(long now, double floorBq) {
        long delta = now - lastDecayTick;
        if (delta <= 0L) return !isEmpty();
        air.advanceDecay(now, floorBq);
        water.advanceDecay(now, floorBq);
        soil.advanceDecay(now, floorBq);
        lastDecayTick = now;
        markExpiryDirty();
        air = prune(air);
        water = prune(water);
        soil = prune(soil);
        return !isEmpty();
    }

    private static RadiationProfile prune(RadiationProfile profile) {
        return profile.isEmpty() ? RadiationProfile.empty() : profile;
    }

    public void markExpiryDirty() {
        this.expiryDirty = true;
    }

    /** 整体衰到地板活度的时刻；{@link Long#MAX_VALUE} 表示因静态同位素永不消失。 */
    public long expiryTick(double floorBq) {
        if (expiryDirty) {
            long airExpiry = air.isEmpty() ? Long.MIN_VALUE : air.expiryTick(floorBq);
            long waterExpiry = water.isEmpty() ? Long.MIN_VALUE : water.expiryTick(floorBq);
            long soilExpiry = soil.isEmpty() ? Long.MIN_VALUE : soil.expiryTick(floorBq);
            long max = Math.max(airExpiry, Math.max(waterExpiry, soilExpiry));
            expiryTick = max;
            expiryDirty = false;
        }
        return expiryTick;
    }

    public void writeTo(CompoundTag tag) {
        tag.put("air", writeProfile(air));
        tag.put("water", writeProfile(water));
        tag.put("soil", writeProfile(soil));
        tag.putLong("last_decay_tick", lastDecayTick);
    }

    public static RadiationChunkData readFrom(CompoundTag tag, long now) {
        RadiationChunkData data = new RadiationChunkData();
        data.air = readProfile(tag, "air", now);
        data.water = readProfile(tag, "water", now);
        data.soil = readProfile(tag, "soil", now);
        data.lastDecayTick = tag.getLong("last_decay_tick");
        data.markExpiryDirty();
        return data;
    }

    private static CompoundTag writeProfile(RadiationProfile profile) {
        CompoundTag tag = new CompoundTag();
        for (Map.Entry<String, IsotopeStack> entry : profile.isotopes().entrySet()) {
            double atoms = entry.getValue().atoms();
            if (atoms > 0.0D) tag.putDouble(entry.getKey(), atoms);
        }
        return tag;
    }

    private static RadiationProfile readProfile(CompoundTag parent, String key, long now) {
        if (!parent.contains(key, Tag.TAG_COMPOUND)) return RadiationProfile.empty();
        CompoundTag tag = parent.getCompound(key);
        RadiationProfile profile = RadiationProfile.empty();
        for (String id : tag.getAllKeys()) {
            Isotope isotope = isotopeOrNull(id);
            if (isotope == null) continue;              // 数据包删掉同位素后旧存档仍能读
            double atoms = tag.getDouble(id);
            if (atoms > 0.0D) profile.put(new IsotopeStack(isotope, atoms, now));
        }
        return profile;
    }

    @Nullable
    private static Isotope isotopeOrNull(String id) {
        return IsotopeRegistry.get(id);
    }
}
