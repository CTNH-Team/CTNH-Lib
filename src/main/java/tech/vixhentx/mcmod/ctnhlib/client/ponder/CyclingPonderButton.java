package tech.vixhentx.mcmod.ctnhlib.client.ponder;

import net.createmod.ponder.foundation.ui.PonderButton;
import net.minecraft.Util;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public class CyclingPonderButton extends PonderButton {

    private static final long CYCLE_INTERVAL_MS = 1000;
    private static final long CYCLE_START_MS = Util.getMillis();

    private final List<ItemStack> variants;

    public CyclingPonderButton(int x, int y, List<ItemStack> variants) {
        super(x, y);
        this.variants = List.copyOf(variants);
        showing(this.variants.get(0));
    }

    public static long currentCycleStep() {
        return (Util.getMillis() - CYCLE_START_MS) / CYCLE_INTERVAL_MS;
    }

    public void showCycleStep(long step) {
        var variant = variants.get(Math.floorMod(step, variants.size()));
        if (getItem() != variant) {
            showing(variant);
        }
    }
}
