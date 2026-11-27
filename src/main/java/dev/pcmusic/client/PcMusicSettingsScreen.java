package dev.pcmusic.client;

import dev.pcmusic.PcMusicConfig;
import dev.pcmusic.PcMusicConfig.CardSize;
import dev.pcmusic.PcMusicConfig.Position;
import dev.pcmusic.PcMusicConfig.PinnedMode;
import dev.pcmusic.media.MediaSnapshot;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** Vanilla-style options screen with cycle buttons, explanatory tooltips and a live card preview. */
public final class PcMusicSettingsScreen extends Screen {
    private static final List<Integer> TOAST_SECONDS = List.of(3, 5, 8, 10, 15, 20, 30);
    private static final List<Boolean> ON_OFF = List.of(true, false);
    private static final int BUTTON_WIDTH = 150;
    private static final int ROW_HEIGHT = 24;

    private final @Nullable Screen parent;

    public PcMusicSettingsScreen(@Nullable Screen parent) {
        super(Component.translatable("pcmusic.settings.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int leftX = width / 2 - BUTTON_WIDTH - 5;
        int rightX = width / 2 + 5;
        int y = height / 4;

        CycleButton<Boolean> whenPaused = CycleButton.onOffBuilder(PcMusicConfig.PINNED_WHEN_MUSIC_PAUSED.get())
                .withTooltip(value -> onOffTooltip("pinned_when_paused", value))
                .create(rightX, y, BUTTON_WIDTH, 20, Component.translatable("pcmusic.settings.pinned_when_paused"),
                        (button, value) -> set(PcMusicConfig.PINNED_WHEN_MUSIC_PAUSED, value));
        whenPaused.active = PcMusicConfig.PINNED_MODE.get() != PinnedMode.OFF;
        addRenderableWidget(CycleButton.builder(PcMusicSettingsScreen::pinnedLabel, PcMusicConfig.PINNED_MODE.get())
                .withValues(List.of(PinnedMode.values()))
                .withTooltip(value -> optionsTooltip("pinned", List.of(PinnedMode.values()), value,
                        PcMusicSettingsScreen::pinnedLabel, mode -> "pinned." + key(mode)))
                .create(leftX, y, BUTTON_WIDTH, 20, Component.translatable("pcmusic.settings.pinned"),
                        (button, value) -> {
                            set(PcMusicConfig.PINNED_MODE, value);
                            whenPaused.active = value != PinnedMode.OFF;
                        }));
        addRenderableWidget(whenPaused);

        y += ROW_HEIGHT;
        addRenderableWidget(CycleButton.onOffBuilder(PcMusicConfig.SHOW_TOAST.get())
                .withTooltip(value -> onOffTooltip("show_toast", value))
                .create(leftX, y, BUTTON_WIDTH, 20, Component.translatable("pcmusic.settings.show_toast"),
                        (button, value) -> set(PcMusicConfig.SHOW_TOAST, value)));
        addRenderableWidget(CycleButton.builder(PcMusicSettingsScreen::secondsLabel, closestSeconds(PcMusicConfig.TOAST_SECONDS.get()))
                .withValues(TOAST_SECONDS)
                .withTooltip(value -> Tooltip.create(Component.translatable("pcmusic.settings.toast_seconds.tooltip")))
                .create(rightX, y, BUTTON_WIDTH, 20, Component.translatable("pcmusic.settings.toast_seconds"),
                        (button, value) -> set(PcMusicConfig.TOAST_SECONDS, value)));

        y += ROW_HEIGHT;
        addRenderableWidget(CycleButton.builder(PcMusicSettingsScreen::positionLabel, PcMusicConfig.POSITION.get())
                .withValues(List.of(Position.values()))
                .withTooltip(value -> optionsTooltip("position", List.of(Position.values()), value,
                        PcMusicSettingsScreen::positionLabel, position -> "position." + key(position)))
                .create(leftX, y, BUTTON_WIDTH, 20, Component.translatable("pcmusic.settings.position"),
                        (button, value) -> set(PcMusicConfig.POSITION, value)));
        addRenderableWidget(CycleButton.builder(PcMusicSettingsScreen::sizeLabel, PcMusicConfig.SIZE.get())
                .withValues(List.of(CardSize.values()))
                .withTooltip(PcMusicSettingsScreen::sizeTooltip)
                .create(rightX, y, BUTTON_WIDTH, 20, Component.translatable("pcmusic.settings.size"),
                        (button, value) -> set(PcMusicConfig.SIZE, value)));

        y += ROW_HEIGHT;
        addRenderableWidget(new CardWidthSlider(leftX, y, BUTTON_WIDTH, 20));
        addRenderableWidget(Button.builder(Component.translatable("pcmusic.settings.drag_position"),
                        button -> minecraft.gui.setScreen(new CardPositionScreen(this, previewOrCurrent())))
                .bounds(rightX, y, BUTTON_WIDTH, 20)
                .tooltip(Tooltip.create(Component.translatable("pcmusic.settings.drag_position.tooltip")))
                .build());

        addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
                .bounds(width / 2 - 100, height - 28, 200, 20).build());
    }

    private static <T> void set(ModConfigSpec.ConfigValue<T> option, T value) {
        option.set(value);
        PcMusicConfig.SPEC.save();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        super.extractRenderState(graphics, mouseX, mouseY, a);
        graphics.centeredText(font, title, width / 2, 15, 0xFFFFFFFF);
        graphics.centeredText(font, Component.translatable("pcmusic.settings.preview_hint"), width / 2, height / 4 - 16, 0xFFA0A0A0);

        PcMusicConfig.Position position = PcMusicConfig.POSITION.get();
        graphics.nextStratum();
        NowPlayingCard.draw(graphics, minecraft, previewOrCurrent(), position.x(), position.y(), 1f, false);
    }

    /** The current track, or a placeholder when nothing is playing. */
    private static MediaSnapshot previewOrCurrent() {
        MediaSnapshot snapshot = PcMusicClient.monitor().snapshot();
        return snapshot.hasTrack() ? snapshot : previewSnapshot();
    }

    private static MediaSnapshot previewSnapshot() {
        return new MediaSnapshot("PC Music", I18n.get("pcmusic.settings.preview_title"), I18n.get("pcmusic.settings.preview_artist"),
                "", MediaSnapshot.PlaybackStatus.PLAYING, 42_000, 180_000, System.nanoTime(), null,
                false, false, false, -1f, false);
    }

    @Override
    public void onClose() {
        PcMusicConfig.SPEC.save();
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------ tooltips

    /**
     * "What this option does", followed by every possible value with its explanation;
     * the currently selected value is highlighted.
     */
    private static <T> Tooltip optionsTooltip(String option, List<T> values, T selected,
                                              Function<T, Component> label, Function<T, String> valueKey) {
        MutableComponent text = Component.translatable("pcmusic.settings." + option + ".tooltip").copy();
        text.append("\n");
        for (T value : values) {
            text.append("\n").append(optionLine(label.apply(value),
                    Component.translatable("pcmusic.settings." + valueKey.apply(value) + ".tooltip"), value.equals(selected)));
        }
        return Tooltip.create(text);
    }

    private static Tooltip onOffTooltip(String option, boolean selected) {
        MutableComponent text = Component.translatable("pcmusic.settings." + option + ".tooltip").copy();
        text.append("\n");
        for (boolean value : ON_OFF) {
            String state = value ? "on" : "off";
            text.append("\n").append(optionLine(Component.translatable("options." + state),
                    Component.translatable("pcmusic.settings." + option + "." + state + ".tooltip"), value == selected));
        }
        return Tooltip.create(text);
    }

    private static Tooltip sizeTooltip(CardSize selected) {
        MutableComponent text = Component.translatable("pcmusic.settings.size.tooltip").copy();
        text.append("\n");
        text.append("\n").append(optionLine(sizeLabel(CardSize.DEFAULT),
                Component.translatable("pcmusic.settings.size.default.tooltip"), selected == CardSize.DEFAULT));
        text.append("\n").append(optionLine(Component.literal("1 - 5"),
                Component.translatable("pcmusic.settings.size.fixed.tooltip", selected == CardSize.DEFAULT ? "-" : selected.guiScale),
                selected != CardSize.DEFAULT));
        return Tooltip.create(text);
    }

    private static Component optionLine(Component label, Component explanation, boolean selected) {
        MutableComponent line = Component.literal(selected ? "» " : "  ")
                .append(label.copy().withStyle(ChatFormatting.BOLD))
                .append(": ")
                .append(explanation);
        return line.withStyle(selected ? ChatFormatting.YELLOW : ChatFormatting.GRAY);
    }

    // ------------------------------------------------------------------ labels

    private static String key(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static int closestSeconds(int seconds) {
        int best = TOAST_SECONDS.getFirst();
        for (int option : TOAST_SECONDS) {
            if (Math.abs(option - seconds) < Math.abs(best - seconds)) {
                best = option;
            }
        }
        return best;
    }

    private static Component pinnedLabel(PinnedMode mode) {
        return Component.translatable("pcmusic.settings.pinned." + key(mode));
    }

    private static Component positionLabel(Position position) {
        return Component.translatable("pcmusic.settings.position." + key(position));
    }

    private static Component sizeLabel(CardSize size) {
        return size == CardSize.DEFAULT
                ? Component.translatable("pcmusic.settings.size.default")
                : Component.literal(Integer.toString(size.guiScale));
    }

    private static Component secondsLabel(int seconds) {
        return Component.translatable("pcmusic.settings.seconds", seconds);
    }
}
