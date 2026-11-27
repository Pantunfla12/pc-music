package dev.pcmusic.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

/**
 * Draws text that fits in {@code maxWidth}, or slowly scrolls back and forth (marquee) when it is
 * longer, using the same timing as vanilla's scrolling button labels.
 */
final class ScrollingText {
    private ScrollingText() {
    }

    /** Width the text will occupy on screen: its own width, capped at {@code maxWidth}. */
    static int width(Font font, String text, int maxWidth) {
        return Math.min(font.width(text), maxWidth);
    }

    static void draw(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int maxWidth, int color) {
        int textWidth = font.width(text);
        if (textWidth <= maxWidth) {
            graphics.text(font, text, x, y, color);
            return;
        }
        int overflow = textWidth - maxWidth;
        double time = Util.getMillis() / 1000.0;
        double period = Math.max(overflow * 0.5, 3.0);
        double alpha = Math.sin((Math.PI / 2) * Math.cos((Math.PI * 2) * time / period)) / 2.0 + 0.5;
        int offset = (int) Mth.lerp(alpha, 0.0, overflow);

        graphics.enableScissor(x, y - 1, x + maxWidth, y + font.lineHeight + 1);
        graphics.text(font, text, x - offset, y, color);
        graphics.disableScissor();
    }
}
