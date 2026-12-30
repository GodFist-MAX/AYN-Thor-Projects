package dev.crossbeat.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared drawing and small view helpers. Sizes are design pixels: the deck is 1240 by 1080 of them. */
final class Ui {
    static final Interpolator EASE = new PathInterpolator(0.2f, 0, 0, 1);
    private static final SparseArray<Drawable> ICONS = new SparseArray<>();
    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG), STROKE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF R = new RectF();

    static {
        STROKE.setStyle(Paint.Style.STROKE);
    }

    private Ui() {}

    /** Whether things may move on their own: not when the user turned Android's animations off. */
    static boolean moves() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    /** How often the position of the song is drawn. */
    static int beat() {
        return moves() ? 250 : 1000;
    }

    static Tone tone() {
        return App.get.look.tone;
    }

    static void round(Canvas c, float l, float t, float r, float b, float radius, int color) {
        FILL.setColor(color);
        c.drawRoundRect(l, t, r, b, radius, radius, FILL);
    }

    static void circle(Canvas c, float x, float y, float radius, int color) {
        FILL.setColor(color);
        c.drawCircle(x, y, radius, FILL);
    }

    static void outline(Canvas c, float l, float t, float r, float b, float radius, float width, int color) {
        STROKE.setColor(color);
        STROKE.setStrokeWidth(width);
        float h = width / 2;
        R.set(l + h, t + h, r - h, b - h);
        c.drawRoundRect(R, Math.max(0, radius - h), Math.max(0, radius - h), STROKE);
    }

    /** The controller's highlight: a white ring with a dark line inside it, so it shows on any color. */
    static void ring(Canvas c, float l, float t, float r, float b, float radius) {
        outline(c, l + 5, t + 5, r - 5, b - 5, radius - 5, 4, Tone.INK);
        outline(c, l, t, r, b, radius, 5, 0xFFFFFFFF);
    }

    /** An icon centered on a point. */
    static void icon(Canvas c, int res, float x, float y, float size, int color) {
        Drawable d = ICONS.get(res);
        if (d == null) {
            d = App.get.getDrawable(res).mutate();
            ICONS.put(res, d);
        }
        int h = Math.round(size / 2), cx = Math.round(x), cy = Math.round(y);
        d.setTint(color);
        d.setBounds(cx - h, cy - h, cx + h, cy + h);
        d.draw(c);
    }

    static TextView text(Context ctx, CharSequence s, int weight, float size, int color) {
        TextView v = new TextView(ctx);
        Type.set(v, weight, size, color);
        v.setText(s);
        return v;
    }

    /** Text that wraps, with comfortable line spacing. */
    static TextView body(Context ctx, CharSequence s, float size, int color) {
        TextView v = text(ctx, s, Type.REGULAR, size, color);
        v.setLineSpacing(0, 1.18f);
        return v;
    }

    static LinearLayout column(Context ctx) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context ctx) {
        LinearLayout l = new LinearLayout(ctx);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams line(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    /** A line item that takes the space its siblings leave. */
    static LinearLayout.LayoutParams stretch(int h) {
        return new LinearLayout.LayoutParams(0, h, 1);
    }

    static FrameLayout.LayoutParams at(int x, int y, int w, int h) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h);
        p.leftMargin = x;
        p.topMargin = y;
        return p;
    }

    /** So many of Android's dp in design pixels, for what someone else gives a size in them. */
    static float dp(View in, float dp) {
        View v = in;
        while (v.getParent() instanceof View && !(v.getParent() instanceof Stage)) v = (View) v.getParent();
        return dp * in.getResources().getDisplayMetrics().density / v.getScaleY();
    }

    static void show(View v, boolean on) {
        int want = on ? View.VISIBLE : View.GONE;
        if (v.getVisibility() != want) v.setVisibility(want);
    }

    /** Redraws a whole view tree, after the tone changed. */
    static void repaint(View v) {
        v.invalidate();
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) repaint(g.getChildAt(i));
    }
}
