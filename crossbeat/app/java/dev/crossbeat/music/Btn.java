package dev.crossbeat.music;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.FloatProperty;
import android.view.View;
import android.widget.Button;

/** A button: an icon, a label, or both. */
final class Btn extends View implements Nav.Item {
    /** The accent, a card, or nothing behind it. */
    static final int FILLED = 0, CARD = 1, BARE = 2;

    private static final FloatProperty<Btn> GLOW = new FloatProperty<Btn>("glow") {
        @Override
        public void setValue(Btn b, float v) {
            b.glow = v;
            b.invalidate();
        }

        @Override
        public Float get(Btn b) {
            return b.glow;
        }
    };

    private final int style;
    private int icon;
    private String label;
    private float text = 29, iconSize = 40;
    /** Chosen, like the open tab's chip or shuffle while it's on. */
    private boolean on;
    /** Round, for icons; otherwise the corners are a third of the height. */
    private boolean round;
    /** With an outline, for a button that stands on artwork. */
    private boolean edge;
    private int count, tight;
    private boolean lit;
    private float glow;
    private Runnable click;

    Btn(Context ctx, int style, int icon, String label, Runnable click) {
        super(ctx);
        this.style = style;
        this.icon = icon;
        this.label = label;
        this.click = click;
        round = label == null;
        setContentDescription(label);
        setOnClickListener(v -> {
            Pad.touched(this);
            navClick();
        });
    }

    /** An icon alone; the name is what a screen reader says. */
    static Btn icon(Context ctx, int style, int icon, String name, float size, Runnable click) {
        Btn b = new Btn(ctx, style, icon, null, click);
        b.iconSize = size;
        b.setContentDescription(name);
        return b;
    }

    Btn text(float size) {
        text = size;
        iconSize = size * 1.35f;
        return this;
    }

    Btn edge() {
        edge = true;
        return this;
    }

    void set(int icon, String label) {
        if (this.icon == icon && TextUtils.equals(this.label, label)) return;
        boolean relayout = !TextUtils.equals(this.label, label) || (this.icon == 0) != (icon == 0);
        this.icon = icon;
        this.label = label;
        if (label != null) setContentDescription(label);
        if (relayout) requestLayout();
        invalidate();
    }

    void icon(int icon, String name) {
        setContentDescription(name);
        if (this.icon == icon) return;
        this.icon = icon;
        invalidate();
    }

    void on(boolean on) {
        if (this.on == on) return;
        this.on = on;
        setSelected(on);
        invalidate();
    }

    boolean on() {
        return on;
    }

    /** A number after the label; 0 shows none. */
    void count(int n) {
        if (count == n) return;
        count = n;
        requestLayout();
        invalidate();
    }

    void click(Runnable r) {
        click = r;
    }

    /** How wide it wants to be at this height. */
    int natural(int h) {
        return label == null ? h : Math.round(content(Type.paint(Type.MEDIUM, text, 0)) + h * 0.8f);
    }

    /** Takes up to this much off its width, but never from its label. For the parent while it measures. */
    void tight(int h, int px) {
        px = Math.min(px, label == null ? 0 : (int) (h * 0.3f));
        if (tight == px) return;
        tight = px;
        forceLayout();
    }

    @Override
    public void navFocus(boolean on) {
        lit = on;
        ObjectAnimator.ofFloat(this, GLOW, on ? 1 : 0).setDuration(on ? 90 : 140).start();
    }

    @Override
    public void navClick() {
        if (click != null) click.run();
    }

    @Override
    public void navRect(Rect out) {
        out.set(0, 0, getWidth(), getHeight());
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    private String badge() {
        return count > 999 ? "999+" : Integer.toString(count);
    }

    private float content(TextPaint p) {
        float w = icon != 0 ? iconSize : 0;
        if (label != null) w += (icon != 0 ? text * 0.42f : 0) + p.measureText(label);
        if (count > 0) w += badgeWidth() + text * 0.35f;
        return w;
    }

    private float badgeWidth() {
        return Type.digits(Type.BOLD, text * 0.76f, 0).measureText(badge()) + text * 0.8f;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int h = MeasureSpec.getMode(hSpec) == MeasureSpec.UNSPECIFIED ? Math.round(text * 2.6f) : MeasureSpec.getSize(hSpec);
        int want = natural(h) - tight;
        int w = MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(wSpec)
                : MeasureSpec.getMode(wSpec) == MeasureSpec.AT_MOST ? Math.min(want, MeasureSpec.getSize(wSpec)) : want;
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas c) {
        Tone t = Ui.tone();
        float w = getWidth(), h = getHeight(), r = round ? h / 2 : Math.min(h / 2, 26);
        boolean down = isPressed();
        int ink = Tone.TEXT;
        if (style == FILLED || style == CARD && on) {
            Ui.round(c, 0, 0, w, h, r, down ? Contrast.mix(t.accent, 0xFFFFFFFF, 0.35f) : t.accent);
            ink = Tone.INK;
        } else if (style == CARD) {
            Ui.round(c, 0, 0, w, h, r, down || lit ? t.high : t.card);
            if (edge) Ui.outline(c, 0, 0, w, h, r, 3, t.outline);
        } else {
            if (down || glow > 0) Ui.round(c, 0, 0, w, h, r, Contrast.alpha(t.high, down ? 1 : glow));
            if (on) ink = t.accent;
        }
        TextPaint p = label == null ? null : Type.paint(on && style == BARE ? Type.BOLD : Type.MEDIUM, text, ink);
        float space = w - h * 0.5f, content = p == null ? iconSize : content(p), x = (w - Math.min(content, space)) / 2;
        if (icon != 0) {
            Ui.icon(c, icon, p == null ? w / 2 : x + iconSize / 2, h / 2, iconSize, ink);
            x += iconSize + text * 0.42f;
        }
        if (p != null) {
            float room = space - (icon != 0 ? iconSize + text * 0.42f : 0) - (count > 0 ? badgeWidth() + text * 0.35f : 0);
            CharSequence s = TextUtils.ellipsize(label, p, room, TextUtils.TruncateAt.END);
            c.drawText(s, 0, s.length(), x, h / 2 - (p.ascent() + p.descent()) / 2, p);
            x += p.measureText(s, 0, s.length()) + text * 0.35f;
        }
        if (count > 0) {
            float bw = badgeWidth(), bh = text * 1.16f;
            Ui.round(c, x, (h - bh) / 2, x + bw, (h + bh) / 2, bh / 2, t.accent);
            TextPaint n = Type.digits(Type.BOLD, text * 0.76f, Tone.INK);
            c.drawText(badge(), x + (bw - n.measureText(badge())) / 2, h / 2 - (n.ascent() + n.descent()) / 2, n);
        }
        if (on && style == BARE && label == null) Ui.circle(c, w / 2, h - 9, 4, t.accent);
        if (glow > 0) {
            int save = c.saveLayerAlpha(0, 0, w, h, Math.round(255 * glow));
            Ui.ring(c, 0, 0, w, h, r);
            c.restoreToCount(save);
        }
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Button.class.getName();
    }
}
