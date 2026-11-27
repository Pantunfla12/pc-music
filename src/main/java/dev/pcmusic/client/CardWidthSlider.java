package dev.pcmusic.client;

import dev.pcmusic.PcMusicConfig;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Maximum card width slider. The far-left stop is "Auto" (default limit); anything to the right of
 * it is a custom limit between {@link PcMusicConfig#MIN_CARD_WIDTH} and {@link PcMusicConfig#MAX_CARD_WIDTH}.
 */
final class CardWidthSlider extends AbstractSliderButton {
    /** Portion of the track reserved for the "Auto" stop. */
    private static final double AUTO_ZONE = 0.04;
    private static final int STEP = 2;

    CardWidthSlider(int x, int y, int width, int height) {
        super(x, y, width, height, Component.empty(), toSlider(PcMusicConfig.CARD_MAX_WIDTH.get()));
        setTooltip(Tooltip.create(Component.translatable("pcmusic.settings.card_width.tooltip")));
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        int cardWidth = toWidth(value);
        setMessage(Component.translatable("pcmusic.settings.card_width",
                cardWidth == 0 ? Component.translatable("pcmusic.settings.card_width.auto")
                        : Component.translatable("pcmusic.settings.card_width.pixels", cardWidth)));
    }

    @Override
    protected void applyValue() {
        PcMusicConfig.CARD_MAX_WIDTH.set(toWidth(value));
    }

    /** Writes the file once the user lets go instead of on every drag step. */
    @Override
    public void onRelease(MouseButtonEvent event) {
        super.onRelease(event);
        PcMusicConfig.SPEC.save();
    }

    private static int toWidth(double slider) {
        if (slider < AUTO_ZONE) {
            return 0;
        }
        double t = (slider - AUTO_ZONE) / (1 - AUTO_ZONE);
        int range = PcMusicConfig.MAX_CARD_WIDTH - PcMusicConfig.MIN_CARD_WIDTH;
        int width = PcMusicConfig.MIN_CARD_WIDTH + (int) Math.round(t * range / STEP) * STEP;
        return Math.min(width, PcMusicConfig.MAX_CARD_WIDTH);
    }

    private static double toSlider(int width) {
        if (width <= 0) {
            return 0;
        }
        int range = PcMusicConfig.MAX_CARD_WIDTH - PcMusicConfig.MIN_CARD_WIDTH;
        double t = Math.clamp((width - PcMusicConfig.MIN_CARD_WIDTH) / (double) range, 0, 1);
        return AUTO_ZONE + t * (1 - AUTO_ZONE);
    }
}
