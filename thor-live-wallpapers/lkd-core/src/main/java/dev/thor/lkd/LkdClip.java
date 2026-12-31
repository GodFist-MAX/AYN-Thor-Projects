package dev.thor.lkd;

/**
 * One decoded .lkd clip. Pixels are top-down RGB, 3 bytes per pixel, frames packed in order.
 * The file has no timing field. {@link #DEFAULT_FPS} is the rate the old clips were shown at,
 * about one frame every 60 ms.
 */
public final class LkdClip implements FrameSource {
    public static final int DEFAULT_FPS = 16;

    public final int version;
    public final int unknown;
    public final int category;
    public final int width;
    public final int height;
    public final int frameCount;
    /** {@code frameCount * width * height * 3} bytes, top-down RGB. */
    public final byte[] rgb;

    public LkdClip(int version, int unknown, int category, int width, int height, int frameCount, byte[] rgb) {
        this.version = version;
        this.unknown = unknown;
        this.category = category;
        this.width = width;
        this.height = height;
        this.frameCount = frameCount;
        this.rgb = rgb;
    }

    public boolean isStill() {
        return frameCount <= 1;
    }

    public int frameBytes() {
        return width * height * 3;
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public int frameCount() {
        return frameCount;
    }

    @Override
    public void copyRgb(int frameIndex, byte[] dst, int dstOffset) {
        int n = frameBytes();
        int index = frameIndex % frameCount;
        if (index < 0) index += frameCount;
        System.arraycopy(rgb, index * n, dst, dstOffset, n);
    }
}
