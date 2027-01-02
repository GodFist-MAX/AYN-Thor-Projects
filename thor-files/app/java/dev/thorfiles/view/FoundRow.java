package dev.thorfiles.view;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.StyleSpan;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** A place where something was found: the words around it with what was found in them, and below them where that is. */
final class FoundRow extends Drawn {
    private static final int LINES = 2;
    private static final float SPREAD = 1.12f;

    private final TextPaint ink = new TextPaint(Type.BODY.paint(k.context, look.text));
    private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Words where = new Words(new TextPaint(Type.NOTE.paint(k.context, look.dim)), 1, false);
    private final Path path = new Path();
    private SpannableString text = new SpannableString("");
    private int from, to;
    private Layout layout;
    private boolean now;

    FoundRow(Kit k) {
        super(k, 10);
        back.setColor(look.tint(k.accent));
    }

    static int height(Kit k) {
        return (int) Math.ceil(Type.BODY.size(k.context) * 1.18 * SPREAD * LINES + Type.NOTE.size(k.context) * 1.3) + k.dp(18);
    }

    FoundRow set(String s, int from, int to, String where) {
        text = new SpannableString(s);
        this.from = from;
        this.to = to;
        if (to > from) text.setSpan(new StyleSpan(Typeface.BOLD), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        this.where.set(where);
        setContentDescription(s);
        layout = null;
        invalidate();
        return this;
    }

    /** It is the one that the other display shows. */
    FoundRow now(boolean b) {
        now = b;
        setSelected(b);
        invalidate();
        return this;
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight(), side = k.dp(4), left = k.dp(14), room = Math.max(1, w - 2 * left);
        if (isPressed()) box(c, side, k.dp(1), w - side, h - k.dp(1), radius(), look.press);
        else if (now) box(c, side, k.dp(1), w - side, h - k.dp(1), radius(), k.mark());
        if (layout == null || layout.getWidth() != room) {
            layout = StaticLayout.Builder.obtain(text, 0, text.length(), ink, room).setLineSpacing(0, SPREAD).setIncludePad(false).setMaxLines(LINES).setEllipsize(TextUtils.TruncateAt.END).build();
        }
        where.fit(room);
        float y = (h - layout.getHeight() - where.height()) / 2;
        c.save();
        c.translate(left, y);
        if (to > from) {
            layout.getSelectionPath(from, to, path);
            c.drawPath(path, back);
        }
        layout.draw(c);
        c.restore();
        where.draw(c, left, y + layout.getHeight(), look.dim);
    }
}
