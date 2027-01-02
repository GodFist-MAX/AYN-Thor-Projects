package dev.thorfiles.edit;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.util.Set;
import java.util.regex.PatternSyntaxException;

/** Finds and replaces: what to look for, how, where it is, and what takes its place. */
final class FindPane {
    interface Host {
        /** Null while there is none. */
        TextDoc doc();

        /** Draws what was found, or nothing. */
        void hits(Search.Hits hits, Rope of);

        /** Brings the selection into sight. */
        void reveal(int at);

        boolean editable();
    }

    private static final int MOST = 100_000;
    private static final long SOON = 150, LATER = 400;
    private static final String LETTERS = "letters", WORDS = "words", PATTERN = "pattern";

    private final Host host;
    private final Runnable find = () -> find(true), again = () -> find(false);
    private String text = "", with = "", problem;
    private boolean letters, words, pattern;
    private Search search;
    private Search.Hits hits;
    private Rope of;
    private StopSwitch running;
    /** Where the search began. */
    private int origin;

    private Field what, put;
    private TextView count;
    private Btn before, after, one, all;

    FindPane(Host host) {
        this.host = host;
    }

    boolean active() {
        return !text.isEmpty();
    }

    /** What is selected is what to look for, if it is short. */
    void take() {
        TextDoc d = host.doc();
        if (d == null) return;
        origin = d.from();
        if (!d.selected() || d.to() - d.from() > 200 || d.text().lineAt(d.from()) != d.text().lineAt(d.to())) return;
        text = d.text().text(d.from(), d.to());
        if (pattern) {
            pattern = false;
            words = false;
        }
        find(false);
    }

    // The views.

    View make(Kit k) {
        what = k.field("Find", text).onChange(s -> {
            if (s.equals(text)) return;
            if (text.isEmpty() && host.doc() != null) origin = host.doc().from();
            text = s;
            Work.never(find);
            Work.later(SOON, find);
        }).onDone(() -> next(false));
        Chips how = k.chips(true, this::how);
        how.add(LETTERS, "Aa", null, letters).add(WORDS, "Whole words", null, words).add(PATTERN, "Pattern .*", null, pattern);
        count = k.text(Type.BODY, "", k.look.dim);
        before = k.iconButton(Icons.CHEVRON_UP, "The one before", () -> next(true));
        after = k.iconButton(Icons.CHEVRON_DOWN, "The next one", () -> next(false));
        put = k.field("Replace with", with).onChange(s -> with = s);
        one = k.button("Replace", this::replace);
        all = k.button("Replace all", this::replaceAll);
        LinearLayout l = k.column(what, k.gap(8), how, k.line(k.grow(count), before, after), k.gap(4), put, k.gap(8), k.flow(one, all));
        k.pad(l, 14, 6);
        l.setPadding(l.getPaddingLeft(), l.getPaddingTop(), l.getPaddingRight(), k.dp(20));
        show();
        return k.scroll(l);
    }

    void gone() {
        what = put = null;
        count = null;
        before = after = one = all = null;
    }

    /** Where to type. */
    void type() {
        if (what == null) return;
        for (Stage s : Stages.all()) {
            if (s.getWindowToken() != what.getWindowToken()) continue;
            Stages.use(s);
            s.focus(what);
        }
        what.selectAll().type();
    }

    private void how(Set<String> on) {
        letters = on.contains(LETTERS);
        words = on.contains(WORDS);
        pattern = on.contains(PATTERN);
        find(true);
    }

    private void show() {
        if (what == null) return;
        what.error(problem);
        boolean any = hits != null && hits.count() > 0;
        before.enabled(any);
        after.enabled(any);
        one.enabled(any && host.editable());
        all.enabled(any && host.editable());
        count.setText(says());
    }

    private String says() {
        if (text.isEmpty() || problem != null) return "";
        if (hits == null) return "Searching…";
        if (hits.count() == 0) return "Nothing found";
        int i = now();
        String n = Texts.number(hits.count()) + (hits.more ? "+" : "");
        return i < 0 ? n + " found" : Texts.number(i + 1) + " of " + n;
    }

    /** The hit that is selected, or -1. */
    private int now() {
        TextDoc d = host.doc();
        if (hits == null || d == null || d.text() != of) return -1;
        int i = hits.after(d.from());
        return i < hits.count() && hits.from(i) == d.from() && hits.to(i) == d.to() ? i : -1;
    }

    // Searching.

    /** The text is another one now. */
    void changed() {
        if (!active()) return;
        Work.never(again);
        Work.later(LATER, again);
    }

    /** The caret is somewhere else. */
    void moved() {
        if (count != null) count.setText(says());
    }

    private void stop() {
        Work.never(find);
        Work.never(again);
        if (running != null) running.stop();
        running = null;
    }

    private boolean ready() {
        problem = null;
        try {
            search = Search.of(text, letters, words, pattern, host.doc().end());
            return true;
        } catch (PatternSyntaxException e) {
            problem = "This pattern isn't complete or isn't right: " + e.getDescription();
            return false;
        }
    }

    private void find(boolean jump) {
        stop();
        TextDoc d = host.doc();
        if (d == null || text.isEmpty() || !ready()) {
            hits = null;
            host.hits(null, null);
            if (text.isEmpty()) problem = null;
            show();
            return;
        }
        Rope t = d.text();
        if (t != of) hits = null;
        Search s = search;
        running = Work.run(stop -> s.all(t, MOST, stop), h -> {
            hits = h;
            of = t;
            host.hits(h, t);
            if (jump && h.count() > 0) go(h.after(origin) % h.count());
            show();
        }, this::failed);
    }

    private void failed(Exception e) {
        problem = e instanceof Search.TooHard ? "This pattern takes too long in this text." : Say.why(e);
        show();
    }

    private void go(int i) {
        TextDoc d = host.doc();
        d.select(hits.from(i), hits.to(i));
        host.reveal(hits.to(i));
        show();
    }

    void next(boolean back) {
        TextDoc d = host.doc();
        if (d == null || !active()) return;
        if (hits != null && of == d.text()) {
            if (hits.count() == 0) return;
            int i = hits.after(d.from());
            if (back) i = (i + hits.count() - 1) % hits.count();
            else if (i < hits.count() && hits.from(i) == d.from() && (d.selected() || hits.to(i) == d.to())) i = (i + 1) % hits.count();
            else i %= hits.count();
            go(i);
            return;
        }
        origin = back ? Math.max(0, d.from() - 1) : d.to();
        find(true);
    }

    // Replacing.

    private void replace() {
        TextDoc d = host.doc();
        if (d == null || !active()) return;
        if (now() < 0) {
            next(false);
            return;
        }
        String s;
        try {
            search.check(with);
            s = search.replacement(d.text(), new Search.Hit(d.from(), d.to()), with);
        } catch (PatternSyntaxException e) {
            put.error(wrong(e));
            return;
        }
        d.replace(d.from(), d.to(), s, TextDoc.Kind.OTHER);
        origin = d.caret();
        find(true);
    }

    private static String wrong(PatternSyntaxException e) {
        String s = e.getDescription();
        return Character.toUpperCase(s.charAt(0)) + s.substring(1) + ".";
    }

    private void replaceAll() {
        TextDoc d = host.doc();
        if (d == null || !active() || !ready()) return;
        try {
            search.check(with);
        } catch (PatternSyntaxException e) {
            put.error(wrong(e));
            return;
        }
        stop();
        Rope t = d.text();
        Search s = search;
        String to = with;
        all.enabled(false);
        running = Work.run(stop -> {
            Edits e = s.replaceAll(t, 0, t.length(), to, stop);
            return new Object[] {e, e.count() == 0 ? t : e.apply(t)};
        }, r -> {
            Edits e = (Edits) r[0];
            if (e.count() == 0 || !d.adopt(t, (Rope) r[1], e, e.moved(d.caret(), false), e.moved(d.caret(), false))) {
                show();
                return;
            }
            Say.it(Texts.count(e.count(), "place", "places") + " replaced", "Undo", () -> {
                if (host.doc() == d && d.text() == r[1]) d.undo();
            });
            find(false);
        }, this::failed);
    }

    void closed() {
        stop();
    }
}
