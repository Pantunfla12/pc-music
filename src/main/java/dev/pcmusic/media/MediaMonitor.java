package dev.pcmusic.media;

import dev.pcmusic.PcMusic;

import java.lang.foreign.MemorySegment;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Polls the Windows "Global System Media Transport Controls" (the same source as the volume flyout
 * media widget) on a dedicated background thread and exposes the latest {@link MediaSnapshot}.
 * <p>
 * All WinRT calls stay on the monitor thread; the game thread only reads the volatile snapshot
 * and enqueues commands.
 */
public final class MediaMonitor {
    private static final String MANAGER_CLASS = "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager";

    private static final UUID IID_MANAGER_STATICS = UUID.fromString("2050c4ee-11a0-57de-aed7-c97c70338245");

    // IGlobalSystemMediaTransportControlsSessionManagerStatics
    private static final int STATICS_REQUEST_ASYNC = 6;
    // IGlobalSystemMediaTransportControlsSessionManager
    private static final int MANAGER_GET_CURRENT_SESSION = 6;
    private static final int MANAGER_GET_SESSIONS = 7;
    // IVectorView<T>
    private static final int VECTOR_GET_AT = 6;
    private static final int VECTOR_GET_SIZE = 7;
    // IGlobalSystemMediaTransportControlsSession
    private static final int SESSION_GET_APP_ID = 6;
    private static final int SESSION_TRY_GET_MEDIA_PROPERTIES = 7;
    private static final int SESSION_GET_TIMELINE = 8;
    private static final int SESSION_GET_PLAYBACK_INFO = 9;
    private static final int SESSION_TRY_SKIP_NEXT = 16;
    private static final int SESSION_TRY_SKIP_PREVIOUS = 17;
    private static final int SESSION_TRY_TOGGLE_PLAY_PAUSE = 20;
    // IGlobalSystemMediaTransportControlsSessionMediaProperties
    private static final int PROPS_TITLE = 6;
    private static final int PROPS_ARTIST = 9;
    private static final int PROPS_ALBUM_TITLE = 10;
    private static final int PROPS_THUMBNAIL = 15;
    // IGlobalSystemMediaTransportControlsSessionPlaybackInfo
    private static final int PLAYBACK_GET_CONTROLS = 6;
    private static final int PLAYBACK_GET_STATUS = 7;
    // IGlobalSystemMediaTransportControlsSessionPlaybackControls
    private static final int CONTROLS_NEXT_ENABLED = 12;
    private static final int CONTROLS_PREVIOUS_ENABLED = 13;
    private static final int CONTROLS_TOGGLE_ENABLED = 16;
    // IGlobalSystemMediaTransportControlsSessionTimelineProperties
    private static final int TIMELINE_START = 6;
    private static final int TIMELINE_END = 7;
    private static final int TIMELINE_POSITION = 10;
    private static final int TIMELINE_LAST_UPDATED = 11;
    // IRandomAccessStreamReference
    private static final int STREAM_REF_OPEN_READ_ASYNC = 6;

    private static final long ASYNC_TIMEOUT_MS = 3000;
    private static final int MAX_ARTWORK_BYTES = 4 * 1024 * 1024;
    /** Windows FILETIME epoch (1601-01-01) to Unix epoch, in 100ns ticks. */
    private static final long FILETIME_UNIX_OFFSET_TICKS = 116_444_736_000_000_000L;

    public enum Command { TOGGLE_PLAY_PAUSE, NEXT, PREVIOUS, VOLUME_UP, VOLUME_DOWN, TOGGLE_MUTE }

    private static final float VOLUME_STEP = 0.05f;

    private final ConcurrentLinkedQueue<Command> commands = new ConcurrentLinkedQueue<>();
    private final Object wakeLock = new Object();
    private volatile MediaSnapshot snapshot = MediaSnapshot.NONE;
    private volatile boolean running;
    private volatile boolean available = true;
    /** Latest requested absolute volume; slider drags are coalesced into a single native call. */
    private volatile float pendingVolume = Float.NaN;
    private Thread thread;

    private MemorySegment manager = MemorySegment.NULL;
    private AppVolume appVolume;
    private String lastArtworkKey = "";
    private byte[] lastArtwork;

    public static boolean isSupportedPlatform() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    public MediaSnapshot snapshot() {
        return snapshot;
    }

    /** False once the Windows media API turned out to be unusable on this machine. */
    public boolean isAvailable() {
        return available;
    }

    public void send(Command command) {
        commands.add(command);
        wake();
    }

    /** Sets the playing app's own volume (0..1) in the Windows mixer. */
    public void setVolume(float volume) {
        pendingVolume = Math.clamp(volume, 0f, 1f);
        wake();
    }

    public synchronized void start(long pollIntervalMillis) {
        if (running || !isSupportedPlatform()) {
            available = isSupportedPlatform();
            return;
        }
        running = true;
        thread = new Thread(() -> run(pollIntervalMillis), "PcMusic-MediaMonitor");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        wake();
    }

    private void wake() {
        synchronized (wakeLock) {
            wakeLock.notifyAll();
        }
    }

    private void run(long pollIntervalMillis) {
        try {
            WinRt.initThread();
            manager = requestManager();
        } catch (Throwable t) {
            PcMusic.LOGGER.error("Windows media controls are unavailable; PC Music is disabled", t);
            available = false;
            running = false;
            return;
        }
        try {
            appVolume = new AppVolume();
        } catch (Throwable t) {
            PcMusic.LOGGER.warn("Windows audio mixer is unavailable; per-app volume control is disabled", t);
        }

        int consecutiveFailures = 0;
        while (running) {
            try {
                MemorySegment session = pickSession();
                try {
                    String appId = WinRt.isNull(session) ? "" : WinRt.callForString(session, SESSION_GET_APP_ID, "SourceAppUserModelId");
                    Command command;
                    while ((command = commands.poll()) != null) {
                        execute(session, appId, command);
                    }
                    float volume = pendingVolume;
                    if (!Float.isNaN(volume)) {
                        pendingVolume = Float.NaN;
                        if (appVolume != null) {
                            appVolume.setVolume(appId, volume);
                        }
                    }
                    snapshot = WinRt.isNull(session) ? MediaSnapshot.NONE : read(session);
                } finally {
                    WinRt.release(session);
                }
                consecutiveFailures = 0;
            } catch (Throwable t) {
                if (++consecutiveFailures <= 3) {
                    PcMusic.LOGGER.warn("Failed to read the media session", t);
                }
                snapshot = MediaSnapshot.NONE;
            }

            synchronized (wakeLock) {
                if (running && commands.isEmpty() && Float.isNaN(pendingVolume)) {
                    try {
                        wakeLock.wait(pollIntervalMillis);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        running = false;
                    }
                }
            }
        }
        if (appVolume != null) {
            appVolume.close();
            appVolume = null;
        }
        WinRt.release(manager);
        manager = MemorySegment.NULL;
    }

    private static MemorySegment requestManager() {
        MemorySegment statics = WinRt.activationFactory(MANAGER_CLASS, IID_MANAGER_STATICS);
        try {
            MemorySegment operation = WinRt.callForPointer(statics, STATICS_REQUEST_ASYNC, "RequestAsync");
            MemorySegment result = WinRt.await(operation, ASYNC_TIMEOUT_MS);
            if (WinRt.isNull(result)) {
                throw new IllegalStateException("GlobalSystemMediaTransportControlsSessionManager.RequestAsync returned nothing");
            }
            return result;
        } finally {
            WinRt.release(statics);
        }
    }

    /**
     * Prefers a session that is actually playing (so a paused browser tab does not hide Spotify),
     * falling back to whatever Windows considers the current session. Caller releases the result.
     */
    private MemorySegment pickSession() {
        MemorySegment sessions = WinRt.callForPointer(manager, MANAGER_GET_SESSIONS, "GetSessions");
        if (!WinRt.isNull(sessions)) {
            try {
                int size = WinRt.callForInt(sessions, VECTOR_GET_SIZE, "Sessions.Size");
                for (int i = 0; i < size; i++) {
                    MemorySegment candidate = WinRt.callForPointer(sessions, VECTOR_GET_AT, i, "Sessions.GetAt");
                    if (WinRt.isNull(candidate)) {
                        continue;
                    }
                    if (statusOf(candidate) == MediaSnapshot.PlaybackStatus.PLAYING) {
                        return candidate;
                    }
                    WinRt.release(candidate);
                }
            } finally {
                WinRt.release(sessions);
            }
        }
        return WinRt.callForPointer(manager, MANAGER_GET_CURRENT_SESSION, "GetCurrentSession");
    }

    private static MediaSnapshot.PlaybackStatus statusOf(MemorySegment session) {
        MemorySegment info = WinRt.callForPointer(session, SESSION_GET_PLAYBACK_INFO, "GetPlaybackInfo");
        try {
            return WinRt.isNull(info) ? MediaSnapshot.PlaybackStatus.CLOSED
                    : MediaSnapshot.PlaybackStatus.fromNative(WinRt.callForInt(info, PLAYBACK_GET_STATUS, "PlaybackStatus"));
        } finally {
            WinRt.release(info);
        }
    }

    private void execute(MemorySegment session, String appId, Command command) {
        if (WinRt.isNull(session)) {
            return;
        }
        switch (command) {
            case TOGGLE_PLAY_PAUSE -> WinRt.fireAndForget(WinRt.callForPointer(session, SESSION_TRY_TOGGLE_PLAY_PAUSE, "TryTogglePlayPauseAsync"));
            case NEXT -> WinRt.fireAndForget(WinRt.callForPointer(session, SESSION_TRY_SKIP_NEXT, "TrySkipNextAsync"));
            case PREVIOUS -> WinRt.fireAndForget(WinRt.callForPointer(session, SESSION_TRY_SKIP_PREVIOUS, "TrySkipPreviousAsync"));
            case VOLUME_UP, VOLUME_DOWN, TOGGLE_MUTE -> {
                if (appVolume == null) {
                    return;
                }
                AppVolume.State state = appVolume.read(appId);
                if (state == null) {
                    return;
                }
                if (command == Command.TOGGLE_MUTE) {
                    appVolume.setMuted(appId, !state.muted());
                } else {
                    float step = command == Command.VOLUME_UP ? VOLUME_STEP : -VOLUME_STEP;
                    appVolume.setVolume(appId, Math.round((state.volume() + step) * 20f) / 20f);
                }
            }
        }
    }

    private MediaSnapshot read(MemorySegment session) {
        String appId = WinRt.callForString(session, SESSION_GET_APP_ID, "SourceAppUserModelId");

        String title = "";
        String artist = "";
        String album = "";
        MemorySegment thumbnailRef = MemorySegment.NULL;
        MemorySegment props = WinRt.await(
                WinRt.callForPointer(session, SESSION_TRY_GET_MEDIA_PROPERTIES, "TryGetMediaPropertiesAsync"), ASYNC_TIMEOUT_MS);
        if (!WinRt.isNull(props)) {
            try {
                title = WinRt.callForString(props, PROPS_TITLE, "Title");
                artist = WinRt.callForString(props, PROPS_ARTIST, "Artist");
                album = WinRt.callForString(props, PROPS_ALBUM_TITLE, "AlbumTitle");
                thumbnailRef = WinRt.callForPointer(props, PROPS_THUMBNAIL, "Thumbnail");
            } finally {
                WinRt.release(props);
            }
        }

        MediaSnapshot.PlaybackStatus status = MediaSnapshot.PlaybackStatus.CLOSED;
        boolean canNext = false;
        boolean canPrevious = false;
        boolean canToggle = false;
        MemorySegment info = WinRt.callForPointer(session, SESSION_GET_PLAYBACK_INFO, "GetPlaybackInfo");
        if (!WinRt.isNull(info)) {
            try {
                status = MediaSnapshot.PlaybackStatus.fromNative(WinRt.callForInt(info, PLAYBACK_GET_STATUS, "PlaybackStatus"));
                MemorySegment controls = WinRt.callForPointer(info, PLAYBACK_GET_CONTROLS, "Controls");
                if (!WinRt.isNull(controls)) {
                    try {
                        canNext = WinRt.callForInt(controls, CONTROLS_NEXT_ENABLED, "IsNextEnabled") != 0;
                        canPrevious = WinRt.callForInt(controls, CONTROLS_PREVIOUS_ENABLED, "IsPreviousEnabled") != 0;
                        canToggle = WinRt.callForInt(controls, CONTROLS_TOGGLE_ENABLED, "IsPlayPauseToggleEnabled") != 0;
                    } finally {
                        WinRt.release(controls);
                    }
                }
            } finally {
                WinRt.release(info);
            }
        }

        long positionMs = 0;
        long durationMs = 0;
        long capturedAt = System.nanoTime();
        MemorySegment timeline = WinRt.callForPointer(session, SESSION_GET_TIMELINE, "GetTimelineProperties");
        if (!WinRt.isNull(timeline)) {
            try {
                long start = WinRt.callForLong(timeline, TIMELINE_START, "StartTime");
                long end = WinRt.callForLong(timeline, TIMELINE_END, "EndTime");
                long position = WinRt.callForLong(timeline, TIMELINE_POSITION, "Position");
                long lastUpdated = WinRt.callForLong(timeline, TIMELINE_LAST_UPDATED, "LastUpdatedTime");
                durationMs = Math.max(0, (end - start) / 10_000L);
                positionMs = Math.max(0, (position - start) / 10_000L);
                // Players only push timeline updates occasionally; move the reference point back to
                // when Windows last received the position so progress extrapolation stays accurate.
                if (lastUpdated > 0 && status == MediaSnapshot.PlaybackStatus.PLAYING) {
                    long lastUpdatedUnixMs = (lastUpdated - FILETIME_UNIX_OFFSET_TICKS) / 10_000L;
                    long ageMs = System.currentTimeMillis() - lastUpdatedUnixMs;
                    if (ageMs > 0 && ageMs < 24L * 60 * 60 * 1000) {
                        capturedAt -= ageMs * 1_000_000L;
                    }
                }
            } finally {
                WinRt.release(timeline);
            }
        }

        byte[] artwork = readArtwork(appId + '\u0000' + title + '\u0000' + artist + '\u0000' + album, thumbnailRef);

        float volume = -1f;
        boolean muted = false;
        if (appVolume != null) {
            try {
                AppVolume.State state = appVolume.read(appId);
                if (state != null) {
                    volume = state.volume();
                    muted = state.muted();
                }
            } catch (RuntimeException e) {
                PcMusic.LOGGER.debug("Could not read app volume", e);
            }
        }
        return new MediaSnapshot(appId, title, artist, album, status, positionMs, durationMs, capturedAt, artwork,
                canNext, canPrevious, canToggle, volume, muted);
    }

    /** Reads album art once per track; consumes (releases) {@code thumbnailRef}. */
    private byte[] readArtwork(String trackKey, MemorySegment thumbnailRef) {
        try {
            if (trackKey.equals(lastArtworkKey) && lastArtwork != null) {
                return lastArtwork;
            }
            byte[] artwork = null;
            if (!WinRt.isNull(thumbnailRef)) {
                MemorySegment stream = WinRt.await(
                        WinRt.callForPointer(thumbnailRef, STREAM_REF_OPEN_READ_ASYNC, "OpenReadAsync"), ASYNC_TIMEOUT_MS);
                if (!WinRt.isNull(stream)) {
                    try {
                        artwork = WinRt.readRandomAccessStream(stream, MAX_ARTWORK_BYTES);
                    } finally {
                        WinRt.release(stream);
                    }
                }
            }
            // Spotify sometimes publishes the title before the artwork; only cache once we have it.
            lastArtworkKey = artwork != null && artwork.length > 0 ? trackKey : "";
            lastArtwork = artwork;
            return artwork;
        } catch (RuntimeException e) {
            PcMusic.LOGGER.debug("Could not read album artwork", e);
            return null;
        } finally {
            WinRt.release(thumbnailRef);
        }
    }
}
