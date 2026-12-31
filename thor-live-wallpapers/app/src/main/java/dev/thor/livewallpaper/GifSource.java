package dev.thor.livewallpaper;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Movie;

import dev.thor.lkd.FrameSource;

import java.io.IOException;

/** Samples a GIF at the playback cap. A zero-duration file is a still and the renderer draws it once. */
final class GifSource implements FrameSource {
    private final Movie movie;
    private final int fps;
    private final int width;
    private final int height;
    private final int frames;
    private final Bitmap bitmap;
    private final Canvas canvas;
    private final int[] pixels;
    private final byte[] rgb;
    private int cached = -1;

    GifSource(byte[] data, int fps) throws IOException {
        movie = Movie.decodeByteArray(data, 0, data.length);
        if (movie == null || movie.width() < 1 || movie.height() < 1) throw new IOException("could not read that gif");
        this.fps = Math.max(1, fps);
        int duration = Math.max(0, movie.duration());
        int nativeW = movie.width();
        int nativeH = movie.height();
        float scale = 1f;
        long budget = 1920L * 1080L;
        if ((long) nativeW * nativeH > budget) {
            scale = (float) Math.sqrt(budget / ((double) nativeW * nativeH));
        }
        width = Math.max(1, Math.round(nativeW * scale));
        height = Math.max(1, Math.round(nativeH * scale));
        frames = duration <= 0 ? 1 : Math.max(1, duration * this.fps / 1000);
        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        canvas = new Canvas(bitmap);
        if (scale != 1f) canvas.scale(scale, scale);
        pixels = new int[width * height];
        rgb = new byte[width * height * 3];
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
        return frames;
    }

    @Override
    public void copyRgb(int frameIndex, byte[] dst, int dstOffset) {
        int index = frames <= 1 ? 0 : Math.floorMod(frameIndex, frames);
        if (cached != index) {
            int duration = Math.max(0, movie.duration());
            int time = frames <= 1 || duration <= 0 ? 0 : index * duration / frames;
            bitmap.eraseColor(Color.BLACK);
            movie.setTime(time);
            movie.draw(canvas, 0, 0);
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            for (int i = 0; i < pixels.length; i++) {
                int p = pixels[i];
                rgb[i * 3] = (byte) ((p >> 16) & 0xFF);
                rgb[i * 3 + 1] = (byte) ((p >> 8) & 0xFF);
                rgb[i * 3 + 2] = (byte) (p & 0xFF);
            }
            cached = index;
        }
        System.arraycopy(rgb, 0, dst, dstOffset, rgb.length);
    }
}
