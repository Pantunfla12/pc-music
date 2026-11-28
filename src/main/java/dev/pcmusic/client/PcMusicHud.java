package dev.pcmusic.client;

import org.jspecify.annotations.Nullable;

/**
 * Public, dependency-free API: where the PC Music card is on screen right now, so other HUD mods
 * can avoid overlapping it. Call it reflectively, e.g.
 * <pre>{@code
 * float[] card = (float[]) Class.forName("dev.pcmusic.client.PcMusicHud").getMethod("cardBounds").invoke(null);
 * }</pre>
 * Coordinates are GUI-scaled pixels: {@code {left, top, width, height}}.
 */
public final class PcMusicHud {
    /** A card not drawn for this long is considered gone (e.g. the HUD stopped rendering). */
    private static final long STALE_NANOS = 250_000_000L;

    private static volatile float @Nullable [] bounds;
    private static volatile long drawnAt;

    private PcMusicHud() {
    }

    /** {@code {left, top, width, height}} of the visible card, or {@code null} when it is not on screen. */
    public static float @Nullable [] cardBounds() {
        float[] current = bounds;
        if (current == null || System.nanoTime() - drawnAt > STALE_NANOS) {
            return null;
        }
        return current.clone();
    }

    static void publish(float left, float top, float width, float height) {
        bounds = new float[] {left, top, width, height};
        drawnAt = System.nanoTime();
    }

    static void clear() {
        bounds = null;
    }
}
