package dev.pcmusic.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.pcmusic.PcMusic;
import dev.pcmusic.PcMusicConfig;
import dev.pcmusic.media.MediaMonitor;
import dev.pcmusic.media.MediaSnapshot;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.SelectMusicEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Wires the media monitor into the game: key bindings, track-change toasts and vanilla music handling. */
public final class PcMusicClient {
    private static final KeyMapping.Category CATEGORY =
            new KeyMapping.Category(Identifier.fromNamespaceAndPath(PcMusic.MODID, "media"));

    private static final KeyMapping OPEN_PLAYER = new KeyMapping("key.pcmusic.open_player",
            InputConstants.KEY_U, CATEGORY);
    private static final KeyMapping PLAY_PAUSE = new KeyMapping("key.pcmusic.play_pause",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    private static final KeyMapping NEXT = new KeyMapping("key.pcmusic.next",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    private static final KeyMapping PREVIOUS = new KeyMapping("key.pcmusic.previous",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    private static final KeyMapping VOLUME_UP = new KeyMapping("key.pcmusic.volume_up",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    private static final KeyMapping VOLUME_DOWN = new KeyMapping("key.pcmusic.volume_down",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    private static final KeyMapping MUTE = new KeyMapping("key.pcmusic.mute",
            InputConstants.UNKNOWN.getValue(), CATEGORY);

    private static final Identifier CARD_LAYER = Identifier.fromNamespaceAndPath(PcMusic.MODID, "now_playing_card");
    private static final MediaMonitor MONITOR = new MediaMonitor();
    private static final float VOLUME_STEP = 0.05f;
    /** Window during which repeated volume key presses build on the predicted value, not the polled one. */
    private static final long VOLUME_PREDICTION_MS = 1500;

    private static MediaSnapshot lastAnnounced = MediaSnapshot.NONE;
    private static boolean wasPlaying;
    private static float predictedVolume;
    private static long lastVolumeKey;

    private PcMusicClient() {
    }

    public static MediaMonitor monitor() {
        return MONITOR;
    }

    public static void init(IEventBus modBus) {
        if (!MediaMonitor.isSupportedPlatform()) {
            PcMusic.LOGGER.warn("PC Music only supports Windows; the mod will stay idle on this system");
        }
        modBus.addListener(PcMusicClient::onClientSetup);
        modBus.addListener(PcMusicClient::onRegisterKeys);
        modBus.addListener(PcMusicClient::onRegisterGuiLayers);
        NeoForge.EVENT_BUS.addListener(PcMusicClient::onScreenRender);
        NeoForge.EVENT_BUS.addListener(PcMusicClient::onClientTick);
        NeoForge.EVENT_BUS.addListener(PcMusicClient::onScreenKey);
        NeoForge.EVENT_BUS.addListener(PcMusicClient::onSelectMusic);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        MONITOR.start(PcMusicConfig.POLL_INTERVAL_MS.get());
    }

    private static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.registerCategory(CATEGORY);
        event.register(OPEN_PLAYER);
        event.register(PLAY_PAUSE);
        event.register(NEXT);
        event.register(PREVIOUS);
        event.register(VOLUME_UP);
        event.register(VOLUME_DOWN);
        event.register(MUTE);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (OPEN_PLAYER.consumeClick()) {
            if (minecraft.gui.screen() == null) {
                minecraft.gui.setScreen(new MediaPlayerScreen(MONITOR));
            }
        }
        while (PLAY_PAUSE.consumeClick()) {
            MONITOR.send(MediaMonitor.Command.TOGGLE_PLAY_PAUSE);
        }
        while (NEXT.consumeClick()) {
            MONITOR.send(MediaMonitor.Command.NEXT);
        }
        while (PREVIOUS.consumeClick()) {
            MONITOR.send(MediaMonitor.Command.PREVIOUS);
        }
        while (VOLUME_UP.consumeClick()) {
            stepVolume(minecraft, VOLUME_STEP);
        }
        while (VOLUME_DOWN.consumeClick()) {
            stepVolume(minecraft, -VOLUME_STEP);
        }
        while (MUTE.consumeClick()) {
            MediaSnapshot snapshot = MONITOR.snapshot();
            if (snapshot.hasVolumeControl()) {
                MONITOR.send(MediaMonitor.Command.TOGGLE_MUTE);
                minecraft.gui.hud.setOverlayMessage(Component.translatable(
                        snapshot.muted() ? "pcmusic.hud.unmuted" : "pcmusic.hud.muted", snapshot.appName()), false);
            }
        }

        announceTrackChanges();
    }

    /** Changes the player's own volume and shows the new level in the action bar. */
    private static void stepVolume(Minecraft minecraft, float step) {
        MediaSnapshot snapshot = MONITOR.snapshot();
        if (!snapshot.hasVolumeControl()) {
            minecraft.gui.hud.setOverlayMessage(Component.translatable("pcmusic.screen.volume_unavailable"), false);
            return;
        }
        long now = System.currentTimeMillis();
        float base = now - lastVolumeKey < VOLUME_PREDICTION_MS ? predictedVolume : (snapshot.muted() ? 0f : snapshot.volume());
        predictedVolume = Math.clamp(Math.round((base + step) * 20f) / 20f, 0f, 1f);
        lastVolumeKey = now;
        MONITOR.setVolume(predictedVolume);
        minecraft.gui.hud.setOverlayMessage(Component.translatable("pcmusic.screen.volume",
                snapshot.appName(), Math.round(predictedVolume * 100)), false);
    }

    private static void announceTrackChanges() {
        MediaSnapshot snapshot = MONITOR.snapshot();
        boolean playing = snapshot.isPlaying();
        if (snapshot.hasTrack() && playing) {
            boolean newTrack = !snapshot.sameTrack(lastAnnounced);
            // Resuming re-announces the song, unless the card is pinned (it is already on screen then).
            boolean resumed = !wasPlaying && PcMusicConfig.PINNED_MODE.get() == PcMusicConfig.PinnedMode.OFF;
            if (newTrack || resumed) {
                lastAnnounced = snapshot;
                if (PcMusicConfig.SHOW_TOAST.get()) {
                    NowPlayingCard.announce();
                }
            }
        }
        wasPlaying = playing;
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(CARD_LAYER, (graphics, deltaTracker) -> NowPlayingCard.renderHud(graphics, MONITOR));
    }

/**
     * Pressing the same key that opened the mod's screen closes it again (and any of the mod's
     * screens opened from it), unless the player is typing in a text field.
     */
    private static void onScreenKey(ScreenEvent.KeyPressed.Pre event) {
        net.minecraft.client.gui.screens.Screen screen = event.getScreen();
        boolean ours = screen instanceof MediaPlayerScreen
                || screen instanceof PcMusicSettingsScreen
                || screen instanceof CardPositionScreen;
        if (!ours || !OPEN_PLAYER.matches(event.getKeyEvent())
                || screen.getFocused() instanceof net.minecraft.client.gui.components.EditBox) {
            return;
        }
        screen.onClose();
        Minecraft.getInstance().gui.setScreen(null);
        event.setCanceled(true);
    }

    private static void onScreenRender(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof PcMusicSettingsScreen) && !(event.getScreen() instanceof CardPositionScreen)) {
            NowPlayingCard.renderOverScreen(event.getGuiGraphics(), MONITOR);
        }
    }

    /** Keeps Minecraft's soundtrack quiet while the PC is playing something else. */
    private static void onSelectMusic(SelectMusicEvent event) {
        if (MONITOR.snapshot().isPlaying()) {
            event.overrideMusic(null);
        }
    }
}
