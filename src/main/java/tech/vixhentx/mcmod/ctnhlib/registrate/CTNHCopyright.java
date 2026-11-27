package tech.vixhentx.mcmod.ctnhlib.registrate;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

public final class CTNHCopyright {

    private static final Style BRAND_STYLE = Style.EMPTY.withColor(0xFFB703);

    private final String suffix;
    private final int[] colors;

    public CTNHCopyright(String suffix, int... colors) {
        if (colors.length != suffix.length()) {
            throw new IllegalArgumentException("Expected one color per suffix character");
        }
        this.suffix = suffix;
        this.colors = colors.clone();
    }

    public Component tooltip() {
        MutableComponent name = Component.literal("CTNH").withStyle(BRAND_STYLE);
        if (!suffix.isEmpty()) {
            name.append(" ");
            for (int i = 0; i < suffix.length(); i++) {
                name.append(Component.literal(suffix.substring(i, i + 1))
                        .withStyle(Style.EMPTY.withColor(colors[i])));
            }
        }
        return Component.translatable("ctnhlib.tooltip.added_by", name).withStyle(ChatFormatting.WHITE);
    }
}
