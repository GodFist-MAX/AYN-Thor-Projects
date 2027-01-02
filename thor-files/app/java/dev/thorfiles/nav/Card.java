package dev.thorfiles.nav;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.ViewGroup;

import dev.thorfiles.app.Dress;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** Files on their way somewhere: one with its name, or a small pile. It lies in the layer for effects. */
final class Card extends Drawn {
    private final Words title, note;
    private final Icon icon;
    private final int ink, behind;

    Card(Kit k, Pick what) {
        this(k, icon(what), color(k, what), what.one() != null ? what.one().name : Texts.count(what.items.size(), "item", "items"), what.items.size());
    }

    private Card(Kit k, Icon icon, int ink, String name, int count) {
        super(k, 12);
        this.icon = icon;
        this.ink = ink;
        behind = Math.min(2, count - 1);
        title = new Words(Type.LABEL.paint(k.context, 0), 1, true);
        note = new Words(Type.NOTE.paint(k.context, 0), 1, true);
        title.set(name);
    }

    Card copy(Kit other) {
        return new Card(other, icon, ink, title.text().toString(), behind + 1);
    }

    private static Icon icon(Pick what) {
        FileItem i = what.one();
        if (i == null) return Icons.COPY;
        Dress d = Registry.get().dress(what.source);
        Icon own = d == null ? null : d.icon(i);
        return own != null ? own : Icons.of(Kind.of(i));
    }

    private static int color(Kit k, Pick what) {
        FileItem i = what.one();
        return i == null || i.folder ? k.accent : k.look.kind(Kind.of(i));
    }

    /** A second line, such as where it would go now. Null for none. */
    void note(String s) {
        if (s == null ? note.isEmpty() : s.contentEquals(note.text())) return;
        note.set(s);
        requestLayout();
        invalidate();
    }

    /** Puts it into the layer, with its middle there. */
    void in(ViewGroup layer, float x, float y) {
        if (getParent() == null) layer.addView(this, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        measure(MeasureSpec.makeMeasureSpec(layer.getWidth(), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        setTranslationX(x - getMeasuredWidth() / 2f);
        setTranslationY(y - getMeasuredHeight() / 2f);
    }

    void away() {
        if (getParent() != null) ((ViewGroup) getParent()).removeView(this);
    }

    private int step() {
        return behind * k.dp(5);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int room = Math.min(k.dp(280), MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(w) - k.dp(16));
        int text = room - k.dp(8 + 34 + 10 + 14) - step();
        title.fit(text);
        note.fit(text);
        setMeasuredDimension((int) Math.ceil(Math.max(title.width(), note.width())) + k.dp(8 + 34 + 10 + 14) + step(), k.dp(50) + step());
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth() - step(), h = getHeight() - step(), line = k.dp(1.5);
        for (int i = behind; i >= 0; i--) {
            int d = i * k.dp(5);
            box(c, d, d, w + d, h + d, radius(), look.menu);
            frame(c, d, d, w + d, h + d, radius(), line, i == 0 ? k.accent : look.line);
        }
        Rect r = new Rect(k.dp(8), (h - k.dp(34)) / 2, k.dp(42), (h + k.dp(34)) / 2);
        box(c, r.left, r.top, r.right, r.bottom, k.dp(9), look.tint(ink));
        float s = k.dp(20);
        icon.draw(c, r.centerX() - s / 2, r.centerY() - s / 2, s, look.onTint(ink));
        float y = (h - title.height() - note.height()) / 2, x = r.right + k.dp(10);
        title.draw(c, x, y, look.text);
        note.draw(c, x, y + title.height(), look.dim);
    }
}
