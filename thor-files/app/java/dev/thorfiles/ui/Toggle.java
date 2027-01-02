package dev.thorfiles.ui;

import android.graphics.Canvas;

import java.util.function.Consumer;

/** A line with a switch. */
public final class Toggle extends Row {
    private boolean on;

    Toggle(Kit k, String label, boolean on, Consumer<Boolean> changed) {
        super(k);
        this.on = on;
        title(label);
        run(() -> {
            set(!this.on);
            changed.accept(this.on);
        });
    }

    public void set(boolean b) {
        on = b;
        setStateDescription(b ? "On" : "Off");
        invalidate();
    }

    public boolean isOn() {
        return on;
    }

    @Override
    protected int endWidth(int width) {
        return k.dp(46);
    }

    @Override
    protected void drawEnd(Canvas c, int left, int right, int height) {
        float h = k.dp(26), t = (height - h) / 2, r = h / 2;
        int fill = !isEnabled() ? look.dim : on ? k.accent : 0;
        if (on) box(c, left, t, right, t + h, r, fill);
        else frame(c, left, t, right, t + h, r, k.dp(2), isEnabled() ? look.edge : look.dim);
        // The knob has a sign as well, so that nobody has to tell the state from a color.
        float x = on ? right - r : left + r;
        if (on) {
            int knob = look.on(fill);
            dot(c, x, height / 2f, k.dp(9.5), knob);
            Icons.CHECK.draw(c, x - k.dp(7), height / 2f - k.dp(7), k.dp(14), look.on(knob));
        } else {
            dot(c, x, height / 2f, k.dp(7), look.dim);
        }
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Switch";
    }
}
