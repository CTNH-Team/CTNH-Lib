package tech.vixhentx.mcmod.ctnhlib.mixin.ponder;

import net.createmod.catnip.gui.NavigatableSimiScreen;
import net.createmod.catnip.gui.ScreenOpener;
import net.createmod.catnip.gui.widget.AbstractSimiWidget;
import net.createmod.ponder.foundation.PonderTag;
import net.createmod.ponder.foundation.ui.PonderButton;
import net.createmod.ponder.foundation.ui.PonderTagScreen;
import net.createmod.ponder.foundation.ui.PonderUI;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tech.vixhentx.mcmod.ctnhlib.client.ponder.CyclingPonderButton;
import tech.vixhentx.mcmod.ctnhlib.client.ponder.PonderTagItemGroups;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

@Mixin(PonderTagScreen.class)
public abstract class PonderTagScreenMixin {

    @Shadow(remap = false)
    @Final
    private PonderTag tag;

    @Unique
    private final Map<Item, List<ItemStack>> ctnhlib$variants = new HashMap<>();

    @Unique
    private long ctnhlib$lastCycleStep = -1;

    @ModifyExpressionValue(method = "init",
                           at = @At(value = "INVOKE",
                                    target = "Lnet/createmod/ponder/api/registration/TagRegistryAccess;getItems(Lnet/createmod/ponder/foundation/PonderTag;)Ljava/util/Set;",
                                    remap = false))
    private Set<ResourceLocation> ctnhlib$collapseEntries(Set<ResourceLocation> entries) {
        ctnhlib$lastCycleStep = -1;
        return PonderTagItemGroups.collapse(tag, entries, ctnhlib$variants);
    }

    @Inject(method = "renderWindow", at = @At("HEAD"), remap = false)
    private void ctnhlib$updateCyclingItems(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks,
                                            CallbackInfo ci) {
        if (ctnhlib$variants.isEmpty() || NavigatableSimiScreen.isCurrentlyRenderingPreviousScreen()) {
            return;
        }

        var step = CyclingPonderButton.currentCycleStep();
        if (step == ctnhlib$lastCycleStep) {
            return;
        }

        // Latch the phase before any widgets draw. Hovered buttons rejoin at a later shared step.
        var firstFrame = ctnhlib$lastCycleStep < 0;
        var screen = (PonderTagScreen) (Object) this;
        for (var child : screen.children()) {
            if (child instanceof CyclingPonderButton button &&
                    (firstFrame || !button.isMouseOver(mouseX, mouseY))) {
                button.showCycleStep(step);
            }
        }
        ctnhlib$lastCycleStep = step;
    }

    @WrapOperation(method = "init",
                   at = @At(value = "INVOKE",
                            target = "Lnet/createmod/ponder/foundation/ui/PonderButton;showing(Lnet/minecraft/world/item/ItemStack;)Lnet/createmod/ponder/foundation/ui/PonderButton;",
                            ordinal = 0,
                            remap = false))
    private PonderButton ctnhlib$showCyclingItem(PonderButton button, ItemStack item,
                                                 Operation<PonderButton> original) {
        var variants = ctnhlib$variants.get(item.getItem());
        return variants == null ? original.call(button, item) :
                new CyclingPonderButton(button.getX(), button.getY(), variants);
    }

    @WrapOperation(method = "init",
                   at = @At(value = "INVOKE",
                            target = "Lnet/createmod/ponder/foundation/ui/PonderButton;withCallback(Ljava/util/function/BiConsumer;)Lnet/createmod/catnip/gui/widget/AbstractSimiWidget;",
                            ordinal = 0,
                            remap = false))
    private AbstractSimiWidget ctnhlib$openDisplayedItem(PonderButton button, BiConsumer<Integer, Integer> callback,
                                                         Operation<AbstractSimiWidget> original) {
        if (button instanceof CyclingPonderButton) {
            var screen = (PonderTagScreen) (Object) this;
            callback = (x, y) -> {
                screen.centerScalingOn(x, y);
                ScreenOpener.transitionTo(PonderUI.of(button.getItem(), tag));
            };
        }
        return original.call(button, callback);
    }
}
