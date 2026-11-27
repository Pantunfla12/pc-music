package dev.pcmusic.media;

/**
 * Immutable view of the system media session at one point in time.
 *
 * @param appId            AppUserModelId of the player (e.g. "Spotify.exe")
 * @param positionMillis   playback position when the snapshot was taken
 * @param durationMillis   track length, or 0 when unknown
 * @param capturedAtNanos  {@link System#nanoTime()} when the snapshot was taken, used to extrapolate progress
 * @param artwork          raw image bytes (JPEG/PNG) or {@code null}
 * @param volume           the player's own mixer volume in [0, 1], or -1 when it cannot be controlled
 */
public record MediaSnapshot(
        String appId,
        String title,
        String artist,
        String album,
        PlaybackStatus status,
        long positionMillis,
        long durationMillis,
        long capturedAtNanos,
        byte[] artwork,
        boolean canGoNext,
        boolean canGoPrevious,
        boolean canTogglePlayPause,
        float volume,
        boolean muted) {

    public static final MediaSnapshot NONE = new MediaSnapshot("", "", "", "", PlaybackStatus.CLOSED,
            0, 0, 0, null, false, false, false, -1f, false);

    public boolean hasTrack() {
        return !title.isEmpty();
    }

    public boolean hasVolumeControl() {
        return volume >= 0f;
    }

    public boolean isPlaying() {
        return status == PlaybackStatus.PLAYING;
    }

    /** Same song as {@code other}, ignoring position/status changes. */
    public boolean sameTrack(MediaSnapshot other) {
        return title.equals(other.title) && artist.equals(other.artist) && album.equals(other.album)
                && appId.equals(other.appId);
    }

    /** Position extrapolated to "now" while playing, clamped to the track length. */
    public long currentPositionMillis() {
        long position = positionMillis;
        if (isPlaying()) {
            position += (System.nanoTime() - capturedAtNanos) / 1_000_000L;
        }
        return durationMillis > 0 ? Math.min(position, durationMillis) : position;
    }

    /** Human friendly player name derived from the AppUserModelId. */
    public String appName() {
        String id = appId;
        int bang = id.lastIndexOf('!');
        if (bang >= 0) {
            id = id.substring(0, bang);
        }
        int underscore = id.indexOf('_');
        if (underscore > 0 && id.contains(".")) {
            id = id.substring(0, underscore); // packaged app family names: "SpotifyAB.SpotifyMusic_zpdnekdrzrea0"
        }
        if (id.toLowerCase().endsWith(".exe")) {
            id = id.substring(0, id.length() - 4);
        }
        int dot = id.lastIndexOf('.');
        if (dot >= 0 && dot < id.length() - 1) {
            id = id.substring(dot + 1);
        }
        return id;
    }

    public enum PlaybackStatus {
        CLOSED, OPENED, CHANGING, STOPPED, PLAYING, PAUSED;

        static PlaybackStatus fromNative(int value) {
            PlaybackStatus[] values = values();
            return value >= 0 && value < values.length ? values[value] : CLOSED;
        }
    }
}
