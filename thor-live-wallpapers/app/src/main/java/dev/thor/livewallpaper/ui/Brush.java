package dev.thor.livewallpaper.ui;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Filmstrip;

import java.util.HashMap;
import java.util.Map;

/** The shapes every part of the picker is drawn with. One per window, main thread only. */
final class Brush {
    static final Typeface HEAVY = Typeface.create(Typeface.create("sans-serif-condensed", Typeface.NORMAL), 700, false);
    static final Typeface PLAIN = Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), 500, false);

    private static final int LAP_GAP = 24;
    private static final int DOTS_PER_SECOND = 24;
    private static final long HOLD_NS = 1_500_000_000L;
    private static final long ARRIVE_NS = 420_000_000L;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint unlit = new Paint();
    private final TextPaint type = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Map<String, DotText> dots = new HashMap<>();
    private final RectF box = new RectF();
    private final RectF screen = new RectF();
    private final Path head = new Path();
    private int unlitPitch;

    Brush() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

    // Surfaces

    void fill(Canvas canvas, RectF area, float radius, int color) {
        fill.setColor(color);
        canvas.drawRoundRect(area, radius, radius, fill);
    }

    void outline(Canvas canvas, RectF area, float radius, float width, int color) {
        line.setColor(color);
        line.setStrokeWidth(width);
        box.set(area);
        box.inset(width / 2f, width / 2f);
        canvas.drawRoundRect(box, radius - width / 2f, radius - width / 2f, line);
    }

    /** An opaque plate for text. */
    void plate(Canvas canvas, RectF area, float radius, float u, int color, int edge) {
        fill(canvas, area, radius, color);
        outline(canvas, area, radius, 2f * u, edge);
    }

    /** Black glass with the faint grid of a display that is off. */
    void glass(Canvas canvas, RectF area, float radius, float u) {
        fill(canvas, area, radius, Oel.GLASS);
        canvas.drawRoundRect(area, radius, radius, unlit(Math.max(4, Math.round(8f * u))));
    }

    /**
     * The focus ring: a white line between dark ones, with light around it. It has its own light
     * and dark, so it stands out whatever is next to it.
     */
    void ring(Canvas canvas, RectF plate, float radius, float u, float amount) {
        if (amount <= 0f) return;
        box.set(plate);
        box.inset(-7f * u, -7f * u);
        line.setStrokeWidth(6f * u);
        line.setColor(Oel.fade(Oel.CYAN, amount));
        line.setShadowLayer(18f * u, 0, 0, Oel.fade(Oel.CYAN, amount));
        canvas.drawRoundRect(box, radius + 7f * u, radius + 7f * u, line);
        line.clearShadowLayer();
        line.setStrokeWidth(12f * u);
        line.setColor(Oel.fade(Oel.VOID, amount));
        canvas.drawRoundRect(box, radius + 7f * u, radius + 7f * u, line);
        line.setStrokeWidth(6f * u);
        line.setColor(Oel.fade(Oel.INK, amount));
        canvas.drawRoundRect(box, radius + 7f * u, radius + 7f * u, line);
    }

    /** A line of light, brightest in the middle. */
    void neon(Canvas canvas, float x0, float x1, float y, float width, int color) {
        line.setStrokeWidth(width);
        line.setColor(color);
        line.setShadowLayer(width * 4f, 0, 0, color);
        canvas.drawLine(x0, y, x1, y, line);
        line.clearShadowLayer();
        line.setStrokeWidth(width * 0.45f);
        line.setColor(Oel.INK);
        canvas.drawLine(x0, y, x1, y, line);
    }

    // Text

    float measure(String text, float size, Typeface face) {
        type.setTypeface(face);
        type.setTextSize(size);
        return type.measureText(text);
    }

    /** Draws one line and cuts it with an ellipsis if it is too long. Returns the width it took. */
    float text(Canvas canvas, String text, float x, float baseline, float maxWidth, float size, Typeface face, int color) {
        type.setTypeface(face);
        type.setTextSize(size);
        type.setColor(color);
        float width = type.measureText(text);
        if (width > maxWidth) {
            text = TextUtils.ellipsize(text, type, Math.max(0, maxWidth), TextUtils.TruncateAt.END).toString();
            width = type.measureText(text);
        }
        canvas.drawText(text, x, baseline, type);
        return width;
    }

    void textCentered(Canvas canvas, String text, float cx, float cy, float maxWidth, float size, Typeface face, int color) {
        float width = Math.min(maxWidth, measure(text, size, face));
        text(canvas, text, cx - width / 2f, middle(cy, size, face), maxWidth, size, face, color);
    }

    /** The baseline that centers capital letters on cy. */
    float middle(float cy, float size, Typeface face) {
        type.setTypeface(face);
        type.setTextSize(size);
        Paint.FontMetrics m = type.getFontMetrics();
        return cy - (m.ascent + m.descent) / 2f - size * 0.02f;
    }

    /**
     * Dot-matrix text with its glow. The text must pass {@link DotText#covers}. The glow is blue
     * because light in the text's own color would fill the gaps between the dots.
     */
    void dots(Canvas canvas, String text, float x, float y, float pitch, int color) {
        DotText made = dotText(text);
        dot.setColor(Oel.fade(Oel.BLUE, 0.16f));
        made.drawGlow(canvas, x, y, pitch, dot);
        dot.setColor(color);
        made.draw(canvas, x, y, pitch, dot);
    }

    /**
     * One line on a glass display. Dots when the text allows it, moving along by whole dots when it
     * is too long. Text the dots do not have, such as Japanese, uses a normal bold font.
     *
     * @param shownNs how long this text has been up
     */
    void display(Canvas canvas, String text, float x, float cy, float width, float pitch, int color, long shownNs) {
        if (!DotText.covers(text)) {
            float size = pitch * 8.4f;
            text(canvas, text, x, middle(cy, size, HEAVY), width, size, HEAVY, color);
            return;
        }
        float y = cy - DotText.height(pitch) / 2f;
        boolean over = runsOver(text, width, pitch);
        if (!over && !arriving(shownNs)) {
            dots(canvas, text, x, y, pitch, color);
            return;
        }
        int columns = dotText(text).columns;
        float seen = over ? width : columns * pitch;
        if (arriving(shownNs)) seen = Math.round(seen / pitch * shownNs / ARRIVE_NS) * pitch;
        if (seen <= 0f) return;
        canvas.save();
        canvas.clipRect(x - pitch, y - pitch * 2f, x + seen + pitch, y + DotText.height(pitch) + pitch * 2f);
        if (over) {
            int lap = columns + LAP_GAP;
            long moved = Math.max(0, shownNs - HOLD_NS) * DOTS_PER_SECOND / 1_000_000_000L;
            float start = x - (moved % lap) * pitch;
            dots(canvas, text, start, y, pitch, color);
            dots(canvas, text, start + lap * pitch, y, pitch, color);
        } else {
            dots(canvas, text, x, y, pitch, color);
        }
        canvas.restore();
    }

    /** The largest dots that fit the text on one line, between two sizes. At the smallest it may still run over. */
    float pitch(String text, float width, float min, float max) {
        if (!DotText.covers(text)) return max;
        return Math.max(min, Math.min(max, width / Math.max(1, dotText(text).columns)));
    }

    /** True if {@link #display} has to move this text to show all of it. */
    boolean runsOver(String text, float width, float pitch) {
        return DotText.covers(text) && dotText(text).width(pitch) > width + 0.5f;
    }

    /** New text on a display lights up from the left, unless animations are turned off in Android. */
    static boolean arriving(long shownNs) {
        return shownNs < ARRIVE_NS && ValueAnimator.areAnimatorsEnabled();
    }

    DotText dotText(String text) {
        if (dots.size() > 64) dots.clear();
        return dots.computeIfAbsent(text, DotText::of);
    }

    // Buttons and icons

    /** A round button cap with its letter. It is white, or dark on a lit button. */
    void cap(Canvas canvas, float cx, float cy, float radius, String letter, boolean onLit) {
        fill.setColor(onLit ? Oel.NIGHT : Oel.INK);
        canvas.drawCircle(cx, cy, radius, fill);
        textCentered(canvas, letter, cx, cy, radius * 2f, radius * 1.25f, HEAVY, onLit ? Oel.INK : Oel.NIGHT);
    }

    float pillWidth(String name, float height) {
        return measure(name, height * 0.62f, HEAVY) + height * 0.8f;
    }

    /** A wide cap for L1, R1 and START. */
    void pill(Canvas canvas, float x, float cy, float height, String name) {
        float width = pillWidth(name, height);
        box.set(x, cy - height / 2f, x + width, cy + height / 2f);
        fill.setColor(Oel.INK);
        canvas.drawRoundRect(box, height * 0.34f, height * 0.34f, fill);
        textCentered(canvas, name, x + width / 2f, cy, width, height * 0.62f, HEAVY, Oel.NIGHT);
    }

    void icon(Canvas canvas, Icon icon, float cx, float cy, float size, int color) {
        line.setColor(color);
        line.setStrokeWidth(2f);
        canvas.save();
        canvas.translate(cx - size / 2f, cy - size / 2f);
        canvas.scale(size / 24f, size / 24f);
        canvas.drawPath(icon.path, line);
        canvas.restore();
    }

    /** A left or right arrow head. */
    void arrow(Canvas canvas, float cx, float cy, float size, boolean right, int color) {
        float d = right ? size / 2f : -size / 2f;
        line.setColor(color);
        line.setStrokeWidth(size * 0.22f);
        head.rewind();
        head.moveTo(cx - d / 2f, cy - size / 2f);
        head.lineTo(cx + d / 2f, cy);
        head.lineTo(cx - d / 2f, cy + size / 2f);
        canvas.drawPath(head, line);
    }

    /** The two screens as a small sign, with the chosen ones filled. */
    void thorSign(Canvas canvas, float x, float y, float height, Target target, int color) {
        float top = height * 0.5f;
        float bottom = height * 0.4f;
        float width = top * 1.7f;
        float lower = bottom * 1.2f;
        line.setColor(color);
        line.setStrokeWidth(height * 0.08f);
        fill.setColor(color);
        box.set(x, y, x + width, y + top);
        canvas.drawRoundRect(box, height * 0.06f, height * 0.06f, target == Target.BOTTOM ? line : fill);
        box.set(x + (width - lower) / 2f, y + height - bottom, x + (width + lower) / 2f, y + height);
        canvas.drawRoundRect(box, height * 0.06f, height * 0.06f, target == Target.TOP ? line : fill);
    }

    static float thorSignWidth(float height) {
        return height * 0.5f * 1.7f;
    }

    // Pictures

    /** Draws a strip the way {@link dev.thor.lkd.LkdRenderer} would on a screen of this shape. */
    void picture(Canvas canvas, Filmstrip strip, RectF area, Fit.Crop crop, Fit.Scale scale, long elapsedNs, int fps) {
        Bitmap frame = strip.frame(elapsedNs, fps);
        placed(strip.width, strip.height, area, crop, scale, box);
        canvas.save();
        canvas.clipRect(area);
        image.setAlpha(255);
        canvas.drawBitmap(frame, null, box, image);
        canvas.restore();
    }

    /** Where a whole picture lands on an area. In a span, or when it is cropped, that is larger than the area. */
    static void placed(int srcW, int srcH, RectF area, Fit.Crop crop, Fit.Scale scale, RectF out) {
        Fit.Quad q = Fit.place(srcW, srcH, Math.max(1, Math.round(area.width())), Math.max(1, Math.round(area.height())), crop, scale);
        float left = area.left + (q.left + 1f) / 2f * area.width();
        float right = area.left + (q.right + 1f) / 2f * area.width();
        float top = area.top + (1f - q.top) / 2f * area.height();
        float bottom = area.top + (1f - q.bottom) / 2f * area.height();
        float perU = (right - left) / (q.u1 - q.u0);
        float perV = (bottom - top) / (q.v1 - q.v0);
        out.set(left - q.u0 * perU, top - q.v0 * perV, left + (1f - q.u0) * perU, top + (1f - q.v0) * perV);
    }

    /** The picture's own light, stretched over an area. */
    void spill(Canvas canvas, Bitmap glow, RectF area, float alpha) {
        image.setAlpha(Math.round(alpha * 255f));
        canvas.drawBitmap(glow, null, area, image);
        image.setAlpha(255);
    }

    /**
     * One of the Thor's screens in miniature, showing what the real one shows.
     * An empty screen keeps the grid of a display that is off.
     */
    void miniScreen(Canvas canvas, RectF area, float u, Deck.Show show, Filmstrip strip, long elapsedNs, int fps, boolean chosen) {
        float radius = 5f * u;
        screen.set(area);
        glass(canvas, screen, radius, u);
        if (show.item() != null && strip != null) picture(canvas, strip, screen, show.crop(), show.scale(), elapsedNs, fps);
        outline(canvas, screen, radius, (chosen ? 4f : 2f) * u, chosen ? Oel.INK : Oel.EDGE);
    }

    private Paint unlit(int pitch) {
        if (unlitPitch != pitch) {
            unlitPitch = pitch;
            Bitmap tile = Bitmap.createBitmap(pitch, pitch, Bitmap.Config.ARGB_8888);
            fill.setColor(Oel.UNLIT);
            new Canvas(tile).drawCircle(pitch / 2f, pitch / 2f, pitch * 0.24f, fill);
            unlit.setShader(new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        }
        return unlit;
    }
}
