package dev.thor.livewallpaper;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import dev.thor.lkd.FrameSource;

import java.io.File;
import java.util.Locale;

/** Image sequence or a one-picture still. Frames are decoded one at a time and scaled with nearest-neighbor. */
final class SequenceSource implements FrameSource {
    private final File[] files;
    private final int width;
    private final int height;
    private byte[] rgb = new byte[0];
    private int cached = -1;

    SequenceSource(File root, int count, int width, int height) {
        int n = Math.max(1, count);
        files = new File[n];
        for (int i = 0; i < n; i++) files[i] = new File(root, String.format(Locale.US, "frame-%03d.png", i));
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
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
        return files.length;
    }

    @Override
    public void copyRgb(int frameIndex, byte[] dst, int dstOffset) {
        int index = Math.floorMod(frameIndex, files.length);
        if (cached != index) {
            rgb = new byte[width * height * 3];
            Bitmap bitmap = BitmapFactory.decodeFile(files[index].getAbsolutePath());
            if (bitmap != null) {
                Bitmap fitted = bitmap;
                if (bitmap.getWidth() != width || bitmap.getHeight() != height) {
                    fitted = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(fitted);
                    Paint paint = new Paint();
                    paint.setFilterBitmap(false);
                    canvas.drawBitmap(bitmap, null, new Rect(0, 0, width, height), paint);
                    bitmap.recycle();
                }
                int[] pixels = new int[width * height];
                fitted.getPixels(pixels, 0, width, 0, 0, width, height);
                for (int i = 0; i < pixels.length; i++) {
                    int p = pixels[i];
                    rgb[i * 3] = (byte) ((p >> 16) & 0xFF);
                    rgb[i * 3 + 1] = (byte) ((p >> 8) & 0xFF);
                    rgb[i * 3 + 2] = (byte) (p & 0xFF);
                }
                if (fitted != bitmap) fitted.recycle();
                else bitmap.recycle();
            }
            cached = index;
        }
        System.arraycopy(rgb, 0, dst, dstOffset, rgb.length);
    }
}
