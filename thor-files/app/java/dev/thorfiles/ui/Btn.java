package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.graphics.Paint;

/** A button with an icon, a label or both. Make it with {@link Kit}. */
public final class Btn extends Drawn {
    public enum Style {
        PLAIN,
        /** The one thing to do here. */
        MAIN,
        /** Without a fill, for bars. */
        QUIET,
        /** Deletes or replaces something. */
        DANGER
    }

    private final Style style;
    private final Words words;
    private Icon icon;
    private boolean upright, on, tight, slim, narrow, showLabel = true;
    private int ink, iconInk;
    private String badge;

    Btn(Kit k, Style style, Icon icon, String label) {
        super(k, 12);
        this.style = style;
        this.icon = icon;
        words = new Words(Type.LABEL.paint(k.context, 0), 3, false);
        label(label);
        setClickable(true);
    }

    /** What the button says. An icon alone has a name too, for the line with the buttons and for screen readers. */
    public Btn label(String s) {
        words.set(s);
        setContentDescription(s);
        requestLayout();
        invalidate();
        return this;
    }

    public Btn icon(Icon i) {
        icon = i;
        invalidate();
        return this;
    }

    /** Shows only the icon. */
    public Btn iconOnly() {
        showLabel = false;
        requestLayout();
        return this;
    }

    /** The icon above a small label, for a tool bar. */
    public Btn upright() {
        upright = true;
        words.most(2);
        words.paint().setTextSize(Type.NOTE.size(getContext()));
        words.set(words.text());
        requestLayout();
        return this;
    }

    /** With less room at the sides, for many of them in a grid. */
    Btn tight() {
        tight = true;
        requestLayout();
        return this;
    }

    /** With less room at the sides, for a bar where every bit counts. */
    Btn slim() {
        slim = true;
        requestLayout();
        return this;
    }

    /** An {@link #upright} one that takes no more room than its label needs. For bars that are short of it, from their onMeasure. */
    public Btn narrow(boolean b) {
        if (narrow == b) return this;
        narrow = b;
        forceLayout();
        return this;
    }

    /** How wide an {@link #upright} one gets. */
    public int width(boolean narrow) {
        int sides = 2 * k.dp(narrow ? 4 : 8);
        int wanted = Math.max(Math.min(k.dp(96), (int) Math.ceil(words.whole()) + sides), (int) Math.ceil(words.longest()) + sides);
        return Math.max(k.dp(narrow ? 48 : 64), wanted);
    }

    /** Whether what it stands for is on. */
    public Btn on(boolean b) {
        if (on != b) {
            on = b;
            setSelected(b);
            invalidate();
        }
        return this;
    }

    public boolean isOn() {
        return on;
    }

    /** Another color for icon and label, readable on every surface. Not for a main or a danger button. */
    public Btn ink(int color) {
        ink = color;
        invalidate();
        return this;
    }

    /** Another color only for the icon, readable on every surface. 0 for the same as the label. */
    public Btn iconInk(int color) {
        if (iconInk == color) return this;
        iconInk = color;
        invalidate();
        return this;
    }

    /** A short text on a colored spot at the corner, such as a number. Null for none. */
    public Btn badge(String s) {
        badge = s;
        invalidate();
        return this;
    }

    public Btn run(Runnable r) {
        setOnClickListener(v -> r.run());
        return this;
    }

    public Btn enabled(boolean b) {
        setEnabled(b);
        setClickable(b);
        invalidate();
        return this;
    }

    private int side() {
        return tight || narrow ? k.dp(4) : showLabel && !upright && !slim ? k.dp(16) : k.dp(8);
    }

    private int iconSize() {
        return icon == null ? 0 : k.dp(22);
    }

    private int gap() {
        return icon == null || !showLabel || words.isEmpty() ? 0 : k.dp(upright ? 4 : 9);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int least = k.dp(44), sides = 2 * side();
        int most = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(w);
        int width, height;
        if (!showLabel || words.isEmpty()) {
            width = Math.max(least, iconSize() + sides);
            height = least;
        } else if (upright) {
            width = MeasureSpec.getMode(w) == MeasureSpec.EXACTLY ? most : width(narrow);
            words.fit(width - sides);
            height = Math.max(k.dp(56), (int) Math.ceil(iconSize() + gap() + words.height()) + k.dp(14));
        } else {
            int beside = sides + iconSize() + gap();
            words.fit(Math.max(k.dp(40), Math.min((int) Math.ceil(words.whole()) + 1, most - beside)));
            width = (int) Math.ceil(words.width()) + 1 + beside;
            height = Math.max(least, (int) Math.ceil(words.height()) + k.dp(20));
        }
        setMeasuredDimension(resolveSize(Math.max(least, width), w), resolveSize(height, h));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        boolean strong = style == Style.MAIN || style == Style.DANGER;
        int fill = style == Style.MAIN ? k.accent : style == Style.DANGER ? look.bad : style == Style.PLAIN ? k.fill : 0;
        int color = strong ? look.on(fill) : ink != 0 ? ink : look.text;
        if (on && !strong) {
            fill = k.mark();
            color = k.accent;
        }
        int sign = iconInk != 0 && !strong ? iconInk : color;
        if (!isEnabled()) {
            // A button that can't be used has no fill. Its label stays readable.
            fill = 0;
            sign = color = look.dim;
        } else if (isPressed()) {
            fill = strong ? look.pressed(fill) : look.press;
        }
        float r = radius();
        if (fill != 0) box(c, 0, 0, w, h, r, fill);
        if (style != Style.QUIET && (!isEnabled() || !strong && look.ratio > 5)) frame(c, 0, 0, w, h, r, k.dp(1), isEnabled() ? look.edge : look.line);
        if (on && !strong) box(c, w / 2f - k.dp(10), h - k.dp(3), w / 2f + k.dp(10), h, k.dp(1.5), color);

        float is = iconSize();
        if (!showLabel || words.isEmpty()) {
            if (icon != null) icon.draw(c, (w - is) / 2, (h - is) / 2, is, sign);
        } else if (upright) {
            words.fit(w - 2 * side());
            float all = is + gap() + words.height(), y = (h - all) / 2;
            if (icon != null) icon.draw(c, (w - is) / 2, y, is, sign);
            words.draw(c, side(), y + is + gap(), w - 2 * side(), true, color);
        } else {
            words.fit(Math.max(1, w - 2 * side() - (int) is - gap()));
            float all = is + gap() + words.width(), x = (w - all) / 2;
            if (icon != null) icon.draw(c, x, (h - is) / 2, is, sign);
            words.draw(c, x + is + gap(), (h - words.height()) / 2, color);
        }
        if (badge != null) badge(c, w);
    }

    private void badge(Canvas c, int w) {
        Paint p = k.badgePaint();
        float tw = p.measureText(badge), bh = k.dp(17), bw = Math.max(bh, tw + k.dp(9));
        float x = Math.min(w - bw - k.dp(1), w / 2f + k.dp(5)), y = k.dp(2);
        box(c, x, y, x + bw, y + bh, bh / 2, k.accent);
        p.setColor(look.on(k.accent));
        c.drawText(badge, x + (bw - tw) / 2, y + bh / 2 - (p.ascent() + p.descent()) / 2, p);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Button";
    }
}
