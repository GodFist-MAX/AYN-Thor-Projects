package dev.thorfiles.edit;

import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;
import dev.thorfiles.view.Boxes;
import dev.thorfiles.view.DeskScreen;
import dev.thorfiles.view.Keep;
import dev.thorfiles.view.Tabs;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Two texts next to each other on top, and the list of what is different below. */
final class CompareScreen extends DeskScreen {
    private static final String CHANGES = "changes", OPTIONS = "options";
    private static final String WRAP = "compare.wrap", SIZE = "compare.size", ALL = "compare.all", SPACES = "compare.spaces", LETTERS = "compare.letters", EMPTY = "compare.empty";
    private static final int AROUND = 3;

    /** One of the two texts: a file, or what is in the editor right now. */
    static final class Side {
        final String name;
        Spot spot;
        private final Rope now;
        private Spot held;
        private EditFile file;
        private Rope text;

        Side(Spot spot) {
            this(spot.name(), spot, null);
        }

        Side(String name, Rope now) {
            this(name, null, now);
        }

        private Side(String name, Spot spot, Rope now) {
            this.name = name;
            this.spot = spot;
            this.now = now;
        }

        /** The same one before it was read. */
        private Side anew() {
            return new Side(name, spot, now);
        }

        private void load(Stop stop) throws IOException {
            if (now != null) {
                text = now;
                return;
            }
            held = spot.hold();
            file = Deck.ask(held.source, () -> EditFile.open(held.source, held.path, Drafts.folder(), Drafts.KEYS, null, Keep.GUESS, null, stop), stop);
            text = file.doc.text();
        }

        private void close() {
            if (file != null) file.close(false);
            if (held != null) held.release();
            file = null;
            held = null;
        }

        private String where() {
            return spot == null ? "What you wrote, not saved yet" : spot.source.name() + FilePath.parent(spot.path);
        }

        /** Its file has another path now, which can be in a private place. What was read of it stays. */
        private void follow(String source, String from, String toSource, String to) {
            if (spot == null) return;
            String was = spot.save(), now = Spot.moved(was, source, from, toSource, to);
            if (now.equals(was)) return;
            try {
                spot = Spot.parse(now);
            } catch (IOException e) {
                // It went where nobody can reach it.
            }
        }

        private boolean in(String source) {
            return spot != null && spot.isIn(source);
        }

        private boolean isPrivate() {
            return spot != null && spot.isPrivate();
        }
    }

    private final Prefs prefs = Prefs.of("view");
    private final Closeable events;
    private Side a, b;
    private boolean loaded, loading;
    private String problem;
    private StopSwitch working;
    /** Counts what is worked on, so that what comes late for something older is known. */
    private int turn;
    private Compare.Options options;
    private Compare.Rows rows;
    /** The difference that is looked at. */
    private int at;

    private FrameLayout body;
    private LinearLayout page;
    private TextView nameA, nameB;
    private CompareView view;
    private Btn before, next;
    private Lines list;

    CompareScreen(Side a, Side b) {
        this.a = a;
        this.b = b;
        events = Events.listen(new Events.Listener() {
            @Override
            public void locked(String id) {
                Work.main(() -> {
                    if (isOpen() && (CompareScreen.this.a.in(id) || CompareScreen.this.b.in(id))) close();
                });
            }

            @Override
            public void moved(String source, String from, String toSource, String to) {
                Work.main(() -> {
                    CompareScreen.this.a.follow(source, from, toSource, to);
                    CompareScreen.this.b.follow(source, from, toSource, to);
                    CompareScreen.this.changed();
                });
            }
        });
        load();
    }

    // ---------- work ----------

    private static final class Done {
        final Compare.Options options;
        final Compare.Rows rows;

        Done(Compare.Options options, Compare.Rows rows) {
            this.options = options;
            this.rows = rows;
        }
    }

    /** Reads both again. What shows until then stays as it is, with its files open, because its lines are still read from them. */
    private void load() {
        if (working != null) working.stop();
        int mine = ++turn;
        problem = null;
        loading = true;
        Side x = a.anew(), y = b.anew();
        Compare.Options o = chosen();
        int around = around();
        working = Work.run(stop -> {
            Done d;
            try {
                x.load(stop);
                y.load(stop);
                d = compared(x.text, y.text, o, around, stop);
            } catch (IOException | RuntimeException | Error e) {
                x.close();
                y.close();
                throw e;
            }
            Work.main(() -> there(x, y, d, mine));
            return null;
        }, r -> { }, e -> failed(e, mine));
        build();
    }

    private void there(Side x, Side y, Done d, int of) {
        if (of != turn) {
            x.close();
            y.close();
            return;
        }
        Side p = a, q = b;
        a = x;
        b = y;
        loaded = true;
        loading = false;
        show(d);
        p.close();
        q.close();
    }

    private void failed(Exception e, int of) {
        if (of != turn) return;
        loading = false;
        problem = e instanceof EditFile.NotText ? "One of the two isn't a text." : e instanceof EditFile.TooLarge ? "One of the two is too large to compare." : Say.why(e);
        rows = null;
        build();
    }

    /** Compares them in another way. */
    private void compare() {
        if (!loaded || loading) {
            load();
            return;
        }
        if (working != null) working.stop();
        int mine = ++turn, around = around();
        Rope x = a.text, y = b.text;
        Compare.Options o = chosen();
        working = Work.run(stop -> compared(x, y, o, around, stop), this::show, e -> failed(e, mine));
    }

    private Compare.Options chosen() {
        Compare.Options o = new Compare.Options();
        o.spaces = prefs.is(SPACES, false);
        o.letters = prefs.is(LETTERS, false);
        o.emptyLines = prefs.is(EMPTY, false);
        return o;
    }

    private int around() {
        return prefs.is(ALL, false) ? -1 : AROUND;
    }

    private static Done compared(Rope x, Rope y, Compare.Options o, int around, Stop stop) throws IOException {
        return new Done(o, Compare.rows(x, y, Compare.lines(x, y, o, stop), around, stop));
    }

    private void show(Done d) {
        boolean first = rows == null;
        options = d.options;
        rows = d.rows;
        put();
        build();
        if (first) begin();
    }

    private void put() {
        if (view != null && rows != null) view.set(a.text, b.text, rows, options);
    }

    private void swap() {
        Side x = a;
        a = b;
        b = x;
        rows = null;
        compare();
        build();
    }

    // ---------- the views ----------

    @Override
    protected void attach(ViewGroup above, ViewGroup below) {
        Kit k = Kit.of(above), low = below == null ? k : Kit.of(below).pane(true);
        body = new FrameLayout(k.context);
        body.setBackgroundColor(k.look.ground);
        view = new CompareView(k, new OfView());
        view.look(prefs.is(WRAP, true), prefs.number(SIZE, Math.round(CodeView.NORMAL * 2)) / 2f);
        nameA = head(k);
        nameB = head(k);
        LinearLayout names = k.line(k.grow(nameA), k.grow(nameB));
        names.setBackgroundColor(k.look.bar);
        page = k.column(names, k.growDown(view));
        put();
        before = low.iconButton(Icons.UP, "Previous difference", () -> go(-1));
        next = low.mainButton(Icons.DOWN, below == null ? "Next" : "Next difference", () -> go(1));
        Btn other = low.iconButton(Icons.SWAP, "Swap the two sides", this::swap), more = low.iconButton(Icons.MORE, "Menu", this::menu);
        desk(low, above, below, body, bar(low, below == null, null, keys(low, next, Arrays.asList(before), Arrays.asList(other, more)), null));
        build();
        if (rows != null) begin();
    }

    @Override
    protected void arrange() {
        super.arrange();
        if (view == null) return;
        view.ring(!one() || bars);
        frame(view);
    }

    /** Goes to the difference that was looked at, or to the first one, as soon as the view has its size. */
    private void begin() {
        if (view == null) return;
        CompareView v = view;
        v.post(() -> {
            if (v == view && rows != null) view.jump(Math.min(at, rows.hunks.length - 1));
        });
    }

    private static TextView head(Kit k) {
        TextView t = k.text(Type.LABEL, "");
        t.setMaxLines(2);
        k.pad(t, 12, 5);
        return t;
    }

    private void build() {
        if (!there()) return;
        Kit k = Kit.of(body);
        nameA.setText(a.name);
        nameB.setText(b.name);
        List<Tabs.Tab> all = new ArrayList<>();
        if (rows != null && rows.hunks.length > 0) all.add(new Tabs.Tab(CHANGES, "Differences", Icons.LIST, this::changes));
        all.add(new Tabs.Tab(OPTIONS, "Options", Icons.SETTINGS, this::options));
        tabs.set(all, tab != null ? tab : CHANGES);
        if (problem != null) {
            Kit.fill(body, k.empty(Icons.COMPARE, "They can't be compared", problem, null));
        } else if (rows == null) {
            Kit.fill(body, k.empty(Icons.COMPARE, "Comparing…", null, null));
        } else if (rows.hunks.length == 0) {
            Kit.fill(body, k.empty(Icons.CHECK, "No difference", same(), null));
        } else if (page.getParent() == null) {
            Kit.fill(body, page);
            arrived(body);
        }
        note();
        changed();
    }

    /** What is different although every line is the same. */
    private String same() {
        StringBuilder s = new StringBuilder(options.spaces || options.letters || options.emptyLines ? "Apart from what the options ignore, the two texts are the same." : "Every line of the two texts is the same.");
        if (a.file != null && b.file != null) {
            if (a.file.doc.end() != b.file.doc.end()) s.append("\n\nLine endings: ").append(a.file.doc.end().label).append(" in the first, ").append(b.file.doc.end().label).append(" in the second.");
            if (!a.file.doc.encoding().equals(b.file.doc.encoding())) s.append("\n\nEncoding: ").append(a.file.doc.encoding().label()).append(" in the first, ").append(b.file.doc.encoding().label()).append(" in the second.");
        }
        return s.toString();
    }

    private void note() {
        if (!there()) return;
        int n = rows == null ? 0 : rows.hunks.length, now = view.now();
        name.setText(problem != null ? "Compare" : rows == null ? "Comparing…" : n == 0 ? "No difference" : Texts.count(n, "difference", "differences"));
        note.setText(n == 0 || now < 0 ? a.name.equals(b.name) ? a.name : a.name + " and " + b.name : Texts.number(now + 1) + " of " + Texts.number(n) + "  ·  " + lines(rows.of.get(now)));
        before.enabled(n > 0 && now > 0);
        next.enabled(n > 0 && now < n - 1);
    }

    private static String lines(int from, int to) {
        return to - from == 1 ? "line " + Texts.number(from + 1) : "lines " + Texts.number(from + 1) + "–" + Texts.number(to);
    }

    private static String lines(Compare.Hunk h) {
        if (h.aFrom == h.aTo) return "only in the second, " + lines(h.bFrom, h.bTo);
        if (h.bFrom == h.bTo) return "only in the first, " + lines(h.aFrom, h.aTo);
        String x = lines(h.aFrom, h.aTo), y = lines(h.bFrom, h.bTo);
        return x.equals(y) ? x : x + " and " + y;
    }

    @Override
    protected void turned() {
        if (!tabs.shows(CHANGES)) list = null;
    }

    private View changes(Kit k) {
        list = new Lines(k, new Changes(k));
        if (view.now() >= 0) list.row(view.now());
        return list;
    }

    private final class Changes extends Lines.Adapter {
        private final Kit k;

        Changes(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return rows == null ? 0 : rows.hunks.length;
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, false);
        }

        @Override
        public View make(Kit k, int kind) {
            return k.row(null, "", "");
        }

        @Override
        public void bind(View v, int i) {
            Compare.Hunk h = rows.of.get(i);
            boolean added = h.aFrom == h.aTo, gone = h.bFrom == h.bTo;
            Icon icon = added ? Icons.PLUS : gone ? Icons.MINUS : Icons.EDIT;
            String s = lines(h);
            ((Row) v).icon(icon, added ? k.look.good : gone ? k.look.bad : k.look.text).title(sample(h)).note(Character.toUpperCase(s.charAt(0)) + s.substring(1)).marked(i == view.now()).onIcon(null);
        }

        @Override
        public void click(int i) {
            view.jump(i);
        }

        @Override
        public String hint(int i) {
            return "Show it";
        }
    }

    /** The first line of a difference that has something to read. */
    private String sample(Compare.Hunk h) {
        boolean second = h.bFrom < h.bTo;
        Rope t = second ? b.text : a.text;
        for (int i = second ? h.bFrom : h.aFrom, end = Math.min(i + 20, second ? h.bTo : h.aTo); i < end; i++) {
            int from = t.lineStart(i);
            String s = t.text(from, Math.min(t.lineEnd(i), from + 300)).trim();
            if (!s.isEmpty()) return s;
        }
        return h.bTo - h.bFrom + h.aTo - h.aFrom == 1 ? "An empty line" : "Empty lines";
    }

    private View options(Kit k) {
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        l.addView(k.toggle("Show all lines", "Otherwise equal lines are hidden", prefs.is(ALL, false), on -> count(ALL, on)));
        l.addView(k.toggle("Ignore spaces", null, prefs.is(SPACES, false), on -> count(SPACES, on)));
        l.addView(k.toggle("Ignore upper and lower case", null, prefs.is(LETTERS, false), on -> count(LETTERS, on)));
        l.addView(k.toggle("Ignore empty lines", null, prefs.is(EMPTY, false), on -> count(EMPTY, on)));
        l.addView(k.toggle("Wrap long lines", "Otherwise they run past the edge, and you scroll sideways", prefs.is(WRAP, true), on -> {
            prefs.put(WRAP, on);
            look();
        }));
        l.addView(k.slide("Text size", Math.round(CodeView.LEAST * 2), Math.round(CodeView.MOST * 2), 1, prefs.number(SIZE, Math.round(CodeView.NORMAL * 2)),
                v -> v % 2 == 0 ? Long.toString(v / 2) : v / 2 + ".5", (v, done) -> {
                    if (done) prefs.put(SIZE, v);
                    view.look(prefs.is(WRAP, true), v / 2f);
                }));
        l.addView(side(k, a, "First: "));
        l.addView(side(k, b, "Second: "));
        return k.scroll(l);
    }

    private View side(Kit k, Side s, String which) {
        return s.spot == null ? k.row(Icons.EDIT, which + s.name, s.where()) : k.link(Icons.EDIT, which + s.name, s.where(), () -> edit(s, s == a ? line(false) : line(true)));
    }

    private void count(String what, boolean on) {
        prefs.put(what, on);
        compare();
    }

    private void look() {
        view.look(prefs.is(WRAP, true), prefs.number(SIZE, Math.round(CodeView.NORMAL * 2)) / 2f);
    }

    private final class OfView implements CompareView.Host {
        private int marked = -1;

        @Override
        public void moved() {
            note();
            int now = view.now();
            if (now >= 0) at = now;
            if (list == null || now == marked) return;
            list.changed(marked);
            marked = now;
            list.changed(now);
            if (!list.hasFocus() && now >= 0) list.row(now);
        }

        @Override
        public void next() {
            go(1);
        }

        @Override
        public void hold(boolean second, int line) {
            Side s = second ? b : a;
            String text = s.text.line(line);
            Menu m = new Menu(s.name).note("Line " + Texts.number(line + 1)).icon(Icons.TEXT, Kit.of(body).look.dim);
            m.add(Icons.COPY, "Copy this line", () -> Clip.put(text, a.isPrivate() ? a.spot : b.spot));
            if (s.spot != null) m.add(Icons.EDIT, "Edit here", () -> edit(s, line));
            Boxes.show(m, a.isPrivate() ? a.spot : b.spot);
        }

        @Override
        public void size(float sp) {
            prefs.put(SIZE, Math.round(sp * 2));
            if (tabs.shows(OPTIONS)) tabs.fill();
        }
    }

    // ---------- moving and editing ----------

    private void go(int by) {
        if (rows == null || view == null) return;
        int to = view.now() + by;
        if (to >= 0 && to < rows.hunks.length) view.jump(to);
    }

    /** Where the editor begins: at the difference that is looked at. */
    private int line(boolean second) {
        int now = view == null || rows == null ? -1 : view.now();
        if (now < 0) return 0;
        Compare.Hunk h = rows.of.get(now);
        return second ? h.bFrom : h.aFrom;
    }

    private void edit(Side s, int line) {
        Deck.open(new EditScreen(s.spot, line));
    }

    private void menu() {
        Menu m = new Menu("Compare").icon(Icons.COMPARE, Kit.of(body).look.dim);
        m.check("Show all lines", prefs.is(ALL, false), () -> turn(ALL));
        m.check("Ignore spaces", prefs.is(SPACES, false), () -> turn(SPACES));
        m.check("Ignore upper and lower case", prefs.is(LETTERS, false), () -> turn(LETTERS));
        m.check("Ignore empty lines", prefs.is(EMPTY, false), () -> turn(EMPTY));
        m.line().add(Icons.SWAP, "Swap the two sides", this::swap);
        if (a.spot != null) m.add(Icons.EDIT, "Edit the first one", () -> edit(a, line(false)));
        if (b.spot != null) m.add(Icons.EDIT, "Edit the second one", () -> edit(b, line(true)));
        m.add(Icons.REFRESH, "Reload both", this::load);
        m.show();
    }

    private void turn(String what) {
        count(what, !prefs.is(what, false));
        if (tabs.shows(OPTIONS)) tabs.fill();
    }

    @Override
    protected boolean key(KeyEvent e) {
        return view != null && view.isShown() && view.key(e);
    }

    @Override
    protected boolean press(Press p) {
        if (p.is(Press.Key.R1)) go(1);
        else if (p.is(Press.Key.L1)) go(-1);
        else if (p.is(Press.Key.X) && !p.again) turn(ALL);
        else if (p.is(Press.Key.Y) && !p.again) menu();
        else return super.press(p);
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return second ? super.hints(true) : hintsWith("L1/R1", "Difference", "X", prefs.is(ALL, false) ? "Hide equal lines" : "Show all lines", "Y", "Menu");
    }

    @Override
    protected View first(boolean second) {
        return second || page == null || page.getParent() == null ? null : view;
    }

    // ---------- its life ----------

    @Override
    protected String title() {
        return a.name.equals(b.name) ? a.name : a.name + " and " + b.name;
    }

    @Override
    protected Spot spot() {
        return a.spot != null ? a.spot : b.spot;
    }

    @Override
    protected boolean isPrivate() {
        return a.isPrivate() || b.isPrivate();
    }

    /** One of the files may have been edited in the meantime. */
    @Override
    protected void covered(boolean now) {
        if (now || !loaded) return;
        EditFile x = a.file, y = b.file;
        int of = turn;
        Work.run(stop -> x != null && x.now(stop) == EditFile.Now.CHANGED || y != null && y.now(stop) == EditFile.Now.CHANGED, other -> {
            if (other && of == turn) load();
        }, e -> { });
    }

    @Override
    protected void detach() {
        super.detach();
        body = null;
        page = null;
        view = null;
        list = null;
    }

    @Override
    protected void closed() {
        turn++;
        if (working != null) working.stop();
        a.close();
        b.close();
        try {
            events.close();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
