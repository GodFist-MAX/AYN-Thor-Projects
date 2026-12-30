package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;

/** One line of a list: a picture, two lines of text, and what stands at the end. */
final class Row extends View {
    /** What a tap or a button does with it. */
    interface Use {
        void click();

        /** Null when there is nothing more to choose. */
        default Runnable more() {
            return null;
        }
    }

    private static final int PAD = 14, GAP = 20;
    /** How often the bars move: enough to look alive, without a new picture for every refresh of the screen. */
    private static final int BEAT = 80;

    private final int height;
    private String title = "", sub = "", end = "";
    private Bitmap art;
    private int icon, tag;
    private String tagText;
    /** What plays now, and what can't be played here. */
    private boolean playing, paused, dim;
    private boolean lit;
    private long litAt;
    private Use use;
    private float touchX;
    private boolean cut;
    private final Paint picture = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF frame = new RectF();
    private final Matrix fit = new Matrix();
    private final Runnable beat = this::invalidate;

    Row(Context ctx, int height) {
        super(ctx);
        this.height = height;
        setOnClickListener(v -> {
            Runnable more = use == null ? null : use.more();
            Pad.touched(null);
            if (more != null && touchX > getWidth() - moreWidth()) more.run();
            else if (use != null) use.click();
        });
        setOnLongClickListener(v -> {
            Runnable more = use == null ? null : use.more();
            if (more == null) return false;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            Pad.touched(null);
            more.run();
            return true;
        });
    }

    Row text(String title, String sub, String end) {
        this.title = title == null ? "" : title;
        this.sub = sub == null ? "" : sub;
        this.end = end == null ? "" : end;
        setContentDescription(Texts.join(this.title, this.sub, this.end));
        invalidate();
        return this;
    }

    /** The picture, or an icon on a card while there is none. */
    Row art(Bitmap b, int icon) {
        this.icon = icon;
        if (b != art) {
            art = b;
            picture.setShader(b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        }
        invalidate();
        return this;
    }

    /** A small icon and a word before the second line, like the kind of video. */
    Row tag(int icon, String text) {
        tag = icon;
        tagText = text;
        invalidate();
        return this;
    }

    Row state(boolean playing, boolean paused, boolean dim) {
        this.playing = playing;
        this.paused = paused;
        this.dim = dim;
        invalidate();
        return this;
    }

    Row use(Use u) {
        use = u;
        return this;
    }

    void lit(boolean on) {
        if (lit == on) return;
        lit = on;
        litAt = SystemClock.uptimeMillis();
        invalidate();
    }

    private float moreWidth() {
        return use != null && use.more() != null ? 76 : 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        touchX = e.getX();
        return super.onTouchEvent(e);
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension(MeasureSpec.getSize(wSpec), height);
    }

    @Override
    protected void onDraw(Canvas c) {
        Tone t = Ui.tone();
        float w = getWidth(), h = getHeight();
        if (lit || isPressed()) Ui.round(c, 0, 3, w, h - 3, 22, t.high);
        else if (playing) Ui.round(c, 0, 3, w, h - 3, 22, t.card);
        float size = h - 2 * PAD, x = PAD;
        if (art != null || icon != 0) {
            frame.set(x, PAD, x + size, PAD + size);
            if (art != null) {
                float s = Math.max(size / art.getWidth(), size / art.getHeight());
                fit.setScale(s, s);
                fit.postTranslate(x + (size - art.getWidth() * s) / 2, PAD + (size - art.getHeight() * s) / 2);
                picture.getShader().setLocalMatrix(fit);
                c.drawRoundRect(frame, 14, 14, picture);
                Ui.outline(c, frame.left, frame.top, frame.right, frame.bottom, 14, 2, Tone.EDGE);
            } else {
                Ui.round(c, frame.left, frame.top, frame.right, frame.bottom, 14, lit || playing ? t.panel : t.card);
                Ui.icon(c, icon, frame.centerX(), frame.centerY(), size * 0.5f, Tone.SOFT);
            }
            x += size + GAP;
        } else {
            x += 8;
        }
        float right = w - PAD - moreWidth();
        if (moreWidth() > 0) Ui.icon(c, R.drawable.ic_more, w - 46, h / 2, 36, Tone.SOFT);
        else right -= 8;
        if (!end.isEmpty()) {
            TextPaint p = Type.digits(Type.REGULAR, 26, Tone.SOFT);
            float ew = p.measureText(end);
            c.drawText(end, right - ew, h / 2 - (p.ascent() + p.descent()) / 2, p);
            right -= ew + GAP;
        }
        boolean two = !sub.isEmpty() || tag != 0;
        float titleSize = h >= 100 ? 34 : 31, subSize = h >= 100 ? 28 : 26;
        TextPaint tp = Type.paint(playing ? Type.BOLD : Type.MEDIUM, titleSize, playing ? t.accent : dim ? Tone.SOFT : Tone.TEXT);
        float ty = two ? h / 2 - 7 : h / 2 - (tp.ascent() + tp.descent()) / 2, tx = x;
        if (playing) {
            bars(c, tx, ty - titleSize * 0.7f, titleSize * 0.72f, t.accent);
            tx += titleSize * 0.72f + 14;
        }
        boolean moving = line(c, title, tp, tx, ty, right - tx);
        if (two) {
            TextPaint sp = Type.paint(Type.REGULAR, subSize, Tone.SOFT);
            float sy = h / 2 + subSize + 5, sx = x;
            if (tag != 0) {
                Ui.icon(c, tag, sx + subSize * 0.6f, sy - subSize * 0.36f, subSize * 1.2f, t.accent);
                sx += subSize * 1.2f + 8;
                if (tagText != null) {
                    TextPaint gp = Type.paint(Type.MEDIUM, subSize, t.accent);
                    c.drawText(tagText, sx, sy, gp);
                    sx += gp.measureText(tagText) + (sub.isEmpty() ? 0 : 14);
                }
            }
            moving |= line(c, sub, sp, sx, sy, right - sx);
        }
        if (lit) Ui.ring(c, 0, 3, w, h - 3, 22);
        removeCallbacks(beat);
        if (moving) postInvalidateOnAnimation();
        else if (playing && !paused && Ui.moves()) postDelayed(beat, BEAT);
    }

    /** Text cut to fit. The highlighted row scrolls a longer one through, after a moment. */
    private boolean line(Canvas c, String s, TextPaint p, float x, float y, float room) {
        if (room <= 0 || s.isEmpty()) return false;
        float full = p.measureText(s);
        if (full <= room) {
            c.drawText(s, x, y, p);
            return false;
        }
        if (!lit || !Ui.moves()) {
            CharSequence e = TextUtils.ellipsize(s, p, room, TextUtils.TruncateAt.END);
            c.drawText(e, 0, e.length(), x, y, p);
            return false;
        }
        // Rests for a moment, runs until the text is back at its start, and rests again.
        float turn = full + 80;
        float shift = Math.max(0, (SystemClock.uptimeMillis() - litAt) % (long) (1100 + turn / 0.09f) - 1100) * 0.09f;
        int save = c.save();
        c.clipRect(x, 0, x + room, getHeight());
        c.drawText(s, x - shift, y, p);
        c.drawText(s, x - shift + turn, y, p);
        c.restoreToCount(save);
        return true;
    }

    /** Four bars that move while the song plays and rest while it's paused. */
    private void bars(Canvas c, float x, float y, float size, int color) {
        float bw = size / 6, time = Ui.moves() ? SystemClock.uptimeMillis() / 1000f : 0.4f;
        for (int i = 0; i < 4; i++) {
            float v = paused ? 0.34f : 0.3f + 0.7f * (float) Math.abs(Math.sin(time * (2.3 + i * 0.7) + i * 1.9));
            float bx = x + i * (bw * 1.7f), bh = Math.max(bw, size * v);
            Ui.round(c, bx, y + size - bh, bx + bw, y + size, bw / 2, color);
        }
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Button.class.getName();
    }
}
