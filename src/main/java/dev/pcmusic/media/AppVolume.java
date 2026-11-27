package dev.pcmusic.media;

import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Per-application volume through the Windows Core Audio session API (the same data as the
 * "Volume mixer"). Only touches the audio sessions owned by the player's process, never the
 * system master volume.
 * <p>
 * Must be used on a thread where COM is initialised (the media monitor thread).
 */
final class AppVolume {
    private static final UUID CLSID_MM_DEVICE_ENUMERATOR = UUID.fromString("bcde0395-e52f-467c-8e3d-c4579291692e");
    private static final UUID IID_IMM_DEVICE_ENUMERATOR = UUID.fromString("a95664d2-9614-4f35-a746-de8db63617e6");
    private static final UUID IID_IAUDIO_SESSION_MANAGER2 = UUID.fromString("77aa99a0-1bd6-484f-8bc7-2c654c9a9b6f");
    private static final UUID IID_IAUDIO_SESSION_CONTROL2 = UUID.fromString("bfb7ff88-7239-4fc9-8fa2-07c950be9c6d");
    private static final UUID IID_ISIMPLE_AUDIO_VOLUME = UUID.fromString("87ce5498-68d6-44e5-9215-6da47ef883d8");

    // IMMDeviceEnumerator
    private static final int ENUM_AUDIO_ENDPOINTS = 3;
    // IMMDeviceCollection
    private static final int COLLECTION_GET_COUNT = 3;
    private static final int COLLECTION_ITEM = 4;
    // IMMDevice
    private static final int DEVICE_ACTIVATE = 3;
    // IAudioSessionManager2
    private static final int MANAGER_GET_SESSION_ENUMERATOR = 5;
    // IAudioSessionEnumerator
    private static final int SESSIONS_GET_COUNT = 3;
    private static final int SESSIONS_GET_SESSION = 4;
    // IAudioSessionControl2
    private static final int CONTROL_GET_PROCESS_ID = 14;
    // ISimpleAudioVolume
    private static final int VOLUME_SET_MASTER = 3;
    private static final int VOLUME_GET_MASTER = 4;
    private static final int VOLUME_SET_MUTE = 5;
    private static final int VOLUME_GET_MUTE = 6;

    private static final int E_RENDER = 0;
    private static final int DEVICE_STATE_ACTIVE = 1;
    private static final int MIN_NAME_LENGTH = 3;

    /** Volume state of one application: {@code volume} in [0, 1]. */
    record State(float volume, boolean muted) {
    }

    private final MemorySegment enumerator;
    private final Map<Long, String> processNames = new HashMap<>();

    AppVolume() {
        this.enumerator = WinRt.createInstance(CLSID_MM_DEVICE_ENUMERATOR, IID_IMM_DEVICE_ENUMERATOR);
    }

    void close() {
        WinRt.release(enumerator);
    }

    /** Current volume of the app identified by {@code appId}, or {@code null} if it has no audio session. */
    State read(String appId) {
        List<MemorySegment> volumes = volumesFor(appId);
        try {
            if (volumes.isEmpty()) {
                return null;
            }
            MemorySegment first = volumes.getFirst();
            return new State(WinRt.callForFloat(first, VOLUME_GET_MASTER, "GetMasterVolume"),
                    WinRt.callForInt(first, VOLUME_GET_MUTE, "GetMute") != 0);
        } finally {
            volumes.forEach(WinRt::release);
        }
    }

    void setVolume(String appId, float volume) {
        float clamped = Math.clamp(volume, 0f, 1f);
        List<MemorySegment> volumes = volumesFor(appId);
        try {
            for (MemorySegment session : volumes) {
                WinRt.callWithFloat(session, VOLUME_SET_MASTER, clamped, "SetMasterVolume");
                if (clamped > 0f && WinRt.callForInt(session, VOLUME_GET_MUTE, "GetMute") != 0) {
                    WinRt.callWithBool(session, VOLUME_SET_MUTE, false, "SetMute");
                }
            }
        } finally {
            volumes.forEach(WinRt::release);
        }
    }

    void setMuted(String appId, boolean muted) {
        List<MemorySegment> volumes = volumesFor(appId);
        try {
            for (MemorySegment session : volumes) {
                WinRt.callWithBool(session, VOLUME_SET_MUTE, muted, "SetMute");
            }
        } finally {
            volumes.forEach(WinRt::release);
        }
    }

    /**
     * Collects {@code ISimpleAudioVolume} pointers for every audio session (on every active output
     * device) whose process matches the media app. Caller releases them.
     */
    private List<MemorySegment> volumesFor(String appId) {
        List<MemorySegment> result = new ArrayList<>();
        if (appId.isEmpty()) {
            return result;
        }
        String app = appId.toLowerCase(Locale.ROOT);
        MemorySegment devices = WinRt.callForPointer(enumerator, ENUM_AUDIO_ENDPOINTS, E_RENDER, DEVICE_STATE_ACTIVE, "EnumAudioEndpoints");
        try {
            int deviceCount = WinRt.callForInt(devices, COLLECTION_GET_COUNT, "Devices.GetCount");
            for (int d = 0; d < deviceCount; d++) {
                MemorySegment device = WinRt.callForPointer(devices, COLLECTION_ITEM, d, "Devices.Item");
                try {
                    collectSessions(device, app, result);
                } finally {
                    WinRt.release(device);
                }
            }
        } finally {
            WinRt.release(devices);
        }
        return result;
    }

    private void collectSessions(MemorySegment device, String app, List<MemorySegment> result) {
        MemorySegment manager = WinRt.activate(device, DEVICE_ACTIVATE, IID_IAUDIO_SESSION_MANAGER2, "Activate(IAudioSessionManager2)");
        try {
            MemorySegment sessions = WinRt.callForPointer(manager, MANAGER_GET_SESSION_ENUMERATOR, "GetSessionEnumerator");
            try {
                int count = WinRt.callForInt(sessions, SESSIONS_GET_COUNT, "Sessions.GetCount");
                for (int i = 0; i < count; i++) {
                    MemorySegment control = WinRt.callForPointer(sessions, SESSIONS_GET_SESSION, i, "Sessions.GetSession");
                    try {
                        MemorySegment control2 = WinRt.queryInterface(control, IID_IAUDIO_SESSION_CONTROL2);
                        try {
                            long pid = Integer.toUnsignedLong(WinRt.callForInt(control2, CONTROL_GET_PROCESS_ID, "GetProcessId"));
                            if (pid != 0 && matches(app, processName(pid))) {
                                result.add(WinRt.queryInterface(control, IID_ISIMPLE_AUDIO_VOLUME));
                            }
                        } finally {
                            WinRt.release(control2);
                        }
                    } finally {
                        WinRt.release(control);
                    }
                }
            } finally {
                WinRt.release(sessions);
            }
        } finally {
            WinRt.release(manager);
        }
    }

    /**
     * The media session only tells us an AppUserModelId ("Spotify.exe", "Chrome",
     * "SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify"), so match it against the executable name.
     */
    private static boolean matches(String appIdLower, String exeName) {
        return exeName.length() >= MIN_NAME_LENGTH && appIdLower.contains(exeName);
    }

    /** Lower-case executable name without extension, e.g. "spotify". Cached per PID. */
    private String processName(long pid) {
        if (processNames.size() > 256) {
            processNames.clear(); // PIDs get reused; keep the cache short-lived
        }
        return processNames.computeIfAbsent(pid, id -> ProcessHandle.of(id)
                .flatMap(handle -> handle.info().command())
                .map(command -> {
                    String file = Path.of(command).getFileName().toString().toLowerCase(Locale.ROOT);
                    return file.endsWith(".exe") ? file.substring(0, file.length() - 4) : file;
                })
                .orElse(""));
    }
}
