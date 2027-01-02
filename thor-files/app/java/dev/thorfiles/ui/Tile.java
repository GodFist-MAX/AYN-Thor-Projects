package dev.thorfiles.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;

/** One cell of a grid: a picture or an icon, with a name below it. Like a {@link Row}, it is bound again and again. */
public final class Tile extends Drawn {
    private static final Paint PICTURE = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private final Words title, note, badge;
    private final Matrix matrix = new Matrix();
    private final RectF box = new RectF();
    private Icon icon;
    private int iconColor;
    private Bitmap picture;
    private BitmapShader shader;
    private boolean solid, marked, marking, whole;
    private Runnable onMark;
    private boolean downOnMark;

    Tile(Kit k) {
        super(k, 12);
        title = new Words(Type.NOTE.paint(k.context, 0), 2, true);
        note = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        badge = new Words(Type.NOTE.paint(k.context, 0), 1, false);
    }

    /** Null for a grid of pictures without names. */
    public Tile title(CharSequence s) {
        title.set(s);
        setContentDescription(s);
        return changed();
    }

    public Tile note(CharSequence s) {
        note.set(s);
        return changed();
    }

    /** A few characters in the corner of the picture, such as "12:34" on a video. */
    public Tile badge(CharSequence s) {
        badge.set(s);
        return changed();
    }

    public Tile icon(Icon i, int color) {
        icon = i;
        iconColor = color;
        solid = false;
        return picture(null);
    }

    /** A large icon without anything behind it, as folders have. */
    public Tile solidIcon(Icon i, int color) {
        icon(i, color);
        solid = true;
        return this;
    }

    /** A picture that fills the tile, in place of the icon. Null shows the icon again. */
    public Tile picture(Bitmap b) {
        if (picture != b) {
            picture = b;
            shader = b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
        return changed();
    }

    /** Shows the whole picture with room around it, as app icons and covers need it. */
    public Tile whole(boolean b) {
        whole = b;
        return changed();
    }

    public Tile marked(boolean b) {
        if (marked != b) setSelected(b);
        marked = b;
        return changed();
    }

    public boolean isMarked() {
        return marked;
    }

    /** Shows a circle for marking in the corner, also while it isn't marked. */
    public Tile marking(boolean b) {
        marking = b;
        return changed();
    }

    /** What a tap on that circle does. */
    public Tile onMark(Runnable r) {
        onMark = r;
        return this;
    }

    boolean downOnMark() {
        return downOnMark;
    }

    private Tile changed() {
        if (!(getLayoutParams() instanceof Lines.Slot)) requestLayout();
        invalidate();
        return this;
    }

    /** The height of a cell of this width, with room for a name of two lines, and for a second line if there is one. */
    public static int height(Kit k, int width, boolean names, boolean notes) {
        double line = Type.NOTE.size(k.context) * 1.24;
        return width - k.dp(4) + (names ? (int) Math.ceil(line * 2) + k.dp(8) : 0) + (notes ? (int) Math.ceil(line) : 0);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? k.dp(120) : MeasureSpec.getSize(w);
        setMeasuredDimension(width, resolveSize(height(k, width, !title.isEmpty(), !note.isEmpty()), h));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight(), out = k.dp(2), in = k.dp(6);
        if (isPressed()) box(c, out, out, w - out, h - out, radius(), look.press);
        else if (marked) box(c, out, out, w - out, h - out, radius(), k.mark());
        else drawGlow(c, out, out, w - out, h - out);

        int room = Math.max(1, w - 2 * in - k.dp(4));
        title.fit(room);
        note.fit(room);
        float l = in, t = in, r = w - in, b = Math.min(h - in, t + (w - 2 * in));
        drawPicture(c, l, t, r, b);
        if (!badge.isEmpty()) drawBadge(c, r - k.dp(5), b - k.dp(5), (int) (r - l) - k.dp(10));
        if (marked || marking) drawMark(c, l + k.dp(6), t + k.dp(6));
        float y = b + k.dp(3);
        title.draw(c, in + k.dp(2), y, room, true, look.text);
        y += title.height();
        note.draw(c, in + k.dp(2), y, room, true, look.dim);
    }

    private void drawPicture(Canvas c, float l, float t, float r, float b) {
        float radius = k.dp(9), width = r - l, height = b - t;
        if (picture != null) {
            if (whole) box(c, l, t, r, b, radius, look.card);
            float sx = width / picture.getWidth(), sy = height / picture.getHeight();
            float scale = whole ? Math.min(sx, sy) * 0.86f : Math.max(sx, sy);
            float pw = picture.getWidth() * scale, ph = picture.getHeight() * scale;
            float x = l + (width - pw) / 2, y = t + (height - ph) / 2;
            matrix.setScale(scale, scale);
            matrix.postTranslate(x, y);
            shader.setLocalMatrix(matrix);
            PICTURE.setShader(shader);
            if (whole) box.set(x, y, x + pw, y + ph);
            else box.set(l, t, r, b);
            c.drawRoundRect(box, whole ? k.dp(3) : radius, whole ? k.dp(3) : radius, PICTURE);
            PICTURE.setShader(null);
            return;
        }
        if (icon == null) return;
        int color = isEnabled() ? iconColor : look.dim;
        if (!solid) box(c, l, t, r, b, radius, look.tint(color));
        float s = Math.min(width, height) * (solid ? 0.86f : 0.42f);
        icon.draw(c, l + (width - s) / 2, t + (height - s) / 2, s, solid ? color : look.onTint(color));
    }

    private void drawBadge(Canvas c, float r, float b, int room) {
        badge.fit(Math.max(1, room - k.dp(10)));
        float w = badge.width() + k.dp(10), h = badge.height() + k.dp(2);
        box(c, r - w, b - h, r, b, k.dp(5), look.plate);
        badge.draw(c, r - w + k.dp(5), b - h + k.dp(1), look.onPlate);
    }

    private void drawMark(Canvas c, float l, float t) {
        float half = k.dp(12), x = l + half, y = t + half;
        // Both a dark and a light ring, because there can be any picture behind it.
        dot(c, x, y, half + k.dp(1), look.ground);
        dot(c, x, y, half, marked ? k.accent : look.text);
        if (marked) {
            float s = k.dp(17);
            Icons.CHECK.draw(c, x - s / 2, y - s / 2, s, look.on(k.accent));
        } else {
            dot(c, x, y, half - k.dp(2), look.ground);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (onMark != null) {
            boolean on = (marked || marking) && e.getX() < k.dp(44) && e.getY() < k.dp(44);
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) downOnMark = on;
            if (e.getActionMasked() == MotionEvent.ACTION_UP && downOnMark && on && isPressed()) {
                setPressed(false);
                cancelLongPress();
                onMark.run();
                return true;
            }
        }
        return super.onTouchEvent(e);
    }
}
