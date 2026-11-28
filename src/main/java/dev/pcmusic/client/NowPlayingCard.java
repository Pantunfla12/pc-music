package dev.pcmusic.client;

import dev.pcmusic.PcMusicConfig;
import dev.pcmusic.PcMusicConfig.PinnedMode;
import dev.pcmusic.media.MediaMonitor;
import dev.pcmusic.media.MediaSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.item.DyeColor;

/**
 * The "now playing" card. Styled after vanilla's music toast, but drawn by the mod itself so it can
 * be placed anywhere, scaled, and stay on screen permanently depending on {@link PinnedMode}.
 * <p>
 * It is drawn from the HUD layer while no screen is open, and on top of screens otherwise.
 */
public final class NowPlayingCard {
    private static final Identifier BACKGROUND_SPRITE = Identifier.withDefaultNamespace("toast/now_playing");
    private static final Identifier MUSIC_NOTES_SPRITE = Identifier.parse("icon/music_notes");

    static final int HEIGHT = 32;
    private static final int PADDING = 4;
    private static final int ART_SIZE = 24;
    private static final int TEXT_X = PADDING + ART_SIZE + 6;
    /** Default longest text before scrolling, when no custom maximum width is set. */
    private static final int MAX_TEXT_WIDTH = 170;
    private static final int TEXT_RIGHT_PADDING = 8;
    private static final int TITLE_COLOR = 0xFFFFFFFF;
    private static final int PAUSED_TITLE_COLOR = 0xFFB0B0B0;
    private static final int ARTIST_COLOR = DyeColor.LIGHT_GRAY.getTextColor();
    private static final int PROGRESS_BACKGROUND = 0x40FFFFFF;
    private static final int PROGRESS_FILL = 0xFFE0E0E0;

    /** Vanilla's music indicator: 30px tall, 30px icon area + text + 7px padding. */
    private static final int VANILLA_INDICATOR_HEIGHT = 30;
    private static final long SLIDE_MS = 600;
    private static final float OFFSET_SPEED_PER_MS = VANILLA_INDICATOR_HEIGHT / 200f;

    private static long transientUntil;
    private static float slide;
    private static long lastFrame;
    private static float vanillaOffset;
    private static long lastOffsetFrame;

    /** On-screen rectangle of the card in GUI coordinates, plus its scale. */
    record Bounds(float left, float top, float width, float height, float scale) {
        boolean contains(double x, double y) {
            return x >= left && x < left + width && y >= top && y < top + height;
        }
    }

    private NowPlayingCard() {
    }

    /** Shows the card for the configured toast duration (track change / resume). */
    public static void announce() {
        double multiplier = Minecraft.getInstance().options.notificationDisplayTime().get();
        transientUntil = Util.getMillis() + (long) (PcMusicConfig.TOAST_SECONDS.get() * 1000.0 * multiplier);
    }

    /** Renders from the HUD layer; only while no screen is open (screens draw it themselves). */
    public static void renderHud(GuiGraphicsExtractor graphics, MediaMonitor monitor) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.screen() == null) {
            render(graphics, monitor, minecraft, minecraft.gui.hud.isHidden());
        }
    }

    /** Renders on top of the currently open screen. */
    public static void renderOverScreen(GuiGraphicsExtractor graphics, MediaMonitor monitor) {
        graphics.nextStratum();
        render(graphics, monitor, Minecraft.getInstance(), false);
    }

    private static void render(GuiGraphicsExtractor graphics, MediaMonitor monitor, Minecraft minecraft, boolean hudHidden) {
        MediaSnapshot snapshot = monitor.snapshot();
        Screen screen = minecraft.gui.screen();
        boolean wanted = snapshot.hasTrack()
                && !hudHidden
                && !(screen instanceof MediaPlayerScreen)
                && (Util.getMillis() < transientUntil || pinnedAllows(minecraft, screen, snapshot));

        float eased = animate(wanted);
        if (eased <= 0f) {
            PcMusicHud.clear();
            return;
        }
        PcMusicConfig.Position position = PcMusicConfig.POSITION.get();
        Bounds drawn = draw(graphics, minecraft, snapshot, position.x(), position.y(), eased, true);
        // Publish where the card ends up (not the sliding position) so other HUDs can make room.
        Bounds settled = bounds(graphics, minecraft, snapshot, position.x(), position.y());
        PcMusicHud.publish(settled.left(), drawn.top(), settled.width(), settled.height());
    }

    private static boolean pinnedAllows(Minecraft minecraft, Screen screen, MediaSnapshot snapshot) {
        PinnedMode mode = PcMusicConfig.PINNED_MODE.get();
        if (mode == PinnedMode.OFF || (!snapshot.isPlaying() && !PcMusicConfig.PINNED_WHEN_MUSIC_PAUSED.get())) {
            return false;
        }
        boolean inWorld = minecraft.level != null;
        boolean paused = screen instanceof PauseScreen;
        return switch (mode) {
            case OFF -> false;
            case IN_GAME -> inWorld && !paused;
            case PAUSED_ONLY -> paused;
            case IN_GAME_AND_PAUSED -> inWorld;
        };
    }

    // ------------------------------------------------------------------ layout & drawing

    /** Where the fully visible card sits for the given placement fractions. */
    static Bounds bounds(GuiGraphicsExtractor graphics, Minecraft minecraft, MediaSnapshot snapshot, float fx, float fy) {
        return bounds(graphics.guiWidth(), graphics.guiHeight(), minecraft, snapshot, fx, fy);
    }

    static Bounds bounds(int guiWidth, int guiHeight, Minecraft minecraft, MediaSnapshot snapshot, float fx, float fy) {
        float scale = scale(minecraft);
        float width = width(minecraft.font, snapshot) * scale;
        float height = HEIGHT * scale;
        float left = Math.max(0, guiWidth - width) * Math.clamp(fx, 0f, 1f);
        float top = Math.max(0, guiHeight - height) * Math.clamp(fy, 0f, 1f);
        return new Bounds(left, top, width, height, scale);
    }

    /**
     * Draws the card at placement ({@code fx}, {@code fy}). {@code visiblePortion} slides it in from
     * the nearest side edge like vanilla toasts.
     */
    static Bounds draw(GuiGraphicsExtractor graphics, Minecraft minecraft, MediaSnapshot snapshot,
                       float fx, float fy, float visiblePortion, boolean avoidVanillaIndicator) {
        Bounds bounds = bounds(graphics, minecraft, snapshot, fx, fy);
        float x = bounds.left();
        float y = bounds.top();

        float hidden = 1f - visiblePortion;
        if (hidden > 0f) {
            boolean fromLeft = bounds.left() + bounds.width() / 2 <= graphics.guiWidth() / 2f;
            x = fromLeft ? x - (bounds.left() + bounds.width()) * hidden : x + (graphics.guiWidth() - bounds.left()) * hidden;
        }
        if (avoidVanillaIndicator) {
            y += animateVanillaOffset(vanillaOverlapPush(minecraft, bounds));
        }

        graphics.pose().pushMatrix();
        graphics.pose().translate(x, y);
        graphics.pose().scale(bounds.scale(), bounds.scale());
        drawCard(graphics, minecraft.font, snapshot, width(minecraft.font, snapshot));
        graphics.pose().popMatrix();
        return new Bounds(x, y, bounds.width(), bounds.height(), bounds.scale());
    }

    /** Vanilla-like slide: linear progress, squared for easing, 600ms each way. */
    private static float animate(boolean wanted) {
        long now = Util.getMillis();
        float delta = lastFrame == 0 ? 0 : Math.min(now - lastFrame, 100) / (float) SLIDE_MS;
        lastFrame = now;
        slide = Math.clamp(slide + (wanted ? delta : -delta), 0f, 1f);
        return slide * slide;
    }

    private static float scale(Minecraft minecraft) {
        int forced = PcMusicConfig.SIZE.get().guiScale;
        int current = minecraft.getWindow().getGuiScale();
        return forced == 0 || current <= 0 ? 1f : forced / (float) current;
    }

    // ------------------------------------------------------------------ vanilla music indicator

    /**
     * How far the card must move down to clear vanilla's music indicator (top-left corner), or 0
     * when the indicator is hidden or does not overlap.
     */
    private static float vanillaOverlapPush(Minecraft minecraft, Bounds card) {
        String song = minecraft.getMusicManager().getCurrentMusicTranslationKey();
        if (song == null || !vanillaIndicatorVisible(minecraft)) {
            return 0;
        }
        int indicatorWidth = 30 + minecraft.font.width(Component.translatable(song.replace("/", "."))) + 7;
        boolean overlaps = card.left() < indicatorWidth && card.top() < VANILLA_INDICATOR_HEIGHT;
        return overlaps ? VANILLA_INDICATOR_HEIGHT - card.top() : 0;
    }

    /**
     * Vanilla draws its indicator on the pause menu, or as a short-lived toast while playing. The
     * toast state is read directly (access transformer) because a song can start silently, e.g. with
     * the Music volume at 0, in which case vanilla never shows its toast.
     */
    private static boolean vanillaIndicatorVisible(Minecraft minecraft) {
        if (minecraft.gui.screen() instanceof PauseScreen pause) {
            return pause.rendersNowPlayingToast();
        }
        if (!minecraft.options.musicToast().get().renderToast() || minecraft.gui.hud.isHidden()) {
            return false;
        }
        var toast = minecraft.gui.toastManager().nowPlayingToast;
        return toast != null && !toast.hasFinishedRendering();
    }

    /** Moves the card down/up smoothly instead of jumping when vanilla's indicator appears or leaves. */
    private static float animateVanillaOffset(float target) {
        long now = Util.getMillis();
        float step = lastOffsetFrame == 0 ? target : Math.min(now - lastOffsetFrame, 100) * OFFSET_SPEED_PER_MS;
        lastOffsetFrame = now;
        if (vanillaOffset < target) {
            vanillaOffset = Math.min(target, vanillaOffset + step);
        } else {
            vanillaOffset = Math.max(target, vanillaOffset - step);
        }
        return vanillaOffset;
    }

    // ------------------------------------------------------------------ card contents

    private static void drawCard(GuiGraphicsExtractor graphics, Font font, MediaSnapshot snapshot, int width) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, BACKGROUND_SPRITE, 0, 0, width, HEIGHT);

        int artY = (HEIGHT - ART_SIZE) / 2;
        Identifier art = ArtworkTextures.small(snapshot.artwork());
        if (art != null) {
            graphics.blit(art, PADDING, artY, PADDING + ART_SIZE, artY + ART_SIZE, 0, 1, 0, 1);
        } else {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MUSIC_NOTES_SPRITE, PADDING + 4, artY + 4, 16, 16);
        }

        boolean playing = snapshot.isPlaying();
        int textWidth = width - TEXT_X - TEXT_RIGHT_PADDING;
        ScrollingText.draw(graphics, font, title(snapshot), TEXT_X, 6, textWidth, playing ? TITLE_COLOR : PAUSED_TITLE_COLOR);
        ScrollingText.draw(graphics, font, subtitle(snapshot), TEXT_X, 17, textWidth, ARTIST_COLOR);

        long duration = snapshot.durationMillis();
        if (duration > 0) {
            int barLeft = TEXT_X;
            int barRight = width - 7;
            int barY = HEIGHT - 5;
            double progress = Math.min(1.0, snapshot.currentPositionMillis() / (double) duration);
            graphics.fill(barLeft, barY, barRight, barY + 1, PROGRESS_BACKGROUND);
            graphics.fill(barLeft, barY, barLeft + (int) ((barRight - barLeft) * progress), barY + 1, PROGRESS_FILL);
        }
    }

    /** Widest text before it starts scrolling. */
    private static int maxTextWidth() {
        int maxCard = PcMusicConfig.CARD_MAX_WIDTH.get();
        if (maxCard <= 0) {
            return MAX_TEXT_WIDTH;
        }
        return Math.clamp(maxCard, PcMusicConfig.MIN_CARD_WIDTH, PcMusicConfig.MAX_CARD_WIDTH) - TEXT_X - TEXT_RIGHT_PADDING;
    }

    private static String title(MediaSnapshot snapshot) {
        return snapshot.isPlaying() ? snapshot.title() : "⏸ " + snapshot.title();
    }

    private static String subtitle(MediaSnapshot snapshot) {
        String artist = snapshot.artist();
        return artist.isEmpty() ? snapshot.appName() : artist;
    }

    /** Card width before scaling: fitted to the text, up to the user's maximum (or the default one). */
    static int width(Font font, MediaSnapshot snapshot) {
        int maxText = maxTextWidth();
        int text = Math.max(ScrollingText.width(font, title(snapshot), maxText),
                ScrollingText.width(font, subtitle(snapshot), maxText));
        return TEXT_X + text + TEXT_RIGHT_PADDING;
    }

}
