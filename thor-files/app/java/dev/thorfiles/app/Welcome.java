package dev.thorfiles.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.HintList;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Mark;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Type;

import java.util.Collections;
import java.util.List;

/** The first start: what the app is, why it needs Android's permission, and its most important buttons. */
final class Welcome extends Screen {
    private static final String SEEN = "welcome";
    private static final List<Hints.Hint> BUTTONS = Hints.of(
            "A", "Open",
            "B", "One folder up",
            "X", "Mark, hold for more",
            "Y", "Menu",
            "R2", "The other pane",
            "Start", "Places, tools, settings",
            Press.second(Press.Key.A), "Copy to the other pane",
            Press.second(Press.Key.X), "Move to the other pane",
            Press.second(Press.Key.Y), "Delete, into the trash",
            Press.second(Press.Key.B), "Undo",
            "R3", "Quick look",
            Press.second(Press.Key.SELECT), "One screen or both");

    private View start;

    /** Whether nobody has seen it yet. */
    static boolean due() {
        return !Prefs.of("deck").is(SEEN, false);
    }

    /** What happens to the user's data, as it is true for this build. */
    static String promise() {
        boolean online = Deck.context().checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED;
        return "No ads, no trackers. " + (online ? "It goes online only to servers and accounts that you add." : "This version can't go online at all.");
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        boolean wide = top.getResources().getConfiguration().screenWidthDp >= 720;
        Stages.use(Stage.of(top));
        if (bottom != null) {
            Kit low = Kit.of(bottom).pane(true);
            Kit.fill(bottom, low.scroll(low.pad(buttons(low), 24, 20)));
            LinearLayout l = k.line(new Mark(k), k.gap(36), k.grow(words(k)));
            l.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(k.dp(wide ? 250 : 120), ViewGroup.LayoutParams.WRAP_CONTENT));
            fill(top, k, k.pad(l, wide ? 56 : 20, 20));
        } else if (wide) {
            LinearLayout l = k.line(k.grow(words(k)), k.gap(48), k.grow(buttons(k)));
            l.setGravity(Gravity.TOP);
            fill(top, k, k.pad(l, 40, 16));
        } else {
            fill(top, k, k.pad(k.column(words(k), k.gap(28), buttons(k)), 20, 20));
        }
    }

    /** In the middle, or from the top on if it is longer than the display. */
    private static void fill(ViewGroup place, Kit k, View v) {
        LinearLayout middle = k.column(v);
        middle.setGravity(Gravity.CENTER_VERTICAL);
        middle.setBackgroundColor(k.look.ground);
        Kit.fill(place, k.scroll(middle));
    }

    private LinearLayout words(Kit k) {
        boolean has = Access.has();
        TextView name = k.text(Type.HUGE, Deck.name());
        LinearLayout l = k.column(name, k.gap(8),
                k.text(Type.BODY, "Two folders, one on each screen. Files go from one to the other, and everything you open has its place beside them."));
        l.addView(k.gap(20));
        l.addView(k.text(Type.TITLE, has ? "All set" : "It needs your permission first"));
        l.addView(k.gap(6));
        l.addView(k.text(Type.BODY, has ? "Your files are there. Have a look at the buttons, and then go."
                : "Android shows an app only what it made itself. A file manager has to see all files, so Android asks you once. Turn the switch on the next page on, and come back."));
        l.addView(k.gap(6));
        l.addView(k.text(Type.NOTE, promise(), k.look.dim));
        l.addView(k.gap(16));
        Btn main = has ? k.mainButton(Icons.CHECK, "Start", this::close) : k.mainButton(Icons.UNLOCK, "Allow access", Access::ask);
        l.addView(has ? k.flow(main) : k.flow(main, k.button("Later", this::close)));
        start = main;
        return l;
    }

    private static LinearLayout buttons(Kit k) {
        return k.column(k.text(Type.HEAD, "The most important buttons", k.accent), k.gap(8), new HintList(k, BUTTONS), k.gap(20),
                k.text(Type.HEAD, "With your fingers", k.accent), k.gap(8),
                k.text(Type.BODY, "Hold a file to mark it, and drag it to where it should go. To get it to the other screen, let it go on the edge between the two."));
    }

    @Override
    protected String title() {
        return Deck.name();
    }

    @Override
    protected View first(boolean second) {
        return second ? null : start;
    }

    /** The switch on Android's page took a finger, so there is no ring yet. With only one button here, A needs none. */
    @Override
    protected boolean press(Press p) {
        if (!p.is(Press.Key.A) || !Access.has()) return false;
        close();
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return second ? Collections.emptyList() : Hints.of("B", Access.has() ? "Start" : "Later");
    }

    /** The user comes back from Android's page with the switch. */
    void access() {
        again();
    }

    @Override
    protected void closed() {
        Prefs.of("deck").put(SEEN, true);
    }
}
