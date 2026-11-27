package dev.pcmusic.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.pcmusic.PcMusicConfig;
import dev.pcmusic.PcMusicConfig.Position;
import dev.pcmusic.media.MediaSnapshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * Lets the player drag the now-playing card anywhere on screen. The result is stored as fractions
 * of the free space, so it stays in place across resolutions and GUI scales. Edges snap.
 */
public final class CardPositionScreen extends Screen {
    private static final int SNAP_DISTANCE = 6;
    private static final int OUTLINE = 0xFFFFFFFF;
    private static final int OUTLINE_IDLE = 0x80FFFFFF;
    private static final int GUIDE = 0x60FFFFFF;
    private static final int DIM = 0x50000000;
    // Minecraft 26.x uses SDL mouse button numbers (left = 1, right = 3), not GLFW's 0/1.
    private static final int LEFT_BUTTON = InputConstants.MOUSE_BUTTON_LEFT;
    private static final int RIGHT_BUTTON = InputConstants.MOUSE_BUTTON_RIGHT;

    private final @Nullable Screen parent;
    private final MediaSnapshot snapshot;
    private float fx;
    private float fy;
    private boolean dragging;
    private double grabX;
    private double grabY;
    private boolean snappedX;
    private boolean snappedY;

    public CardPositionScreen(@Nullable Screen parent, MediaSnapshot snapshot) {
        super(Component.translatable("pcmusic.position_editor.title"));
        this.parent = parent;
        this.snapshot = snapshot;
        Position position = PcMusicConfig.POSITION.get();
        this.fx = position.x();
        this.fy = position.y();
    }

    @Override
    protected void init() {
        int y = height / 2 + 30;
        addRenderableWidget(Button.builder(Component.translatable("pcmusic.position_editor.reset"), b -> {
            fx = 0;
            fy = 0;
        }).bounds(width / 2 - 102, y, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(width / 2 + 2, y, 100, 20).build());
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        // Light dim only, so the HUD layout stays visible while positioning the card.
        graphics.fill(0, 0, width, height, DIM);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        super.extractRenderState(graphics, mouseX, mouseY, a);
        graphics.centeredText(font, title, width / 2, height / 2 - 20, 0xFFFFFFFF);
        graphics.centeredText(font, Component.translatable("pcmusic.position_editor.hint"), width / 2, height / 2 - 6, 0xFFC0C0C0);

        if (dragging) {
            if (snappedX) {
                int x = fx < 0.5f ? 0 : width - 1;
                graphics.fill(x, 0, x + 1, height, GUIDE);
            }
            if (snappedY) {
                int y = fy < 0.5f ? 0 : height - 1;
                graphics.fill(0, y, width, y + 1, GUIDE);
            }
        }

        graphics.nextStratum();
        NowPlayingCard.Bounds card = NowPlayingCard.draw(graphics, minecraft, snapshot, fx, fy, 1f, false);
        boolean hovered = card.contains(mouseX, mouseY);
        outline(graphics, card, dragging || hovered ? OUTLINE : OUTLINE_IDLE);
    }

    private static void outline(GuiGraphicsExtractor graphics, NowPlayingCard.Bounds card, int color) {
        int x0 = (int) Math.floor(card.left()) - 1;
        int y0 = (int) Math.floor(card.top()) - 1;
        int x1 = (int) Math.ceil(card.left() + card.width()) + 1;
        int y1 = (int) Math.ceil(card.top() + card.height()) + 1;
        graphics.fill(x0, y0, x1, y0 + 1, color);
        graphics.fill(x0, y1 - 1, x1, y1, color);
        graphics.fill(x0, y0, x0 + 1, y1, color);
        graphics.fill(x1 - 1, y0, x1, y1, color);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        NowPlayingCard.Bounds card = NowPlayingCard.bounds(width, height, minecraft, snapshot, fx, fy);
        if (card.contains(event.x(), event.y())) {
            if (event.input() == RIGHT_BUTTON) {
                fx = 0;
                fy = 0;
                return true;
            }
            if (event.input() == LEFT_BUTTON) {
                dragging = true;
                grabX = event.x() - card.left();
                grabY = event.y() - card.top();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!dragging) {
            return super.mouseDragged(event, dx, dy);
        }
        NowPlayingCard.Bounds card = NowPlayingCard.bounds(width, height, minecraft, snapshot, fx, fy);
        float freeX = Math.max(1, width - card.width());
        float freeY = Math.max(1, height - card.height());
        float left = Math.clamp((float) (event.x() - grabX), 0, freeX);
        float top = Math.clamp((float) (event.y() - grabY), 0, freeY);

        snappedX = left < SNAP_DISTANCE || left > freeX - SNAP_DISTANCE;
        snappedY = top < SNAP_DISTANCE || top > freeY - SNAP_DISTANCE;
        if (snappedX) {
            left = left < freeX / 2 ? 0 : freeX;
        }
        if (snappedY) {
            top = top < freeY / 2 ? 0 : freeY;
        }
        fx = left / freeX;
        fy = top / freeY;
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging && event.input() == LEFT_BUTTON) {
            dragging = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    /** Saves on close (Done or Esc). Exact corners are stored as the matching preset. */
    @Override
    public void onClose() {
        Position preset = presetFor(fx, fy);
        PcMusicConfig.POSITION.set(preset);
        if (preset == Position.CUSTOM) {
            PcMusicConfig.CUSTOM_X.set((double) fx);
            PcMusicConfig.CUSTOM_Y.set((double) fy);
        }
        PcMusicConfig.SPEC.save();
        minecraft.gui.setScreen(parent);
    }

    private static Position presetFor(float fx, float fy) {
        for (Position position : Position.values()) {
            if (position != Position.CUSTOM && position.x() == fx && position.y() == fy) {
                return position;
            }
        }
        return Position.CUSTOM;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
