package dev.thorfiles.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;

/**
 * One line of a list or a form: an icon or a picture, a name, a second line, and something at its end. A long name
 * takes two lines. A list binds the same row again and again, so nothing here is made anew while it scrolls.
 */
public class Row extends Drawn {
    private static final Paint PICTURE = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private final Words title, note, end;
    private final Matrix matrix = new Matrix();
    private final RectF box = new RectF();
    private final Rect hit = new Rect();
    private Icon icon, endIcon;
    private int iconColor, noteColor;
    private Bitmap picture;
    private BitmapShader shader;
    private boolean solid, marked, compact;
    private int iconSize = 40;
    private double part = -2;
    private Runnable onIcon;
    private boolean downOnIcon;

    protected Row(Kit k) {
        super(k, 10);
        title = new Words(Type.BODY.paint(k.context, 0), 2, true);
        note = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        end = new Words(Type.NOTE.paint(k.context, 0), 2, false);
    }

    public Row title(CharSequence s) {
        title.set(s);
        setContentDescription(s);
        changed();
        return this;
    }

    public Row note(CharSequence s) {
        note.set(s);
        changed();
        return this;
    }

    /** Another ink for the second line, such as {@link Look#warn}. 0 for the usual one. */
    public Row noteInk(int color) {
        noteColor = color;
        invalidate();
        return this;
    }

    /** A short text at the end, such as a size. */
    public Row end(CharSequence s) {
        end.set(s);
        changed();
        return this;
    }

    public Row endIcon(Icon i) {
        endIcon = i;
        changed();
        return this;
    }

    /** An icon on a soft fill of its own color, or none with null. */
    public Row icon(Icon i, int color) {
        icon = i;
        iconColor = color;
        solid = false;
        picture(null);
        return this;
    }

    public Row icon(Icon i) {
        return icon(i, look.text);
    }

    /** A large icon without anything behind it, as folders have. */
    public Row solidIcon(Icon i, int color) {
        icon(i, color);
        solid = true;
        return this;
    }

    /** A picture in place of the icon. Null shows the icon again. */
    public Row picture(Bitmap b) {
        if (picture != b) {
            picture = b;
            shader = b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
        changed();
        return this;
    }

    public Row marked(boolean b) {
        if (marked != b) {
            marked = b;
            setSelected(b);
            invalidate();
        }
        return this;
    }

    public boolean isMarked() {
        return marked;
    }

    /** A thin bar under the second line, from 0 to 1. Less than 0 for none. */
    public Row part(double p) {
        part = p < 0 ? -2 : Math.min(1, p);
        changed();
        return this;
    }

    /** Less high, for long lists. */
    public Row compact(boolean b) {
        compact = b;
        return iconSize(b ? 32 : 40);
    }

    /** How large the icon or the picture is, in dp. */
    public Row iconSize(int dp) {
        iconSize = dp;
        changed();
        return this;
    }

    public Row run(Runnable r) {
        setOnClickListener(v -> r.run());
        return this;
    }

    public Row hold(Runnable r) {
        setOnLongClickListener(v -> {
            r.run();
            return true;
        });
        return this;
    }

    /** What a tap on the icon does. In lists of files it marks the file. */
    public Row onIcon(Runnable r) {
        onIcon = r;
        return this;
    }

    /** Whether the finger came down on the icon, and a tap there means something else. */
    boolean downOnIcon() {
        return onIcon != null && downOnIcon;
    }

    public Row enabled(boolean b) {
        setEnabled(b);
        setClickable(b);
        invalidate();
        return this;
    }

    protected final void changed() {
        if (!(getLayoutParams() instanceof Lines.Slot)) requestLayout();
        invalidate();
    }

    /** The height of a row in a list, with room for a name of two lines. */
    public static int height(Kit k, boolean compact) {
        float title = Type.BODY.size(k.context), note = Type.NOTE.size(k.context);
        return Math.round(compact ? Math.max(k.dp(44), title * 2.45f + k.dp(4)) : Math.max(k.dp(56), title * 2.45f + note * 1.3f + k.dp(6)));
    }

    // What a subclass shows at the end.

    /** The room that it needs at the right, or 0. */
    protected int endWidth(int width) {
        return 0;
    }

    protected void drawEnd(Canvas c, int left, int right, int height) {
    }

    /** The room that it needs below the texts, over the full width. */
    protected int below() {
        return 0;
    }

    protected void drawBelow(Canvas c, int left, int right, int top) {
    }

    private int iconBox() {
        return icon == null && picture == null ? 0 : k.dp(iconSize);
    }

    private int textLeft() {
        int box = iconBox();
        return k.dp(12) + (box == 0 ? k.dp(2) : box + k.dp(12));
    }

    private int textRight(int width) {
        int right = width - k.dp(14), own = endWidth(width);
        if (own > 0) right -= own + k.dp(12);
        if (endIcon != null) right -= k.dp(20) + k.dp(8);
        if (!end.isEmpty()) {
            end.fit(Math.max(k.dp(40), (int) (width * 0.36f)));
            right -= (int) Math.ceil(end.width()) + k.dp(12);
        }
        return right;
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? k.dp(320) : MeasureSpec.getSize(w);
        boolean fixed = MeasureSpec.getMode(h) == MeasureSpec.EXACTLY;
        title.most(fixed ? 2 : 6);
        note.most(fixed ? 1 : 12);
        if (fixed) {
            setMeasuredDimension(width, MeasureSpec.getSize(h));
            return;
        }
        int room = textRight(width) - textLeft();
        title.fit(room);
        note.fit(room);
        int texts = (int) Math.ceil(title.height() + note.height()) + (part >= 0 ? k.dp(11) : 0);
        int height = Math.max(k.dp(compact ? 44 : 54), Math.max(texts, (int) end.height()) + k.dp(18)) + below();
        setMeasuredDimension(width, resolveSize(height, h));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight() - below(), side = k.dp(4);
        boolean usable = isEnabled();
        if (isPressed()) box(c, side, k.dp(1), w - side, getHeight() - k.dp(1), radius(), look.press);
        else if (marked) box(c, side, k.dp(1), w - side, getHeight() - k.dp(1), radius(), k.mark());
        else drawGlow(c, side, k.dp(1), w - side, getHeight() - k.dp(1));

        int left = textLeft(), right = textRight(w), ib = iconBox();
        if (ib > 0) drawIcon(c, k.dp(12), (h - ib) / 2, ib);

        int room = Math.max(1, right - left);
        title.fit(room);
        // A name of two lines and its second line have to share the height of a normal row.
        note.fit(room);
        float bar = part >= 0 ? k.dp(11) : 0;
        float all = title.height() + note.height() + bar, y = (h - all) / 2;
        title.draw(c, left, y, usable ? look.text : look.dim);
        y += title.height();
        note.draw(c, left, y, noteColor != 0 ? noteColor : look.dim);
        y += note.height();
        if (part >= 0) {
            float t = y + k.dp(5), b = t + k.dp(4);
            box(c, left, t, right, b, k.dp(2), look.press);
            box(c, left, t, left + Math.max(k.dp(4), (float) ((right - left) * part)), b, k.dp(2), part > 0.92 ? look.bad : k.accent);
        }

        int x = w - k.dp(14), own = endWidth(w);
        if (own > 0) {
            drawEnd(c, x - own, x, h);
            x -= own + k.dp(12);
        }
        if (endIcon != null) {
            endIcon.draw(c, x - k.dp(20), (h - k.dp(20)) / 2f, k.dp(20), look.dim);
            x -= k.dp(28);
        }
        if (!end.isEmpty()) end.draw(c, x - end.width(), (h - end.height()) / 2, end.width(), false, look.dim);
        if (below() > 0) drawBelow(c, left, w - k.dp(14), h);
    }

    private void drawIcon(Canvas c, float l, float t, int size) {
        float r = k.dp(10);
        if (marked && onIcon != null) {
            box(c, l, t, l + size, t + size, r, k.accent);
            float s = size * 0.62f;
            Icons.CHECK.draw(c, l + (size - s) / 2, t + (size - s) / 2, s, look.on(k.accent));
            return;
        }
        if (picture != null) {
            float scale = Math.max((float) size / picture.getWidth(), (float) size / picture.getHeight());
            matrix.setScale(scale, scale);
            matrix.postTranslate(l + (size - picture.getWidth() * scale) / 2, t + (size - picture.getHeight() * scale) / 2);
            shader.setLocalMatrix(matrix);
            PICTURE.setShader(shader);
            box.set(l, t, l + size, t + size);
            c.drawRoundRect(box, r, r, PICTURE);
            PICTURE.setShader(null);
            return;
        }
        int color = isEnabled() ? iconColor : look.dim;
        if (solid) {
            float s = size * 0.9f;
            icon.draw(c, l + (size - s) / 2, t + (size - s) / 2, s, color);
            return;
        }
        box(c, l, t, l + size, t + size, r, look.tint(color));
        float s = size * 0.58f;
        icon.draw(c, l + (size - s) / 2, t + (size - s) / 2, s, look.onTint(color));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (onIcon != null && iconBox() > 0) {
            hit.set(0, 0, k.dp(12) + iconBox() + k.dp(6), getHeight());
            boolean on = hit.contains((int) e.getX(), (int) e.getY());
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) downOnIcon = on;
            if (e.getActionMasked() == MotionEvent.ACTION_UP && downOnIcon && on && isPressed()) {
                setPressed(false);
                cancelLongPress();
                onIcon.run();
                return true;
            }
        }
        return super.onTouchEvent(e);
    }
}
