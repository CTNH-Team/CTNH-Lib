package tech.vixhentx.mcmod.ctnhlib.radiation;

import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 同位素全局注册表：{@code id → Isotope}。
 *
 * <p>
 * 注册只在启动期（或数据包重载窗口）进行，{@link #freeze()} 之后拒绝新增；查询完全无锁。未注册的 id
 * 由调用方按"未知同位素"处理，不抛异常——数据包删掉一个同位素不应该让整份存档炸掉。
 */
public final class IsotopeRegistry {

    private static final Map<String, Isotope> BY_ID = new ConcurrentHashMap<>();
    private static volatile boolean frozen;

    private IsotopeRegistry() {}

    public static void register(Isotope isotope) {
        if (isotope == null) {
            throw new IllegalArgumentException("Isotope must not be null");
        }
        if (frozen) {
            throw new IllegalStateException("Isotope registry is frozen, cannot register " + isotope.id());
        }
        Isotope previous = BY_ID.putIfAbsent(isotope.id(), isotope);
        if (previous != null) {
            throw new IllegalArgumentException("Duplicate isotope id: " + isotope.id());
        }
    }

    public static void registerAll(Collection<Isotope> isotopes) {
        for (Isotope isotope : isotopes) register(isotope);
    }

    @Nullable
    public static Isotope get(@Nullable String id) {
        return id == null ? null : BY_ID.get(id);
    }

    public static Isotope require(String id) {
        Isotope isotope = get(id);
        if (isotope == null) {
            throw new IllegalArgumentException("Unknown isotope id: " + id);
        }
        return isotope;
    }

    public static boolean contains(String id) {
        return id != null && BY_ID.containsKey(id);
    }

    public static Collection<Isotope> all() {
        return BY_ID.values();
    }

    public static int size() {
        return BY_ID.size();
    }

    public static boolean isFrozen() {
        return frozen;
    }

    public static void freeze() {
        frozen = true;
    }

    /** 仅供数据包重载与测试使用；冻结后调用会抛异常，避免运行时把已发出的引用变成孤儿。 */
    public static void clear() {
        if (frozen) {
            throw new IllegalStateException("Isotope registry is frozen, cannot clear");
        }
        BY_ID.clear();
    }
}
