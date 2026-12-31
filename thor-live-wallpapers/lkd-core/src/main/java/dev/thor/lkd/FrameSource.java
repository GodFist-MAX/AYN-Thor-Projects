package dev.thor.lkd;

/** Top-down RGB frames a renderer can draw. An .lkd clip and an imported sequence both use this. */
public interface FrameSource {
    int width();

    int height();

    int frameCount();

    /** Copy one frame as tightly packed top-down RGB into {@code dst} at {@code dstOffset}. */
    void copyRgb(int frameIndex, byte[] dst, int dstOffset);
}
