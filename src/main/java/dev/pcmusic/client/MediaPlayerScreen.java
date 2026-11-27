package dev.pcmusic.client;

import dev.pcmusic.media.MediaMonitor;
import dev.pcmusic.media.MediaSnapshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.DyeColor;

/** Small media player: album art, track info, progress and transport buttons. */
public final class MediaPlayerScreen extends Screen {
    private static final Identifier MUSIC_NOTES_SPRITE = Identifier.parse("icon/music_notes");
    private static final Identifier SETTINGS_SPRITE = Identifier.fromNamespaceAndPath(dev.pcmusic.PcMusic.MODID, "icon/settings");
    private static final int PANEL_WIDTH = 260;
    private static final int PANEL_HEIGHT = 130;
    private static final int ART_SIZE = 96;
    private static final int TITLE_COLOR = 0xFFFFFFFF;
    private static final int TEXT_COLOR = DyeColor.LIGHT_GRAY.getTextColor();
    private static final int MUTED_COLOR = 0xFF8A8A8A;
    private static final int BAR_BACKGROUND = 0xFF3A3A3A;
    private static final int BAR_FILL = 0xFF1ED760;

    private final MediaMonitor monitor;
    private Button previousButton;
    private Button playPauseButton;
    private Button nextButton;
    private Button muteButton;
    private VolumeSlider volumeSlider;
    private int left;
    private int top;

    public MediaPlayerScreen(MediaMonitor monitor) {
        super(Component.translatable("pcmusic.screen.title"));
        this.monitor = monitor;
    }

    @Override
    protected void init() {
        left = (width - PANEL_WIDTH) / 2;
        top = (height - PANEL_HEIGHT) / 2;
        int infoX = left + ART_SIZE + 12;
        int buttonsY = top + ART_SIZE - 20;

        previousButton = addRenderableWidget(Button.builder(Component.literal("⏮"),
                b -> monitor.send(MediaMonitor.Command.PREVIOUS)).bounds(infoX, buttonsY, 30, 20).build());
        playPauseButton = addRenderableWidget(Button.builder(Component.literal("⏯"),
                b -> monitor.send(MediaMonitor.Command.TOGGLE_PLAY_PAUSE)).bounds(infoX + 34, buttonsY, 40, 20).build());
        nextButton = addRenderableWidget(Button.builder(Component.literal("⏭"),
                b -> monitor.send(MediaMonitor.Command.NEXT)).bounds(infoX + 78, buttonsY, 30, 20).build());
        int bottomRowY = top + PANEL_HEIGHT - 20;
        volumeSlider = addRenderableWidget(new VolumeSlider(left, bottomRowY, 150, 20, monitor));
        muteButton = addRenderableWidget(Button.builder(Component.translatable("pcmusic.screen.mute"),
                b -> monitor.send(MediaMonitor.Command.TOGGLE_MUTE)).bounds(left + 154, bottomRowY, 42, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(left + PANEL_WIDTH - 60, bottomRowY, 60, 20).build());
        SpriteIconButton settings = addRenderableWidget(SpriteIconButton.builder(Component.translatable("pcmusic.settings.title"),
                        b -> minecraft.gui.setScreen(new PcMusicSettingsScreen(this)), true)
                .width(20)
                .sprite(SETTINGS_SPRITE, 15, 15)
                .withTootip()
                .build());
        settings.setPosition(left + PANEL_WIDTH - 20, top);
        refreshButtons();
    }

    @Override
    public void tick() {
        refreshButtons();
    }

    private void refreshButtons() {
        MediaSnapshot snapshot = monitor.snapshot();
        previousButton.active = snapshot.canGoPrevious();
        nextButton.active = snapshot.canGoNext();
        playPauseButton.active = snapshot.canTogglePlayPause();
        playPauseButton.setMessage(Component.literal(snapshot.isPlaying() ? "⏸" : "▶"));
        volumeSlider.sync(snapshot);
        muteButton.active = snapshot.hasVolumeControl();
        muteButton.setMessage(Component.translatable(snapshot.muted() ? "pcmusic.screen.unmute" : "pcmusic.screen.mute"));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        super.extractRenderState(graphics, mouseX, mouseY, a);
        MediaSnapshot snapshot = monitor.snapshot();
        int infoX = left + ART_SIZE + 12;
        int infoWidth = PANEL_WIDTH - ART_SIZE - 12 - 24; // leave room for the settings button

        Identifier art = ArtworkTextures.large(snapshot.artwork());
        if (art != null) {
            graphics.blit(art, left, top, left + ART_SIZE, top + ART_SIZE, 0, 1, 0, 1);
        } else {
            graphics.fill(left, top, left + ART_SIZE, top + ART_SIZE, BAR_BACKGROUND);
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MUSIC_NOTES_SPRITE, left + ART_SIZE / 2 - 16, top + ART_SIZE / 2 - 16, 32, 32);
        }

        if (!monitor.isAvailable()) {
            graphics.text(font, Component.translatable("pcmusic.screen.unavailable"), infoX, top + 4, TEXT_COLOR);
            return;
        }
        if (!snapshot.hasTrack()) {
            graphics.text(font, Component.translatable("pcmusic.screen.nothing_playing"), infoX, top + 4, TEXT_COLOR);
            return;
        }

        ScrollingText.draw(graphics, font, snapshot.title(), infoX, top + 4, infoWidth, TITLE_COLOR);
        ScrollingText.draw(graphics, font, snapshot.artist(), infoX, top + 16, infoWidth, TEXT_COLOR);
        ScrollingText.draw(graphics, font, snapshot.album(), infoX, top + 28, infoWidth, MUTED_COLOR);
        ScrollingText.draw(graphics, font, snapshot.appName(), infoX, top + 40, infoWidth, MUTED_COLOR);

        long duration = snapshot.durationMillis();
        if (duration > 0) {
            long position = snapshot.currentPositionMillis();
            int barY = top + ART_SIZE - 34;
            int barWidth = infoWidth;
            graphics.fill(infoX, barY, infoX + barWidth, barY + 3, BAR_BACKGROUND);
            graphics.fill(infoX, barY, infoX + (int) (barWidth * Math.min(1.0, (double) position / duration)), barY + 3, BAR_FILL);
            String elapsed = formatTime(position);
            String total = formatTime(duration);
            graphics.text(font, elapsed, infoX, barY + 5, MUTED_COLOR);
            graphics.text(font, total, infoX + barWidth - font.width(total), barY + 5, MUTED_COLOR);
        }
    }

    private static String formatTime(long millis) {
        long seconds = millis / 1000;
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
