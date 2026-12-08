package tech.vixhentx.mcmod.ctnhlib.mixin;

import com.gregtechceu.gtceu.api.capability.IMedicalConditionTracker;
import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.forge.ForgeCommonEventListener;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import tech.vixhentx.mcmod.ctnhlib.radiation.RadiationTakeover;

/**
 * 接管 GT 的"背包物料辐射"。
 *
 * <p>
 * 只重定向 {@code tickPlayerInventoryHazards} 里的单次
 * {@code tracker.progressRelatedCondition(material)} 调用：被本引擎接管的材料跳过，其余（石棉、砷、
 * 二氧化硅、一氧化碳……）原样继续。{@code tracker.tick()}、PPE 耐久损耗、{@code hazardsEnabled} 的清理
 * 分支都不受影响。
 *
 * <p>
 * 开关在 {@code ctnhlib_radiation.yaml} 的 {@code radiation.features.takeoverGtHazards}；关闭后本 mixin
 * 等价于空操作（GT 原行为完全保留）。
 */
@Mixin(value = ForgeCommonEventListener.class, remap = false)
public class GTInventoryHazardMixin {

    @Redirect(method = "tickPlayerInventoryHazards",
              at = @At(
                       value = "INVOKE",
                       target = "Lcom/gregtechceu/gtceu/api/capability/IMedicalConditionTracker;progressRelatedCondition(Lcom/gregtechceu/gtceu/api/data/chemical/material/Material;)V"),
              remap = false)
    private static void ctnhlib$takeOverRadiation(IMedicalConditionTracker tracker, Material material) {
        if (RadiationTakeover.suppresses(material)) return;
        tracker.progressRelatedCondition(material);
    }
}
