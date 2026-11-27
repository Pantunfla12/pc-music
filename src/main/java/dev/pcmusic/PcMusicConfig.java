package dev.pcmusic;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Client-side settings, editable from the player screen or Mods > PC Music > Config. */
public final class PcMusicConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue SHOW_TOAST = BUILDER
            .comment("Show the now-playing card for a few seconds when the track changes (and on resume when not pinned).")
            .define("showToast", true);

    public static final ModConfigSpec.EnumValue<PinnedMode> PINNED_MODE = BUILDER
            .comment("Keep the now-playing card on screen permanently, and where.")
            .defineEnum("pinnedMode", PinnedMode.OFF);

    public static final ModConfigSpec.BooleanValue PINNED_WHEN_MUSIC_PAUSED = BUILDER
            .comment("While pinned, keep showing the card when your music is paused.")
            .define("pinnedWhenMusicPaused", true);

    public static final ModConfigSpec.EnumValue<Position> POSITION = BUILDER
            .comment("Where the now-playing card is placed. CUSTOM uses customX/customY.")
            .defineEnum("position", Position.TOP_LEFT);

    public static final ModConfigSpec.DoubleValue CUSTOM_X = BUILDER
            .comment("Custom horizontal position: 0 = left edge, 1 = right edge (fraction of the free space).")
            .defineInRange("customX", 0.5, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue CUSTOM_Y = BUILDER
            .comment("Custom vertical position: 0 = top edge, 1 = bottom edge (fraction of the free space).")
            .defineInRange("customY", 0.0, 0.0, 1.0);

    public static final ModConfigSpec.EnumValue<CardSize> SIZE = BUILDER
            .comment("Card size. DEFAULT follows the game's GUI scale; 1-5 force a GUI-scale-like size.")
            .defineEnum("size", CardSize.DEFAULT);

    /** Maximum card widths go from here up to {@link #MAX_CARD_WIDTH}; 0 means automatic. */
    public static final int MIN_CARD_WIDTH = 90;
    public static final int MAX_CARD_WIDTH = 320;

    public static final ModConfigSpec.IntValue CARD_MAX_WIDTH = BUILDER
            .comment("Maximum card width in pixels before scaling. The card always fits the song name, up to this width; "
                    + "longer names scroll. 0 = automatic default limit; " + MIN_CARD_WIDTH + "-" + MAX_CARD_WIDTH + " = custom limit.")
            .defineInRange("cardMaxWidth", 0, 0, MAX_CARD_WIDTH);

    public static final ModConfigSpec.IntValue TOAST_SECONDS = BUILDER
            .comment("How long the track-change card stays on screen, in seconds (scaled by the vanilla notification time option).")
            .defineInRange("toastSeconds", 5, 1, 30);

    public static final ModConfigSpec.IntValue POLL_INTERVAL_MS = BUILDER
            .comment("How often the Windows media session is polled, in milliseconds.")
            .defineInRange("pollIntervalMs", 750, 250, 5000);

    public static final ModConfigSpec SPEC = BUILDER.build();

    private PcMusicConfig() {
    }

    /** When the card stays visible permanently (independent of the track-change toast). Order = cycle order. */
    public enum PinnedMode {
        OFF, IN_GAME, PAUSED_ONLY, IN_GAME_AND_PAUSED
    }

    /**
     * Card placement as fractions of the free screen space (0 = left/top, 1 = right/bottom),
     * so it stays on screen at any resolution or GUI scale.
     */
    public enum Position {
        TOP_LEFT(0, 0), TOP_RIGHT(1, 0), BOTTOM_LEFT(0, 1), BOTTOM_RIGHT(1, 1), CUSTOM(-1, -1);

        private final float x;
        private final float y;

        Position(float x, float y) {
            this.x = x;
            this.y = y;
        }

        public float x() {
            return this == CUSTOM ? CUSTOM_X.get().floatValue() : x;
        }

        public float y() {
            return this == CUSTOM ? CUSTOM_Y.get().floatValue() : y;
        }
    }

    public enum CardSize {
        DEFAULT(0), SIZE_1(1), SIZE_2(2), SIZE_3(3), SIZE_4(4), SIZE_5(5);

        /** Equivalent GUI scale, or 0 to follow the game's. */
        public final int guiScale;

        CardSize(int guiScale) {
            this.guiScale = guiScale;
        }
    }
}
