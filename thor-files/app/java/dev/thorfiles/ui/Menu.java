package dev.thorfiles.ui;

import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** A list of things to do, at the right edge of the display that is in use. Choosing one closes it. */
public final class Menu extends Overlay {
    private final String title;
    private final List<Function<Kit, View>> lines = new ArrayList<>();
    private String note;
    private Icon icon;
    private int iconColor;
    private Bitmap picture;
    private Menu parent;
    private int checked = -1;
    private View first;
    private boolean leaving;

    /** The title is what the menu is about, such as the whole name of a file. */
    public Menu(String title) {
        this.title = title;
    }

    public Menu note(String s) {
        note = s;
        return this;
    }

    public Menu icon(Icon i, int color) {
        icon = i;
        iconColor = color;
        return this;
    }

    public Menu picture(Bitmap b) {
        picture = b;
        return this;
    }

    public Menu add(Icon icon, String label, Runnable run) {
        return add(icon, label, null, run);
    }

    /** With the button that does the same. */
    public Menu add(Icon icon, String label, Press button, Runnable run) {
        lines.add(k -> row(k, icon, label, k.look.text).end(button == null ? null : button.text()).run(() -> leave(run)));
        return this;
    }

    /** Something that deletes or can't be taken back. */
    public Menu danger(Icon icon, String label, Press button, Runnable run) {
        lines.add(k -> row(k, icon, label, k.look.bad).end(button == null ? null : button.text()).run(() -> leave(run)));
        return this;
    }

    /** Something that doesn't work now, and why. */
    public Menu off(Icon icon, String label, String why) {
        lines.add(k -> row(k, icon, label, k.look.dim).note(why).enabled(false));
        return this;
    }

    /** One of several values, or something that is on or off. */
    public Menu check(String label, boolean on, Runnable run) {
        if (on && checked < 0) checked = lines.size();
        lines.add(k -> {
            Row r = row(k, null, label, 0).marked(on);
            if (on) r.endIcon(Icons.CHECK);
            return r.run(() -> leave(run));
        });
        return this;
    }

    /** Opens another menu in its place. B leads back here. */
    public Menu sub(Icon icon, String label, Menu more) {
        more.parent = this;
        lines.add(k -> row(k, icon, label, k.look.text).endIcon(Icons.CHEVRON_RIGHT).run(() -> {
            leaving = true;
            close();
            more.show();
        }));
        return this;
    }

    public Menu head(String s) {
        lines.add(k -> k.head(s));
        return this;
    }

    public Menu line() {
        lines.add(Kit::rule);
        return this;
    }

    /** A view of your own. */
    public Menu view(Function<Kit, View> maker) {
        lines.add(maker);
        return this;
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    private static Row row(Kit k, Icon icon, String label, int color) {
        Row r = k.row(null, label, null).compact(true);
        if (icon != null) r.icon(icon, color);
        return r;
    }

    private void leave(Runnable run) {
        leaving = true;
        close();
        run.run();
    }

    @Override
    protected boolean back() {
        if (parent != null && !leaving) parent.show();
        return true;
    }

    @Override
    protected int side() {
        return Gravity.RIGHT;
    }

    @Override
    protected FrameLayout.LayoutParams place(Kit k, int width, int height) {
        return new FrameLayout.LayoutParams(Math.min(k.dp(340), width - k.dp(56)), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT);
    }

    @Override
    protected View first() {
        return first;
    }

    private static View firstIn(View v) {
        if (v.getVisibility() != View.VISIBLE || !v.isEnabled()) return null;
        if (v.isClickable() || v instanceof PadView) return v;
        View found = null;
        for (int i = 0; v instanceof ViewGroup && found == null && i < ((ViewGroup) v).getChildCount(); i++) found = firstIn(((ViewGroup) v).getChildAt(i));
        return found;
    }

    @Override
    protected View make(Kit k) {
        LinearLayout l = k.column();
        l.setBackgroundColor(k.look.menu);
        l.setElevation(k.dp(8));
        Row head = k.row(null, title, note);
        if (picture != null) head.picture(picture);
        else if (icon != null) head.icon(icon, iconColor == 0 ? k.accent : iconColor);
        l.addView(head);
        l.addView(k.rule());
        LinearLayout inner = k.column();
        first = null;
        for (int i = 0; i < lines.size(); i++) {
            View v = lines.get(i).apply(k);
            inner.addView(v, v.getLayoutParams() != null ? v.getLayoutParams()
                    : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (i == checked) first = v;
            else if (first == null) first = firstIn(v);
        }
        inner.setPadding(0, 0, 0, k.dp(10));
        l.addView(k.growDown(k.scroll(inner)));
        return l;
    }
}
