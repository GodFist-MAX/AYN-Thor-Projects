package dev.thorfiles.view;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.edit.LineEnd;
import dev.thorfiles.edit.Search;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.PatternSyntaxException;

/** Finds words in what a viewer shows: what to look for, how, and a list of all places where it is. */
final class SeekPane<H> {
    interface Host<H> {
        /** All places, but not more than so many. Runs in the background. */
        List<H> find(Search search, int most, Stop stop) throws IOException;

        /** Draws them, one of them in another color, or none. */
        void found(List<H> all, H shown);

        /** Brings one into sight. */
        void go(H hit);

        /** The number of the first one that doesn't lie before what shows now. */
        int first(List<H> all);

        /** One line of the list. */
        void bind(FoundRow row, H hit);

        /** There is something to search in. */
        boolean ready();
    }

    private static final int MOST = 5000;
    private static final long SOON = 250;
    private static final String LETTERS = "letters", WORDS = "words", PATTERN = "pattern";

    private final Host<H> host;
    private final Runnable find = () -> find(true);
    private String text = "", problem;
    private boolean letters, words, pattern;
    private List<H> hits;
    /** The one that shows, or -1. */
    private int now = -1;
    private StopSwitch running;

    private Field what;
    private TextView count;
    private Btn before, after;
    private Lines list;

    SeekPane(Host<H> host) {
        this.host = host;
    }

    boolean active() {
        return !text.isEmpty();
    }

    // The views.

    View make(Kit k) {
        what = k.field("Find", text).onChange(s -> {
            if (s.equals(text)) return;
            text = s;
            Work.never(find);
            Work.later(SOON, find);
        }).onDone(() -> next(false));
        Chips how = k.chips(true, this::how);
        how.add(LETTERS, "Aa", null, letters).add(WORDS, "Whole words", null, words).add(PATTERN, "Pattern .*", null, pattern);
        count = k.text(Type.BODY, "", k.look.dim);
        before = k.iconButton(Icons.CHEVRON_UP, "The one before", () -> next(true));
        after = k.iconButton(Icons.CHEVRON_DOWN, "The next one", () -> next(false));
        LinearLayout head = k.column(what, k.gap(8), k.line(k.grow(how), count, k.gap(6), before, after));
        k.pad(head, 14, 2);
        list = new Lines(k, new Places(k));
        show();
        if (now >= 0) list.row(now);
        return k.column(head, k.growDown(list));
    }

    void gone() {
        what = null;
        count = null;
        before = after = null;
        list = null;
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

    /** Looks for this. */
    void take(String s) {
        text = s;
        pattern = false;
        if (what != null) what.set(s);
        find(true);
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
        boolean any = hits != null && !hits.isEmpty();
        before.enabled(any);
        after.enabled(any);
        count.setText(says());
        list.changed();
    }

    private String says() {
        if (text.isEmpty() || problem != null) return "";
        if (hits == null) return "Searching…";
        if (hits.isEmpty()) return "Nothing found";
        String n = Texts.number(hits.size()) + (hits.size() >= MOST ? "+" : "");
        return now < 0 ? n : Texts.number(now + 1) + " of " + n;
    }

    private final class Places extends Lines.Adapter {
        private final Kit k;

        Places(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return hits == null ? 0 : hits.size();
        }

        @Override
        public int height(int kind, int width) {
            return FoundRow.height(k);
        }

        @Override
        public View make(Kit k, int kind) {
            return new FoundRow(k);
        }

        @Override
        public void bind(View v, int i) {
            FoundRow r = (FoundRow) v;
            host.bind(r, hits.get(i));
            r.now(i == now);
        }

        @Override
        public void click(int i) {
            go(i);
        }

        @Override
        public String hint(int i) {
            return "Go there";
        }
    }

    // Searching.

    /** Something else shows now, and the search starts anew in it. */
    void anew() {
        hits = null;
        now = -1;
        if (active()) find(false);
        else show();
    }

    private void stop() {
        Work.never(find);
        if (running != null) running.stop();
        running = null;
    }

    private void find(boolean jump) {
        stop();
        problem = null;
        hits = null;
        now = -1;
        if (text.isEmpty() || !host.ready()) {
            host.found(Collections.emptyList(), null);
            show();
            return;
        }
        Search s;
        try {
            s = Search.of(text, letters, words, pattern, LineEnd.LF);
        } catch (PatternSyntaxException e) {
            problem = "This pattern isn't complete or isn't right: " + e.getDescription();
            host.found(Collections.emptyList(), null);
            show();
            return;
        }
        show();
        running = Work.run(stop -> host.find(s, MOST, stop), all -> {
            hits = new ArrayList<>(all);
            if (jump && !hits.isEmpty()) go(host.first(hits) % hits.size());
            else host.found(hits, null);
            show();
            if (list != null && now >= 0) list.row(now);
        }, e -> {
            problem = e instanceof Search.TooHard ? "This pattern takes too long here." : Say.why(e);
            host.found(Collections.emptyList(), null);
            show();
        });
    }

    private void go(int i) {
        int old = now;
        now = i;
        host.found(hits, hits.get(i));
        host.go(hits.get(i));
        if (list == null) return;
        count.setText(says());
        list.changed(old);
        list.changed(now);
    }

    void next(boolean back) {
        if (hits == null || hits.isEmpty()) return;
        int n = hits.size(), first = host.first(hits);
        int i = now >= 0 ? now + (back ? -1 : 1) : back ? first - 1 : first;
        go((i + n) % n);
        if (list != null) list.row(now);
    }

    void closed() {
        stop();
    }
}
