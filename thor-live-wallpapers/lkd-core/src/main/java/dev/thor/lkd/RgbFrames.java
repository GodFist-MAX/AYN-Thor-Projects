package dev.thor.lkd;

/** In-memory top-down RGB frames, for a still, a GIF sample, or an image sequence. */
public final class RgbFrames implements FrameSource {
    private final int width;
    private final int height;
    private final int frameCount;
    private final byte[] rgb;

    public RgbFrames(int width, int height, int frameCount, byte[] rgb) {
        if (width < 1 || height < 1 || frameCount < 1) throw new IllegalArgumentException("empty frames");
        if (rgb == null || rgb.length < (long) width * height * frameCount * 3) {
            throw new IllegalArgumentException("frame buffer is short");
        }
        this.width = width;
        this.height = height;
        this.frameCount = frameCount;
        this.rgb = rgb;
    }

    public static RgbFrames black() {
        return new RgbFrames(1, 1, 1, new byte[3]);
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
        int n = width * height * 3;
        int index = frameIndex % frameCount;
        if (index < 0) index += frameCount;
        System.arraycopy(rgb, index * n, dst, dstOffset, n);
    }
}
