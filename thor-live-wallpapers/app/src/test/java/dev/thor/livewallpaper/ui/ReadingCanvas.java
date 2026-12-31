package dev.thor.livewallpaper.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Checks everything you have to read at the moment it is drawn: text, dot-matrix text, icons and
 * button caps. It compares the color with the pixels that are really under and right around it, so
 * a plate that is missing, too small or see-through shows up here.
 */
final class ReadingCanvas extends Canvas {
    /** How far around a letter its backing counts, in pixels. */
    private static final int AROUND = 2;

    final Bitmap picture;
    /** What was drawn with too little contrast. */
    final List<String> problems = new ArrayList<>();
    /** Every line of text that was drawn, dot-matrix text excluded. */
    final List<String> texts = new ArrayList<>();
    double lowest = 21;
    int checked;

    private final Map<Integer, Double> luminance = new HashMap<>();

    /** @param behind what the window itself shows through where nothing is drawn */
    ReadingCanvas(int width, int height, int behind) {
        this(filled(width, height, behind));
    }

    private ReadingCanvas(Bitmap picture) {
        super(picture);
        this.picture = picture;
    }

    private static Bitmap filled(int width, int height, int color) {
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        out.eraseColor(color);
        return out;
    }

    @Override
    public void drawText(CharSequence text, int start, int end, float x, float y, Paint paint) {
        text(text.subSequence(start, end).toString(), x, y, paint);
        super.drawText(text, start, end, x, y, paint);
    }

    @Override
    public void drawText(String text, int start, int end, float x, float y, Paint paint) {
        text(text.substring(start, end), x, y, paint);
        super.drawText(text, start, end, x, y, paint);
    }

    @Override
    public void drawText(String text, float x, float y, Paint paint) {
        text(text, x, y, paint);
        super.drawText(text, x, y, paint);
    }

    @Override
    public void drawText(char[] text, int index, int count, float x, float y, Paint paint) {
        text(new String(text, index, count), x, y, paint);
        super.drawText(text, index, count, x, y, paint);
    }

    @Override
    public void drawTextRun(CharSequence text, int start, int end, int contextStart, int contextEnd, float x, float y,
            boolean isRtl, Paint paint) {
        text(text.subSequence(start, end).toString(), x, y, paint);
        super.drawTextRun(text, start, end, contextStart, contextEnd, x, y, isRtl, paint);
    }

    @Override
    public void drawTextRun(char[] text, int index, int count, int contextIndex, int contextCount, float x, float y,
            boolean isRtl, Paint paint) {
        text(new String(text, index, count), x, y, paint);
        super.drawTextRun(text, index, count, contextIndex, contextCount, x, y, isRtl, paint);
    }

    @Override
    public void drawPoints(float[] points, Paint paint) {
        if (points.length > 1) {
            RectF area = new RectF(points[0], points[1], points[0], points[1]);
            for (int i = 0; i + 1 < points.length; i += 2) area.union(points[i], points[i + 1]);
            check("dots", area, paint, Contrast.TEXT, c -> c.drawPoints(points, paint));
        }
        super.drawPoints(points, paint);
    }

    @Override
    public void drawPath(Path path, Paint paint) {
        RectF area = new RectF();
        path.computeBounds(area, true);
        check("icon", area, paint, Contrast.TEXT, c -> c.drawPath(path, paint));
        super.drawPath(path, paint);
    }

    @Override
    public void drawCircle(float cx, float cy, float radius, Paint paint) {
        check("cap", new RectF(cx - radius, cy - radius, cx + radius, cy + radius), paint, Contrast.SHAPE,
                c -> c.drawCircle(cx, cy, radius, paint));
        super.drawCircle(cx, cy, radius, paint);
    }

    private void text(String text, float x, float y, Paint paint) {
        if (text.isBlank()) return;
        texts.add(text);
        if (paint.getAlpha() < 255) problems.add('"' + text + "\" is see-through");
        RectF area = new RectF(x, y + paint.ascent(), x + paint.measureText(text), y + paint.descent());
        check('"' + text + '"', area, paint, Contrast.TEXT, c -> c.drawText(text, x, y, paint));
    }

    /** Glows and gradients are decoration and pass. Anything drawn in a solid color has to be readable. */
    private void check(String what, RectF local, Paint paint, double least, Consumer<Canvas> draw) {
        if (paint.getAlpha() < 255 || paint.getShader() != null) return;
        Matrix matrix = new Matrix();
        getMatrix(matrix);
        RectF area = new RectF(local);
        area.inset(-paint.getStrokeWidth(), -paint.getStrokeWidth());
        matrix.mapRect(area);
        area.inset(-AROUND - 1, -AROUND - 1);
        Rect clip = getClipBounds();
        RectF seen = new RectF(clip);
        matrix.mapRect(seen);
        if (!area.intersect(seen) || !area.intersect(0, 0, picture.getWidth(), picture.getHeight())) return;
        Rect box = new Rect();
        area.round(box);
        if (box.isEmpty()) return;

        int w = box.width();
        int h = box.height();
        int[] behind = new int[w * h];
        picture.getPixels(behind, 0, w, box.left, box.top, w, h);
        int[] shape = new int[w * h];
        Bitmap mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas alone = new Canvas(mask);
        alone.translate(-box.left, -box.top);
        alone.concat(matrix);
        draw.accept(alone);
        mask.getPixels(shape, 0, w, 0, 0, w, h);
        mask.recycle();

        int worst = 0;
        double found = 21;
        for (int i = 0; i < shape.length; i++) {
            if (shape[i] >>> 24 < 128) continue;
            for (int y = Math.max(0, i / w - AROUND); y <= Math.min(h - 1, i / w + AROUND); y++) {
                for (int x = Math.max(0, i % w - AROUND); x <= Math.min(w - 1, i % w + AROUND); x++) {
                    int pixel = behind[y * w + x];
                    if (pixel == worst) continue;
                    double contrast = contrast(paint.getColor(), pixel);
                    if (contrast < found) {
                        found = contrast;
                        worst = pixel;
                    }
                }
            }
        }
        checked++;
        lowest = Math.min(lowest, found);
        if (found < least) {
            problems.add(String.format(Locale.ROOT, "%s in %08X on %08X at %d,%d is %.2f to 1", what, paint.getColor(), worst,
                    box.centerX(), box.centerY(), found));
        }
    }

    private double contrast(int a, int b) {
        double x = luminance.computeIfAbsent(a, Contrast::luminance);
        double y = luminance.computeIfAbsent(b, Contrast::luminance);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }
}
