package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * 每个维度的区块污染存档。
 *
 * <p>
 * 只存"确实有污染"的区块（{@link RadiationChunkData#isEmpty()} 为真的条目会被丢弃），所以一个干净的世界
 * 里这份存档就是空的。相比"记录污染区内每一个方块坐标"，体积从 O(方块数) 降到 O(被污染区块数)。
 */
public final class RadiationSavedData extends SavedData {

    private static final String DATA_NAME = "ctnhlib_radiation_chunks";
    private static final String KEY_CHUNKS = "chunks";
    private static final String KEY_POS = "pos";
    private static final String KEY_DATA = "data";

    private final Map<Long, RadiationChunkData> chunks = new HashMap<>();

    public static RadiationSavedData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                tag -> load(tag, level.getGameTime()),
                RadiationSavedData::new,
                DATA_NAME);
    }

    @Nullable
    public RadiationChunkData get(ChunkPos pos) {
        return chunks.get(pos.toLong());
    }

    public RadiationChunkData getOrCreate(ChunkPos pos) {
        return chunks.computeIfAbsent(pos.toLong(), ignored -> new RadiationChunkData());
    }

    public Map<Long, RadiationChunkData> all() {
        return chunks;
    }

    public int size() {
        return chunks.size();
    }

    public void put(ChunkPos pos, RadiationChunkData data) {
        chunks.put(pos.toLong(), data);
        setDirty();
    }

    public void remove(ChunkPos pos) {
        if (chunks.remove(pos.toLong()) != null) setDirty();
    }

    /** 丢弃空条目，返回被清理的数量。 */
    public int pruneEmpty() {
        int before = chunks.size();
        chunks.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        int removed = before - chunks.size();
        if (removed > 0) setDirty();
        return removed;
    }

    /**
     * 推进所有被污染区块的衰变，并顺手清掉衰变完的条目。
     *
     * <p>
     * 只遍历"有污染的区块"——正常情况下就是有源的那么几个。每个区块只做几次指数乘加（同位素数 ≤ 3），
     * 所以即使上千个污染区块也只是几十微秒。刻意不设预算：设了预算就得做轮转，否则排在后面的区块会被
     * 饿死、污染永远不衰减。
     */
    public void advanceDecay(long now) {
        if (chunks.isEmpty()) return;
        double floor = RadiationConfig.activityFloorBq();
        boolean changed = false;
        java.util.Iterator<Map.Entry<Long, RadiationChunkData>> iterator = chunks.entrySet().iterator();
        while (iterator.hasNext()) {
            RadiationChunkData data = iterator.next().getValue();
            boolean alive = data.advanceDecay(now, floor);
            changed = true;
            if (!alive) iterator.remove();
        }
        if (changed) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Map.Entry<Long, RadiationChunkData> entry : chunks.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            CompoundTag item = new CompoundTag();
            item.putLong(KEY_POS, entry.getKey());
            CompoundTag data = new CompoundTag();
            entry.getValue().writeTo(data);
            item.put(KEY_DATA, data);
            list.add(item);
        }
        tag.put(KEY_CHUNKS, list);
        return tag;
    }

    private static RadiationSavedData load(CompoundTag tag, long now) {
        RadiationSavedData saved = new RadiationSavedData();
        ListTag list = tag.getList(KEY_CHUNKS, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            saved.chunks.put(item.getLong(KEY_POS),
                    RadiationChunkData.readFrom(item.getCompound(KEY_DATA), now));
        }
        return saved;
    }

    /** 便捷：某个方块位置所在区块的污染数据（可能为 null）。 */
    @Nullable
    public RadiationChunkData getAt(BlockPos pos) {
        return get(new ChunkPos(pos));
    }
}
