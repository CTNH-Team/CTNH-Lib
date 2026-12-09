package tech.vixhentx.mcmod.ctnhlib.radiation;

import net.minecraft.world.phys.Vec3;

/**
 * 一个 16³ 子区块的辐射向量：六个方向各自的活度与该方向源的加权中心（"{@link #tip}"）。
 *
 * <p>
 * 这是"把连续场离散化"的载体。为什么是六个方向而不是一个标量：
 *
 * <ul>
 * <li>玩家能感知"反应堆在右边"——单标量做不到；</li>
 * <li>后续的射线屏蔽需要方向：知道源在哪个象限，才谈得上"中间隔了什么"；</li>
 * <li>每格只需 6 次点积/距离计算，比"对每个源做一次射线"便宜一个数量级。</li>
 * </ul>
 *
 * <p>
 * 只保留 γ 与中子两个通道：α/β 在空气里几厘米就没了，属于"贴身剂量"而不是"场"，由背包与污染两条路径
 * 单独计算。
 *
 * <p>
 * 缓存在 {@link RadiationField} 里，带 TTL；源变少或区块远离玩家时自动过期，不需要显式失效。
 */
public final class SubChunkRadVector {

    public static final int DIR_COUNT = 6;

    /** 六方向法线，索引与 {@code xRayBq}/{@code neutronBq}/{@code tip} 一一对应。 */
    public static final double[][] DIR_NORMALS = {
            { 1, 0, 0 },
            { -1, 0, 0 },
            { 0, 1, 0 },
            { 0, -1, 0 },
            { 0, 0, 1 },
            { 0, 0, -1 },
    };

    public double apexX;
    public double apexY;
    public double apexZ;

    public final double[] xRayBq = new double[DIR_COUNT];
    public final double[] neutronBq = new double[DIR_COUNT];

    /** 该方向所有源的活度加权中心。 */
    public final Vec3[] tip = new Vec3[DIR_COUNT];

    /** apex 到 tip 的距离平方（采样时用它对活度做距离重标定）。 */
    public final double[] tipApexDist2 = new double[DIR_COUNT];

    public double maxBq;
    public long computedTick;
    public long ttlTicks;

    public SubChunkRadVector() {
        for (int i = 0; i < DIR_COUNT; i++) {
            tip[i] = Vec3.ZERO;
        }
    }

    public boolean isEmpty() {
        for (int i = 0; i < DIR_COUNT; i++) {
            if (xRayBq[i] > 0.0D || neutronBq[i] > 0.0D) return false;
        }
        return true;
    }

    public boolean isExpired(long now) {
        return now - computedTick > ttlTicks;
    }

    public double totalXRay() {
        double sum = 0.0D;
        for (double value : xRayBq) sum += value;
        return sum;
    }

    public double totalNeutron() {
        double sum = 0.0D;
        for (double value : neutronBq) sum += value;
        return sum;
    }

    /** 按主轴把偏移分到六个方向桶之一。 */
    public static int classify(double dx, double dy, double dz) {
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ax == 0.0D && ay == 0.0D && az == 0.0D) return 0;
        if (ax >= ay && ax >= az) return dx >= 0.0D ? 0 : 1;
        if (ay >= az) return dy >= 0.0D ? 2 : 3;
        return dz >= 0.0D ? 4 : 5;
    }

    // ---- 子区块键 ----------------------------------------------------------------

    /**
     * 打包子区块坐标：{@code cx(22bit) | cz(22bit) | cy(20bit)}。
     *
     * <p>
     * cy 用 20 位有符号区间（±524288 个 section），远超 Minecraft 世界高度，不会因为高空/深地溢出。
     */
    public static long key(int cx, int cy, int cz) {
        return ((long) (cx & 0x3FFFFF)) | (((long) (cz & 0x3FFFFF)) << 22) | (((long) (cy & 0xFFFFF)) << 44);
    }

    public static long keyOf(int blockX, int blockY, int blockZ) {
        return key(blockX >> 4, blockY >> 4, blockZ >> 4);
    }

    public static int unpackCx(long key) {
        int value = (int) (key & 0x3FFFFF);
        return (value << 10) >> 10;
    }

    public static int unpackCz(long key) {
        int value = (int) ((key >>> 22) & 0x3FFFFF);
        return (value << 10) >> 10;
    }

    public static int unpackCy(long key) {
        int value = (int) ((key >>> 44) & 0xFFFFF);
        return (value << 12) >> 12;
    }
}
