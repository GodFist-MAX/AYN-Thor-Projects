package dev.crosswave.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

/**
 * A player's symbol with a dark edge in its own shape, so that it stands out from any video. In the Digivice's Time
 * Stranger look it is flat white with nothing behind it, drawn as icons-flat.css does in the menus, and while its view is
 * selected or pressed it is larger, with a white line around that edge. The other looks keep their symbols and discs.
 */
final class FlatIcon extends Drawable {
    static final int DARK = 0xFF070605;
    private static final int[][] FLAT = {
            {R.drawable.ic_play, R.drawable.flat_play}, {R.drawable.ic_pause, R.drawable.flat_pause},
            {R.drawable.ic_prev, R.drawable.flat_prev}, {R.drawable.ic_next, R.drawable.flat_next},
            {R.drawable.ic_rewind, R.drawable.flat_rewind}, {R.drawable.ic_forward, R.drawable.flat_forward},
            {R.drawable.ic_pip, R.drawable.flat_pip}, {R.drawable.ic_cast, R.drawable.flat_cast},
            {R.drawable.ic_music, R.drawable.flat_music}, {R.drawable.ic_friends, R.drawable.flat_friends},
            {R.drawable.ic_home, R.drawable.flat_home},
    };

    /** What a view shows, and what the other looks put behind it. */
    private static final class Usual {
        final Drawable face;
        final int pad;
        int icon;

        Usual(View v) {
            face = v.getBackground();
            pad = v.getPaddingLeft();
        }
    }

    private final Drawable glyph;
    private final boolean flat;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap shape;
    private boolean held;

    private FlatIcon(Drawable glyph, boolean flat) {
        this.glyph = glyph;
        this.flat = flat;
    }

    static boolean on() {
        return "digivice".equals(App.I.store.str("topLayout")) && !"sleuth".equals(App.I.store.str("digiviceSkin"));
    }

    /** The drawing for one of the usual icons in the look that is set. */
    static int of(int icon) {
        if (on()) {
            for (int[] f : FLAT) if (f[0] == icon) return f[1];
        }
        return icon;
    }

    /**
     * Shows one of the usual icons on a view in the look that is set: flat with nothing behind it, or at its usual size on
     * the background and with the padding that the view had at the first call.
     */
    static void put(ImageView v, int icon) {
        Usual u = (Usual) v.getTag(R.drawable.flat_play);
        if (u == null) v.setTag(R.drawable.flat_play, u = new Usual(v));
        u.icon = icon;
        boolean flat = on();
        int pad = flat ? 0 : u.pad;
        v.setBackground(flat ? null : u.face);
        v.setPadding(pad, pad, pad, pad);
        Drawable glyph = v.getContext().getDrawable(of(icon));
        v.setImageDrawable(new FlatIcon(glyph, flat));
        // A view that takes its size from its icon keeps it.
        int size = glyph.getIntrinsicWidth() + 2 * u.pad;
        v.setMinimumWidth(size);
        v.setMinimumHeight(size);
    }

    /** Draws the icons of a view and all in it again, after the look has changed. */
    static void refresh(View v) {
        Usual u = (Usual) v.getTag(R.drawable.flat_play);
        if (u != null) put((ImageView) v, u.icon);
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) refresh(g.getChildAt(i));
    }

    /** A picture's shape in one color, drawn all around the place it goes to, by px away from it. */
    static void outline(Canvas c, Bitmap b, Rect from, RectF to, float by, int color) {
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
        for (int i = 0; i < 24; i++) {
            RectF at = new RectF(to);
            at.offset((float) (by * Math.cos(i * Math.PI / 12)), (float) (by * Math.sin(i * Math.PI / 12)));
            c.drawBitmap(b, from, at, p);
        }
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        // Flat, the rest is room for the edge and the line. Otherwise the edge has the view's padding.
        int side = Math.round(Math.min(b.width(), b.height()) * (!flat ? 1 : held ? .8f : .67f));
        if (side < 1) return;
        if (shape == null || shape.getWidth() != side) {
            shape = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
            glyph.setBounds(0, 0, side, side);
            glyph.draw(new Canvas(shape));
        }
        RectF to = new RectF(0, 0, side, side);
        to.offset(b.exactCenterX() - side / 2f, b.exactCenterY() - side / 2f);
        if (flat && held) outline(c, shape, null, to, side * .1f, Color.WHITE);
        outline(c, shape, null, to, side * .055f, DARK);
        c.drawBitmap(shape, null, to, paint);
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(int[] state) {
        boolean now = false;
        for (int s : state) now |= s == android.R.attr.state_selected || s == android.R.attr.state_pressed;
        if (now == held) return false;
        held = now;
        invalidateSelf();
        return true;
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter f) {
        paint.setColorFilter(f);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
