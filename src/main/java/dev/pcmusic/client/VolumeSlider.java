package dev.pcmusic.client;

import dev.pcmusic.media.MediaMonitor;
import dev.pcmusic.media.MediaSnapshot;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

/** Slider bound to the playing app's own volume in the Windows mixer. */
final class VolumeSlider extends AbstractSliderButton {
    /** After the user moves the slider, ignore polled values briefly so it does not jump back. */
    private static final long USER_GRACE_MS = 1500;

    private final MediaMonitor monitor;
    private String appName = "";
    private boolean controllable;
    private long lastUserChange;

    VolumeSlider(int x, int y, int width, int height, MediaMonitor monitor) {
        super(x, y, width, height, Component.empty(), 0);
        this.monitor = monitor;
        setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("pcmusic.screen.volume.tooltip")));
        sync(monitor.snapshot());
    }

    /** Pulls the latest volume from the monitor unless the user is interacting with the slider. */
    void sync(MediaSnapshot snapshot) {
        controllable = snapshot.hasVolumeControl();
        appName = snapshot.appName();
        active = controllable;
        boolean userBusy = dragging || System.currentTimeMillis() - lastUserChange < USER_GRACE_MS;
        if (controllable && !userBusy) {
            value = snapshot.muted() ? 0 : snapshot.volume();
        }
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        if (!controllable) {
            setMessage(Component.translatable("pcmusic.screen.volume_unavailable"));
        } else {
            setMessage(Component.translatable("pcmusic.screen.volume", appName, Math.round(value * 100)));
        }
    }

    @Override
    protected void applyValue() {
        lastUserChange = System.currentTimeMillis();
        monitor.setVolume((float) value);
    }
}
