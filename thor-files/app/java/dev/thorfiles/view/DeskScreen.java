package dev.thorfiles.view;

import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Screen;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Type;

import java.util.ArrayList;
import java.util.List;

/** A screen with what is read, watched or heard on the top display, and its controls and lists on the bottom one. */
public abstract class DeskScreen extends Screen {
    private Desk desk;
    protected Tabs tabs;
    /** The list that the user picked, or null. */
    protected String tab;
    /** What shows on a single display: the controls, and the lists beside the content. */
    protected boolean bars = true, lists;
    protected TextView name, note;
    private Btn main;
    /** The line to move along. It makes room for the lists where they stand below the content. */
    private View line;

    /** Puts everything in its place. Call it at the end of attach. */
    protected final void desk(Kit low, ViewGroup top, ViewGroup bottom, View content, View bar) {
        tabs = new Tabs(low, id -> {
            tab = id;
            turned();
        });
        desk = new Desk(low, top, bottom, content, bar, tabs.view);
        arrange();
    }

    /**
     * The controls: the name of what shows with a note, a line to move along, and the buttons. extra: what stands beside
     * the name with two displays. beside: a button that belongs to the note, or null.
     */
    protected final View bar(Kit k, boolean one, View line, LinearLayout keys, Btn beside, View... extra) {
        name = k.text(one ? Type.HEAD : Type.TITLE, "");
        note = k.text(Type.NOTE, "", k.look.dim);
        int wrap = ViewGroup.LayoutParams.WRAP_CONTENT;
        LinearLayout all = k.column();
        boolean narrow = one && Desk.narrow(k);
        this.line = narrow ? line : null;
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        if (one) {
            // All but the main button and the gaps around it.
            int icons = keys.getChildCount() - 3;
            LinearLayout texts = k.column(name, note);
            texts.setLayoutParams(new LinearLayout.LayoutParams(0, wrap, 1));
            note.setMaxLines(2);
            note.setEllipsize(TextUtils.TruncateAt.END);
            if (narrow) {
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                main.iconOnly();
                if (beside != null) beside.iconOnly();
                keys.setLayoutParams(new LinearLayout.LayoutParams(k.dp(46 * icons + 72), wrap));
            } else {
                // Larger words get their room from the gaps between the buttons.
                int each = Math.max(k.dp(48), k.dp(80) - (int) (1.4f * Type.LABEL.size(k.context)));
                main.measure(0, 0);
                int wide = Math.max(k.dp(150), main.getMeasuredWidth() + k.dp(24));
                main.setLayoutParams(new LinearLayout.LayoutParams(wide, wrap));
                keys.setLayoutParams(new LinearLayout.LayoutParams(each * icons + k.dp(8) + wide, wrap));
            }
            LinearLayout l = k.line(texts, k.gap(8));
            if (beside != null) l.addView(beside);
            l.addView(keys);
            l.addView(k.gap(8));
            l.addView(k.iconButton(Icons.LIST, "Lists and options", this::lists));
            l.addView(k.iconButton(Icons.FULL_SCREEN, "Hide the controls", () -> bars(false)));
            if (line != null) all.addView(line);
            all.addView(k.pad(l, 14, 0));
            return k.pad(all, 0, 4);
        }
        LinearLayout head = k.line(k.grow(name));
        if (beside != null) head.addView(beside);
        for (View v : extra) head.addView(v);
        all.addView(k.pad(k.column(head, note), 14, 8));
        if (line != null) all.addView(line);
        all.addView(k.pad(keys, 10, 2));
        return all;
    }

    /** The buttons next to each other, the one that is used most in the middle and wider than the others. */
    protected final LinearLayout keys(Kit k, Btn main, List<? extends View> before, List<? extends View> after) {
        this.main = main;
        LinearLayout l = k.line();
        for (View v : before) l.addView(k.grow(v));
        l.addView(k.gap(4));
        l.addView(k.grow(main));
        ((LinearLayout.LayoutParams) main.getLayoutParams()).weight = 2.2f;
        l.addView(k.gap(4));
        for (View v : after) l.addView(k.grow(v));
        return l;
    }

    /** Another list shows now. */
    protected void turned() {
    }

    /**
     * What is read or watched is there now, or the reason why it isn't. On a single display the focus had to wait for it at
     * one of the buttons, and goes there. It stays if the user went to a list meanwhile.
     */
    protected final void arrived(View content) {
        Stage s = one() ? Stage.of(content) : null;
        View to = s == null ? null : Stage.firstIn(content);
        if (to == null) return;
        for (Object at = s.focus(); at instanceof View; at = ((View) at).getParent()) if (at == tabs.view) return;
        s.focus(to);
    }

    /** Room around a text for the ring, which would lie over its first line on a single display. */
    protected final void frame(View text) {
        int in = one() && bars ? Kit.of(text).dp(4) : 0;
        ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) text.getLayoutParams();
        if (p.topMargin == in) return;
        p.setMargins(in, in, in, in);
        text.setLayoutParams(p);
    }

    /** Everything is on a single display now. */
    protected final boolean one() {
        return desk != null && desk.one;
    }

    /** The views are there. */
    protected final boolean there() {
        return desk != null;
    }

    protected final void lists() {
        lists = !lists;
        arrange();
    }

    protected final void bars(boolean on) {
        bars = on;
        arrange();
        changed();
    }

    /** A tap on what is read or watched: on a single display it brings the controls and takes them away. */
    protected final void tapped() {
        if (one()) bars(!bars);
    }

    protected void arrange() {
        if (desk == null) return;
        desk.show(barShows(), lists, share());
        if (line != null) line.setVisibility(lists ? View.GONE : View.VISIBLE);
        fullScreen(full());
    }

    /** How much of the height the lists get on a narrow display, where they stand below the content. */
    protected double share() {
        return 0.5;
    }

    /** Whether the controls show, if everything is on one display. */
    protected boolean barShows() {
        return bars;
    }

    /** Whether the content has the display for itself, without Android's bars. */
    protected boolean full() {
        return !desk.one || !bars;
    }

    @Override
    protected boolean press(Press p) {
        if (p.is(Press.Key.START)) {
            if (!one()) return false;
            bars(!bars);
        } else if (p.is(Press.Key.SELECT)) {
            if (!one()) {
                tabs.turn();
                return true;
            }
            if (bars) lists();
            else {
                lists = true;
                bars(true);
            }
            // The directions may all belong to what is read, so that no other way would lead to the lists.
            if (lists) tabs.view.post(tabs::focus);
        } else {
            return false;
        }
        return true;
    }

    /** What its buttons do, with the ones for the lists and the controls behind them. */
    protected final List<Hints.Hint> hintsWith(Object... own) {
        List<Hints.Hint> all = new ArrayList<>(Hints.of(own));
        if (desk == null) return all;
        all.addAll(desk.one ? Hints.of("Select", "Lists", "Start", bars ? "Hide controls" : "Show controls") : Hints.of("Select", "Lists"));
        return all;
    }

    @Override
    protected boolean back() {
        if (!one() || bars) return true;
        bars(true);
        return false;
    }

    @Override
    protected void detach() {
        desk = null;
        tabs = null;
        main = null;
        line = null;
    }
}
