package tech.vixhentx.mcmod.ctnhlib.radiation;

import com.gregtechceu.gtceu.api.data.chemical.material.Material;

/**
 * 接管判定：GT 自带的"物料危害"什么时候让我们接手。
 *
 * <p>
 * GT 的实现是"背包里每有一个带 {@code HazardProperty} 的材料物品，每 tick 给对应医疗条件加
 * {@code progressionMultiplier} 点进度"，它没有活度、没有剂量、没有距离；{@code radioactiveHazard}
 * 就是走这条路。我们的模型是按 Bq 算 Sv。两者同时生效 = 双份伤害，所以由本类决定是否屏蔽 GT 那一步。
 *
 * <p>
 * 屏蔽粒度刻意选在"单个材料"而不是"整个方法"：GT 的同一个循环还负责 {@code tracker.tick()}（所有医疗
 * 条件的空闲结算与症状刷新）与 PPE 耐久损耗，整段取消会把缺氧/失温一起弄坏。只跳过我们确实接管了
 * （{@link MaterialRadiationBinding#has}）的材料，其余材料维持 GT 原行为——石棉、砷、二氧化硅这些粉尘
 * 危害不受影响。
 */
public final class RadiationTakeover {

    private RadiationTakeover() {}

    /** 该材料的辐射是否由本引擎接管（GT 那一步应跳过）。 */
    public static boolean suppresses(Material material) {
        if (material == null || material.isNull()) return false;
        if (!RadiationConfig.takeoverGtHazards()) return false;
        return MaterialRadiationBinding.has(material);
    }

    public static boolean isActive() {
        return RadiationConfig.takeoverGtHazards();
    }
}
