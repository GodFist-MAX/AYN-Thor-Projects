package dev.thorfiles.app;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Type;

import java.util.ArrayList;
import java.util.List;

/** The settings: the pages on one display, the page that is open on the other. */
final class Settings extends Screen {
    private String page;
    private FrameLayout right;
    private final List<Row> rows = new ArrayList<>();
    private Form form;
    private boolean narrow;
    /** On a narrow display either the pages or one page show. */
    private boolean inPage;
    private boolean onPage;

    Settings(String page) {
        this.page = page;
        inPage = page != null;
    }

    private static List<SettingsPage> pages() {
        return Registry.get().settings;
    }

    private SettingsPage page() {
        for (SettingsPage p : pages()) if (p.id().equals(page)) return p;
        return pages().get(0);
    }

    @Override
    protected String title() {
        return "Settings";
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        rows.clear();
        ScrollView list = list(bottom == null ? k : Kit.of(bottom));
        right = new FrameLayout(k.context);
        right.setBackgroundColor(k.look.ground);
        int width = top.getResources().getConfiguration().screenWidthDp;
        narrow = bottom == null && width < 720;
        if (bottom != null) {
            // The page is what gets read, so it takes the large display.
            Kit.fill(top, right);
            Kit.fill(bottom, list);
        } else if (narrow) {
            Kit.fill(top, inPage ? right : list);
        } else {
            LinearLayout l = new LinearLayout(k.context);
            l.addView(list, new LinearLayout.LayoutParams(k.dp(320), ViewGroup.LayoutParams.MATCH_PARENT));
            l.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            Kit.fill(top, l);
        }
        pageAgain();
    }

    private ScrollView list(Kit k) {
        LinearLayout l = k.column(k.head("Settings"));
        for (SettingsPage p : pages()) {
            Row r = k.row(p.icon(), p.name(), p.note()).run(() -> show(p));
            rows.add(r);
            l.addView(r);
        }
        ScrollView s = k.scroll(l);
        s.setBackgroundColor(k.look.bar);
        return s;
    }

    private void show(SettingsPage p) {
        boolean there = !narrow && p == page();
        page = p.id();
        inPage = true;
        if (narrow) {
            again();
            return;
        }
        if (there) right.getChildAt(0).scrollTo(0, 0);
        else pageAgain();
        // With buttons, the next thing wanted is the first line of the page.
        if (Stages.front().ringShows()) Stages.use(Stage.firstIn(right));
    }

    /** Each page shows while the user walks down the list. From a page, the way back leads to its own line. */
    @Override
    protected void focusMoved() {
        Stage s = Stages.front();
        int i = narrow || s == null ? -1 : rows.indexOf(s.focus());
        boolean back = onPage && s != null && s.ringShows();
        onPage = i < 0;
        if (i < 0 || pages().get(i) == page()) return;
        if (back) {
            s.focus(rows.get(pages().indexOf(page())));
            return;
        }
        page = pages().get(i).id();
        pageAgain();
    }

    @Override
    protected View first(boolean second) {
        if (narrow || second != Deck.onBoth()) return null;
        View line = inPage && !second ? Stage.firstIn(right) : null;
        return line != null ? line : rows.get(pages().indexOf(page()));
    }

    void pageAgain() {
        if (right == null || narrow && !inPage) return;
        Stage stage = Stage.of(right);
        int[] focus = stage.focusIn(right);
        Kit k = Kit.of(right);
        SettingsPage p = page();
        for (int i = 0; i < rows.size(); i++) rows.get(i).marked(!narrow && pages().get(i) == p);
        LinearLayout lines = k.column();
        k.pad(lines, 6, 8);
        LinearLayout head = k.line(k.gap(14), k.text(Type.TITLE, p.name()));
        head.setMinimumHeight(k.dp(44));
        lines.addView(head);
        form = new Form(k, this, lines);
        p.build(form);
        ScrollView before = right.getChildCount() == 0 ? null : (ScrollView) right.getChildAt(0);
        boolean same = before != null && before.getTag() == p;
        int at = same ? before.getScrollY() : 0;
        ScrollView s = k.scroll(lines);
        s.setTag(p);
        if (at > 0) s.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                s.removeOnLayoutChangeListener(this);
                s.scrollTo(0, at);
            }
        });
        Kit.fill(right, s);
        stage.focusAt(right, focus, !same);
    }

    boolean shows(Form f) {
        return isOpen() && form == f && right != null;
    }

    @Override
    protected void detach() {
        right = null;
    }

    @Override
    protected boolean back() {
        if (!narrow || !inPage) return true;
        inPage = false;
        again();
        return false;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return second ? new ArrayList<>() : Deck.onBoth() ? Hints.of("B", "Back", Press.of(Press.Key.R2), "Other screen") : Hints.of("B", "Back");
    }
}
