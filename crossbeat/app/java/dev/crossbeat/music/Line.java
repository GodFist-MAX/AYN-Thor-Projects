package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.widget.Button;
import android.widget.Switch;

/** One line of a settings page or a sheet: an icon, a name, what it means, and a switch or an arrow. */
final class Line extends View implements Nav.Item {
    static final int PLAIN = 0, OPENS = 1, SWITCH = 2;

    private static final int PAD = 26, ICON = 84, END = 104;

    private final int kind;
    private int icon;
    private String title, sub;
    private Runnable click;
    private boolean on, lit, warn;
    /** Either can be missing. */
    private StaticLayout head, body;

    Line(Context ctx, int kind, int icon, String title, String sub, Runnable click) {
        super(ctx);
        this.kind = kind;
        this.icon = icon;
        this.title = title;
        this.sub = sub == null ? "" : sub;
        this.click = click;
        describe();
        setOnClickListener(v -> {
            Pad.touched(this);
            navClick();
        });
    }

    Line set(String title, String sub) {
        if (sub == null) sub = "";
        if (title.equals(this.title) && sub.equals(this.sub)) return this;
        this.title = title;
        this.sub = sub;
        describe();
        requestLayout();
        invalidate();
        return this;
    }

    Line on(boolean on) {
        if (this.on != on) {
            this.on = on;
            describe();
            invalidate();
        }
        return this;
    }

    /** Marks it as something to look after, with the warning color. */
    Line warn(boolean w) {
        warn = w;
        invalidate();
        return this;
    }

    private void describe() {
        setContentDescription(Texts.join(title, sub));
        if (kind == SWITCH) setStateDescription(on ? "On" : "Off");
    }

    @Override
    public void navFocus(boolean on) {
        lit = on;
        invalidate();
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

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), room = Math.max(100, w - (icon != 0 ? ICON : PAD) - (kind == PLAIN ? PAD : END));
        head = title.isEmpty() ? null : lay(title, new TextPaint(Type.paint(Type.MEDIUM, 32, Tone.TEXT)), room, 1);
        body = sub.isEmpty() ? null : lay(sub, new TextPaint(Type.paint(Type.REGULAR, 27, Tone.SOFT)), room, 1.12f);
        setMeasuredDimension(w, Math.max(92, text() + 2 * 24));
    }

    private int text() {
        return (head == null ? 0 : head.getHeight()) + (body == null ? 0 : body.getHeight()) + (head == null || body == null ? 0 : 6);
    }

    private static StaticLayout lay(String s, TextPaint p, int room, float spacing) {
        return StaticLayout.Builder.obtain(s, 0, s.length(), p, room).setIncludePad(false).setLineSpacing(0, Math.max(1, spacing))
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build();
    }

    @Override
    protected void onDraw(Canvas c) {
        Tone t = Ui.tone();
        float w = getWidth(), h = getHeight();
        if (lit || isPressed()) Ui.round(c, 0, 0, w, h, 24, t.high);
        float y = (h - text()) / 2;
        if (icon != 0) Ui.icon(c, icon, ICON / 2f + 2, head == null || body == null ? h / 2 : y + head.getHeight() / 2f + 6, 42, warn ? Tone.WARN : t.accent);
        int save = c.save();
        c.translate(icon != 0 ? ICON : PAD, y);
        if (head != null) {
            head.draw(c);
            c.translate(0, head.getHeight() + 6);
        }
        if (body != null) body.draw(c);
        c.restoreToCount(save);
        if (kind == OPENS) {
            c.save();
            c.rotate(180, w - 44, h / 2);
            Ui.icon(c, R.drawable.ic_back, w - 44, h / 2, 34, Tone.SOFT);
            c.restore();
        } else if (kind == SWITCH) {
            float r = w - 24, l = r - 76, top = h / 2 - 22;
            if (on) Ui.round(c, l, top, r, top + 44, 22, t.accent);
            else Ui.outline(c, l, top, r, top + 44, 22, 4, t.outline);
            Ui.circle(c, on ? r - 22 : l + 22, h / 2, on ? 16 : 12, on ? Tone.INK : t.outline);
        }
        if (lit) Ui.ring(c, 0, 0, w, h, 24);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return kind == SWITCH ? Switch.class.getName() : Button.class.getName();
    }
}
