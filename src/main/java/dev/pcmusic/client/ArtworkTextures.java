package dev.pcmusic.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.pcmusic.PcMusic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * Turns the raw album art bytes (PNG or JPEG) into GPU textures.
 * <p>
 * Two pre-scaled copies are kept so the art looks clean both in the 24px toast and in the
 * larger player screen without relying on texture filtering. Must be used on the render thread.
 */
public final class ArtworkTextures {
    public static final int SMALL_SIZE = 48;
    public static final int LARGE_SIZE = 128;

    private static final Identifier SMALL_ID = Identifier.fromNamespaceAndPath(PcMusic.MODID, "artwork/small");
    private static final Identifier LARGE_ID = Identifier.fromNamespaceAndPath(PcMusic.MODID, "artwork/large");

    private static byte @Nullable [] currentSource;
    private static boolean loaded;

    private ArtworkTextures() {
    }

    /** Small (toast) texture for {@code artwork}, or {@code null} when there is no usable image. */
    public static @Nullable Identifier small(byte @Nullable [] artwork) {
        return ensure(artwork) ? SMALL_ID : null;
    }

    /** Large (player screen) texture for {@code artwork}, or {@code null} when there is no usable image. */
    public static @Nullable Identifier large(byte @Nullable [] artwork) {
        return ensure(artwork) ? LARGE_ID : null;
    }

    private static boolean ensure(byte @Nullable [] artwork) {
        // The monitor reuses the same array while the track does not change, so identity is enough.
        if (artwork == currentSource) {
            return loaded;
        }
        currentSource = artwork;
        loaded = false;
        if (artwork == null || artwork.length == 0) {
            return false;
        }

        int[] rgba = new int[3];
        ByteBuffer pixels = decode(artwork, rgba);
        if (pixels == null) {
            return false;
        }
        try {
            int width = rgba[0];
            int height = rgba[1];
            register(SMALL_ID, scale(pixels, width, height, SMALL_SIZE));
            register(LARGE_ID, scale(pixels, width, height, LARGE_SIZE));
            loaded = true;
        } catch (RuntimeException e) {
            PcMusic.LOGGER.debug("Could not upload album artwork", e);
        } finally {
            STBImage.stbi_image_free(pixels);
        }
        return loaded;
    }

    private static void register(Identifier id, NativeImage image) {
        // Registering under an existing id closes and replaces the previous texture.
        Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(id::toString, image));
    }

    /** Decodes PNG/JPEG with stb_image (bundled with Minecraft) into tightly packed RGBA. */
    private static @Nullable ByteBuffer decode(byte[] encoded, int[] sizeOut) {
        ByteBuffer input = MemoryUtil.memAlloc(encoded.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            input.put(encoded).flip();
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            IntBuffer channels = stack.mallocInt(1);
            ByteBuffer pixels = STBImage.stbi_load_from_memory(input, w, h, channels, 4);
            if (pixels == null) {
                PcMusic.LOGGER.debug("Unsupported album artwork: {}", STBImage.stbi_failure_reason());
                return null;
            }
            sizeOut[0] = w.get(0);
            sizeOut[1] = h.get(0);
            return pixels;
        } finally {
            MemoryUtil.memFree(input);
        }
    }

    /**
     * Box-filters the centre square of the image down to {@code size}x{@code size}.
     * Cropping to a square matches how Spotify and most players display covers.
     */
    private static NativeImage scale(ByteBuffer pixels, int width, int height, int size) {
        int side = Math.min(width, height);
        int offsetX = (width - side) / 2;
        int offsetY = (height - side) / 2;
        NativeImage image = new NativeImage(size, size, false);
        for (int y = 0; y < size; y++) {
            int y0 = offsetY + y * side / size;
            int y1 = Math.max(y0 + 1, offsetY + (y + 1) * side / size);
            for (int x = 0; x < size; x++) {
                int x0 = offsetX + x * side / size;
                int x1 = Math.max(x0 + 1, offsetX + (x + 1) * side / size);
                long r = 0, g = 0, b = 0, a = 0;
                int count = 0;
                for (int sy = y0; sy < y1; sy++) {
                    int row = sy * width;
                    for (int sx = x0; sx < x1; sx++) {
                        int index = (row + sx) * 4;
                        r += pixels.get(index) & 0xFF;
                        g += pixels.get(index + 1) & 0xFF;
                        b += pixels.get(index + 2) & 0xFF;
                        a += pixels.get(index + 3) & 0xFF;
                        count++;
                    }
                }
                int abgr = (int) (a / count) << 24 | (int) (b / count) << 16 | (int) (g / count) << 8 | (int) (r / count);
                image.setPixelABGR(x, y, abgr);
            }
        }
        return image;
    }
}
