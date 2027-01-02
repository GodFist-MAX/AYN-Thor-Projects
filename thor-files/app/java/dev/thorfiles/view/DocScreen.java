package dev.thorfiles.view;

import android.content.Intent;
import android.graphics.Rect;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.edit.Clip;
import dev.thorfiles.edit.Languages;
import dev.thorfiles.edit.PickBar;
import dev.thorfiles.edit.Search;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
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

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A book or another document: its text on top, and below it where one is, the chapters, a search, and how the text looks. */
final class DocScreen extends FileScreen {
    private static final String CHAPTERS = "chapters", FIND = "find", LOOK = "look", ABOUT = "about";
    private static final String SIZE = "doc.size", LETTERS = "doc.letters", PAPER = "doc.paper", LEADING = "doc.leading", NARROW = "doc.narrow";
    private static final String DEEPER = "\u2003\u2003\u2003\u2003\u2003\u2003\u2003\u2003\u2003\u2003\u2003\u2003";
    private static final int WHOLE = 1000, NORMAL = 17, MOST_BACK = 50;
    /** The place is written down when it has been the same for so long. */
    private static final long KEEP = 2000;

    /** Where the reader was before something led away from there. */
    private static final class Back {
        final int row;
        final float part;
        /** It was a link in the text, so the B button leads back. */
        final boolean link;

        Back(int row, float part, boolean link) {
            this.row = row;
            this.part = part;
            this.link = link;
        }
    }

    private final Prefs prefs = Prefs.of("view");
    private final Runnable keeps = this::keep;
    private final SeekPane<DocFind.Hit> seek = new SeekPane<>(new OfSearch());
    private final ArrayDeque<Back> back = new ArrayDeque<>();
    private StopSwitch opening;
    /** Counts the files that were opened, so that what comes late for an older one is known. */
    private int turn;
    private Spot held;
    private Doc doc;
    private DocPictures pictures;
    private long[] weights = {0};
    private long size = -1;
    private int row;
    private float part;
    private String problem;

    private FrameLayout stage;
    private DocView view;
    private PickBar pick;
    private Track slide;
    private Btn page, before, chapterBefore, chapterAfter, home;
    /** The place on the label of the button that goes back. */
    private Back goal;
    private Lines chapters;
    /** The chapter that is marked in the list. */
    private int now = -1;
    private boolean sliding;

    DocScreen(Opening what) {
        super(what, f -> FileKind.of(f.name) == FileKind.DOCUMENT);
        lists = false;
        opened();
    }

    /** What the background found out. */
    private static final class Found {
        Spot held;
        Documents all;
        long size;
        long[] weights;
        Places.Place place;
        boolean given;
    }

    @Override
    void opened() {
        shut();
        problem = null;
        back.clear();
        row = 0;
        part = 0;
        Spot s = spot();
        int mine = ++turn;
        Locale locale = Locale.getDefault();
        opening = Work.run(stop -> {
            Found f = new Found();
            f.held = s.hold();
            try {
                unlock(f.held, stop);
                FileItem i = f.held.source.stat(s.path, stop);
                f.size = i == null ? -1 : i.size;
                if (f.size == 0) throw new SourceException(SourceException.Kind.DAMAGED, "This file is empty.");
                f.all = read(f.held, locale, stop);
                if (f.all.doc != null && f.all.doc.blocks.isEmpty()) {
                    f.all.close();
                    throw new SourceException(SourceException.Kind.UNSUPPORTED, "There is nothing in this document that can be shown here.");
                }
                if (f.all.doc != null) f.weights = DocFind.weights(f.all.doc);
                f.place = Keep.places().get(s, f.size);
                f.given = true;
                Work.main(() -> there(f, mine));
            } finally {
                if (!f.given) f.held.release();
            }
            return f;
        }, f -> { }, e -> {
            problem = Say.why(e);
            build();
        });
        build();
    }

    /** Reads a document. A damaged one fails with words that the user understands. */
    static Documents read(Spot held, Locale locale, Stop stop) throws IOException {
        try {
            return Documents.open(held.source, held.path, Keep.GUESS, locale, stop);
        } catch (RuntimeException | StackOverflowError e) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This document is damaged, or isn't what its name says.", e);
        } catch (OutOfMemoryError e) {
            throw new SourceException(SourceException.Kind.TOO_BIG, "This document is too large for the memory of this device.", e);
        }
    }

    private static void give(Documents all, Spot held) {
        Work.run(() -> {
            try {
                all.close();
            } catch (IOException e) {
                // It was only read.
            }
        });
        held.release();
    }

    private void there(Found f, int of) {
        if (of != turn) {
            give(f.all, f.held);
            return;
        }
        if (f.all.doc == null) {
            give(f.all, f.held);
            problem = "This is a sheet, whatever its name says.";
            build();
            return;
        }
        held = f.held;
        size = f.size;
        doc = f.all.doc;
        weights = f.weights;
        if (f.place != null) {
            row = (int) (f.place.at / WHOLE);
            part = f.place.at % WHOLE / (float) WHOLE;
        }
        int dots = Math.max(Deck.context().getResources().getDisplayMetrics().widthPixels, 1920);
        pictures = new DocPictures(f.all, dots, name -> {
            if (view != null) view.came(name);
        });
        if (view != null) {
            view.place(doc, pictures, row, part);
        }
        seek.anew();
        build();
    }

    private void shut() {
        Work.never(keeps);
        keep();
        if (opening != null) opening.stop();
        if (pictures != null) pictures.close();
        pictures = null;
        doc = null;
        weights = new long[] {0};
        if (held != null) held.release();
        held = null;
    }

    private void keep() {
        if (doc == null || size < 0) return;
        if (view != null) {
            row = view.top();
            part = view.part();
        }
        long at = row * (long) WHOLE + Math.round(part * (WHOLE - 1));
        Keep.places().put(held, size, at == 0 ? null : new Places.Place(at, doc.blocks.size() * (long) WHOLE, System.currentTimeMillis(), null));
        Keep.write();
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), low = bottom == null ? k : Kit.of(bottom).pane(true);
        stage = new FrameLayout(k.context);
        view = new DocView(k, new OfView());
        look(prefs.number(SIZE, NORMAL));
        if (doc != null) view.place(doc, pictures, row, part);
        slide = new Track(low, "Place", null, v -> doc == null ? "" : v / 10 + " %", (v, done) -> slid(v, done)).range(0, WHOLE, 1);
        chapterBefore = low.iconButton(Icons.PREVIOUS, "Previous chapter", () -> chapter(-1));
        before = low.iconButton(Icons.CHEVRON_UP, "Previous page", () -> view.page(-1));
        page = low.mainButton(Icons.CHEVRON_DOWN, "Next page", () -> view.page(1));
        chapterAfter = low.iconButton(Icons.NEXT, "Next chapter", () -> chapter(1));
        home = low.button(Icons.UNDO, "Back", this::home);
        goal = null;
        LinearLayout keys = keys(low, page, Arrays.asList(chapterBefore, before), Arrays.asList(low.iconButton(Icons.SEARCH, "Find", this::find), chapterAfter));
        desk(low, top, bottom, stage, bar(low, bottom == null, slide, keys, home, low.iconButton(Icons.MORE, "Menu", this::menu)));
        build();
    }

    @Override
    void renamed() {
        if (held != null) held = new Spot(held.source, item().path);
        show();
    }

    @Override
    protected void arrange() {
        super.arrange();
        if (view != null) view.ring(!one() || bars);
    }

    private void build() {
        if (!there()) return;
        List<Tabs.Tab> all = new ArrayList<>();
        if (doc != null && !doc.chapters.isEmpty()) all.add(new Tabs.Tab(CHAPTERS, "Chapters", ViewIcons.CHAPTERS, this::chapters));
        if (doc != null) all.add(new Tabs.Tab(FIND, "Find", Icons.SEARCH, seek::make));
        all.add(new Tabs.Tab(LOOK, "Style", ViewIcons.LETTERS, this::looks));
        all.add(new Tabs.Tab(ABOUT, "About", Icons.INFO, this::about));
        tabs.set(all, tab != null ? tab : CHAPTERS);
        turned();
        show();
    }

    private void show() {
        if (!there()) return;
        Kit k = Kit.of(stage);
        name.setText(doc == null || doc.title.isEmpty() ? item().name : doc.title);
        boolean there = doc != null;
        if (there) {
            if (view.getParent() == null) {
                Kit.fill(stage, view);
                pick = new PickBar(k, stage);
                arrived(stage);
            }
        } else if (problem != null) {
            Kit.fill(stage, k.empty(Icons.WARNING, "This file can't be shown", problem, k.mainButton(Icons.OPEN_WITH, "Open with another app", this::elsewhere)));
            arrived(stage);
        } else {
            Kit.fill(stage, k.empty(Icons.BOOK, "Opening…", null, null));
        }
        slide.enabled(there);
        page.enabled(there);
        before.enabled(there);
        moved();
    }

    /** Another place shows. */
    private void moved() {
        if (!there()) return;
        if (doc == null) {
            chapterBefore.enabled(false);
            chapterAfter.enabled(false);
            home.setVisibility(View.GONE);
            note.setText(files().size() > 1 ? "File " + (at() + 1) + " of " + files().size() : "");
            return;
        }
        int at = view.top();
        int c = doc.chapterOf(view.atEnd() ? doc.blocks.size() - 1 : at + (view.part() > 0.9f ? 1 : 0));
        if (!sliding) slide.set(view.atEnd() ? WHOLE : Math.round(DocFind.through(weights, at, view.part()) * WHOLE));
        before.enabled(!view.atStart());
        page.enabled(!view.atEnd());
        chapterBefore.enabled(!doc.chapters.isEmpty() && !view.atStart());
        chapterAfter.enabled(c + 1 < doc.chapters.size());
        note.setText(c >= 0 ? doc.chapters.get(c).title : doc.author.isEmpty() ? item().name : doc.author);
        home.setVisibility(back.isEmpty() ? View.GONE : View.VISIBLE);
        if (!back.isEmpty() && back.peek() != goal) {
            goal = back.peek();
            home.label("Back to " + Math.round(DocFind.through(weights, goal.row, goal.part) * 100) + " %");
        }
        if (chapters != null && tabs.shows(CHAPTERS) && c != now) {
            int old = now;
            now = c;
            chapters.changed(old);
            chapters.changed(now);
            if (!chapters.hasFocus() && now >= 0) chapters.row(now);
        }
        Work.never(keeps);
        Work.later(KEEP, keeps);
    }

    @Override
    protected void turned() {
        if (!tabs.shows(CHAPTERS)) chapters = null;
        if (!tabs.shows(FIND)) seek.gone();
    }

    // Where to go.

    private void slid(long v, boolean done) {
        if (!sliding) remember(false);
        sliding = !done;
        float[] in = new float[1];
        int to = DocFind.at(weights, v / (double) WHOLE, in);
        view.place(to, in[0]);
        view.shown();
    }

    private void remember(boolean link) {
        back.push(new Back(view.top(), view.part(), link));
        while (back.size() > MOST_BACK) back.removeLast();
        changed();
    }

    private void home() {
        if (back.isEmpty()) return;
        Back b = back.pop();
        view.place(b.row, b.part);
        view.shown();
        changed();
    }

    private void to(int block) {
        view.place(block, 0);
        view.shown();
    }

    private void chapter(int way) {
        if (doc == null || doc.chapters.isEmpty()) return;
        int at = view.top(), c = doc.chapterOf(at);
        if (way < 0 && c >= 0 && (at > doc.chapters.get(c).block || view.part() > 0.3f)) to(doc.chapters.get(c).block);
        else if (way < 0) to(c > 0 ? doc.chapters.get(c - 1).block : 0);
        else if (c + 1 < doc.chapters.size()) to(doc.chapters.get(c + 1).block);
    }

    private void find() {
        if (doc == null) return;
        if (one() && !(bars && lists)) {
            lists = true;
            bars(true);
        }
        tabs.turnTo(FIND);
        seek.type();
    }

    private final class OfSearch implements SeekPane.Host<DocFind.Hit> {
        @Override
        public List<DocFind.Hit> find(Search search, int most, Stop stop) {
            Doc d = doc;
            return d == null ? new ArrayList<>() : DocFind.all(d, search, most, stop);
        }

        @Override
        public void found(List<DocFind.Hit> all, DocFind.Hit shown) {
            if (view != null) view.hits(all, shown);
        }

        @Override
        public void go(DocFind.Hit hit) {
            if (view != null) view.reveal(hit);
        }

        @Override
        public int first(List<DocFind.Hit> all) {
            int at = view == null ? row : view.top();
            for (int i = 0; i < all.size(); i++) if (all.get(i).row >= at) return i;
            return 0;
        }

        @Override
        public void bind(FoundRow r, DocFind.Hit hit) {
            int[] in = new int[2];
            String s = DocFind.around(hit, in);
            int c = doc.chapterOf(hit.row);
            r.set(s, in[0], in[1], (c < 0 ? "" : doc.chapters.get(c).title + "  ·  ") + Math.round(DocFind.through(weights, hit.row, 0) * 100) + " %");
        }

        @Override
        public boolean ready() {
            return doc != null;
        }
    }

    // What a finger or a button does in the text.

    private final class OfView implements DocView.Host {
        @Override
        public void link(String to) {
            follow(to);
        }

        @Override
        public void tapped() {
            DocScreen.this.tapped();
        }

        @Override
        public void picture(String name) {
            DocScreen.this.tapped();
        }

        @Override
        public void moved() {
            if (pick != null) pick.hide();
            DocScreen.this.moved();
        }

        @Override
        public void size(float sp, boolean done) {
            if (done) prefs.put(SIZE, Math.round(sp));
            look(done ? Math.round(sp) : sp);
            if (done && tabs != null && tabs.shows(LOOK)) tabs.fill();
        }

        @Override
        public void picked(Rect at) {
            changed();
            if (pick == null) return;
            if (at == null) {
                pick.hide();
                return;
            }
            pick.clear();
            pick.add(Icons.COPY, "Copy", DocScreen.this::copy);
            pick.add(ViewIcons.SELECT, "All", () -> view.selectAll());
            pick.more(Icons.SEARCH, "Find this", () -> seek());
            pick.show(at);
        }

        @Override
        public void choose() {
            DocScreen.this.choose();
        }

        @Override
        public boolean chapter(int way) {
            if (doc.chapters.isEmpty()) return false;
            DocScreen.this.chapter(way);
            return true;
        }
    }

    private void copy() {
        String s = view.text();
        view.clear();
        if (s.isEmpty()) return;
        Clip.put(s, spot());
        Say.it("Copied");
    }

    private void seek() {
        String s = Doc.oneLine(view.text());
        view.clear();
        find();
        if (!s.isEmpty()) seek.take(s);
    }

    /** What can be done with the rows that are marked with the controller. */
    private void choose() {
        Menu m = new Menu("Marked text");
        m.add(Icons.COPY, "Copy", Press.of(Press.Key.X), this::copy);
        Map<String, String> links = view.links();
        for (Map.Entry<String, String> l : links.entrySet()) {
            String words = Doc.oneLine(l.getValue());
            m.add(Icons.LINK, words.isEmpty() ? l.getKey() : words, () -> {
                view.clear();
                follow(l.getKey());
            });
        }
        m.line();
        m.add(ViewIcons.SELECT, "Mark all", () -> view.selectAll());
        m.show();
    }

    private void follow(String to) {
        if (to.startsWith("#")) {
            Integer at = doc.anchors.get(to);
            if (at == null && to.indexOf('#', 1) > 0) at = doc.anchors.get(to.substring(0, to.indexOf('#', 1) + 1));
            if (at == null && (to.length() == 1 || to.equals("#top"))) at = 0;
            if (at == null) {
                Say.it("This link leads to a place that isn't in the document.");
                return;
            }
            remember(true);
            to(Math.min(at, doc.blocks.size() - 1));
        } else if (to.startsWith("file:")) {
            Spot s = new Spot(source, to.substring(5));
            Work.run(stop -> {
                FileItem i = source.stat(s.path, stop);
                if (i == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "The link leads to " + s.path + ", and that isn't there.");
                return i;
            }, i -> Deck.openFile(s, i, new ArrayList<>()), Say::failed);
        } else {
            Ask a = new Ask("This link leads out of the document").icon(Icons.LINK).text("Another app opens it, and that may use the internet.").mono(to);
            if (Parts.follows(to)) a.main("Open", () -> Deck.start(new Intent(Intent.ACTION_VIEW, Uri.parse(to)), null));
            a.button("Copy the address", () -> Clip.put(to, spot())).cancel("Cancel").show();
        }
    }

    // The lists.

    private View chapters(Kit k) {
        now = doc.chapterOf(view.top());
        chapters = new Lines(k, new Names(k));
        if (now >= 0) chapters.row(now);
        return chapters;
    }

    private final class Names extends Lines.Adapter {
        private final Kit k;

        Names(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return doc == null ? 0 : doc.chapters.size();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, true);
        }

        @Override
        public View make(Kit k, int kind) {
            return k.row(null, "", null).compact(true);
        }

        @Override
        public void bind(View v, int i) {
            Doc.Chapter c = doc.chapters.get(i);
            ((Row) v).title(DEEPER.substring(0, 2 * Math.min(6, c.depth)) + c.title).end(Math.round(DocFind.through(weights, c.block, 0) * 100) + " %").marked(i == now).onIcon(null);
        }

        @Override
        public void click(int i) {
            remember(false);
            to(doc.chapters.get(i).block);
        }

        @Override
        public String hint(int i) {
            return "Go there";
        }

        @Override
        public String bubble(int i) {
            String s = doc.chapters.get(i).title;
            return s.length() > 24 ? s.substring(0, 24) + "…" : s;
        }
    }

    private void look(float sp) {
        Typeset.Letters letters = Typeset.Letters.valueOf(prefs.text(LETTERS, Typeset.Letters.PLAIN.name()));
        Paper.Kind paper = Paper.Kind.valueOf(prefs.text(PAPER, Paper.Kind.APP.name()));
        view.look(paper, letters, sp, prefs.number(LEADING, 13) / 10f, prefs.is(NARROW, true));
    }

    private void set(String key, String value) {
        prefs.put(key, value);
        look(prefs.number(SIZE, NORMAL));
    }

    private void size(int by) {
        if (doc == null) return;
        long v = Math.max((long) DocView.SMALLEST, Math.min((long) DocView.LARGEST, prefs.number(SIZE, NORMAL) + by));
        prefs.put(SIZE, v);
        look(v);
        if (tabs.shows(LOOK)) tabs.fill();
    }

    private View looks(Kit k) {
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        l.addView(k.slide("Text size", (long) DocView.SMALLEST, (long) DocView.LARGEST, 1, prefs.number(SIZE, NORMAL), Long::toString, (v, done) -> {
            if (done) prefs.put(SIZE, v);
            look(v);
        }));
        l.addView(k.choice("Font", null, new String[] {"Sans serif", "Serif", "Monospace"}, Typeset.Letters.valueOf(prefs.text(LETTERS, Typeset.Letters.PLAIN.name())).ordinal(),
                i -> set(LETTERS, Typeset.Letters.values()[i].name())));
        l.addView(k.choice("Paper", null, new String[] {"Like the app", "White", "Warm", "Dark", "Black"}, Paper.Kind.valueOf(prefs.text(PAPER, Paper.Kind.APP.name())).ordinal(),
                i -> set(PAPER, Paper.Kind.values()[i].name())));
        l.addView(k.slide("Line spacing", 10, 20, 1, prefs.number(LEADING, 13), v -> v / 10 + "." + v % 10, (v, done) -> {
            if (!done) return;
            prefs.put(LEADING, v);
            look(prefs.number(SIZE, NORMAL));
        }));
        l.addView(k.toggle("Short lines", "Easier to read than lines across the whole display", prefs.is(NARROW, true), on -> {
            prefs.put(NARROW, on);
            look(prefs.number(SIZE, NORMAL));
        }));
        return k.scroll(l);
    }

    private View about(Kit k) {
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        FileItem f = item();
        if (doc != null && !doc.title.isEmpty()) fact(k, l, "Title", doc.title);
        if (doc != null && !doc.author.isEmpty()) fact(k, l, "By", doc.author);
        fact(k, l, "File", f.name + "  ·  " + Texts.size(f.size));
        if (doc != null && (doc.cut || !doc.missing.isEmpty())) {
            l.addView(k.pad(k.text(Type.LABEL, "Not shown here"), 14, 6));
            for (String s : doc.missing) l.addView(k.row(Icons.INFO, s, null));
            if (doc.cut) l.addView(k.row(Icons.WARNING, "The end, because the document is too long", null));
        }
        if (Languages.knows(f.name)) l.addView(k.link(Icons.EDIT, "Edit as text", null, () -> Deck.editFile(spot(), f)));
        links(k, l);
        return k.scroll(l);
    }

    private static void fact(Kit k, LinearLayout l, String name, String value) {
        l.addView(k.row(null, value, name));
    }

    // The controller.

    @Override
    protected boolean key(KeyEvent e) {
        if (e.isCtrlPressed() && e.getKeyCode() == KeyEvent.KEYCODE_F && doc != null) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) find();
            return true;
        }
        return doc != null && view != null && view.isShown() && view.key(e);
    }

    @Override
    protected boolean repeats(Press.Key k) {
        return k == Press.Key.X;
    }

    @Override
    protected boolean press(Press p) {
        if (doc == null || view == null) return super.press(p);
        if (p.is(Press.Key.X)) {
            if (!view.marking()) view.page(1);
            else if (!p.again) copy();
        } else if (p.same(Press.second(Press.Key.X))) {
            view.page(-1);
        } else if (p.same(Press.second(Press.Key.L1))) {
            size(-1);
        } else if (p.same(Press.second(Press.Key.R1))) {
            size(1);
        } else if (p.same(Press.second(Press.Key.Y))) {
            if (!p.again) find();
        } else {
            return super.press(p);
        }
        return true;
    }

    @Override
    protected boolean back() {
        if (view != null && view.selected()) {
            view.clear();
            return false;
        }
        if (!super.back()) return false;
        if (view == null || doc == null || back.isEmpty() || !back.peek().link) return true;
        home();
        return false;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (view != null && view.marking()) return second ? Hints.of("↕", "More") : Hints.of("X", "Copy", "B", "Done");
        if (second) return Hints.of("↕", "Chapter", "X", "Previous page", "L1/R1", "Smaller, larger", "Y", "Find");
        List<Hints.Hint> all = hintsFor("Next page", " file");
        if (!back.isEmpty() && back.peek().link) all.addAll(0, Hints.of("B", "Back from the link"));
        return all;
    }

    @Override
    protected View first(boolean second) {
        return doc == null ? null : second ? page : view;
    }

    // Its life.

    @Override
    protected String title() {
        return doc == null || doc.title.isEmpty() ? super.title() : doc.title;
    }

    @Override
    protected String save() {
        keep();
        return "doc";
    }

    @Override
    protected void detach() {
        keep();
        super.detach();
        seek.gone();
        stage = null;
        view = null;
        pick = null;
        chapters = null;
    }

    @Override
    protected void closed() {
        super.closed();
        turn++;
        seek.closed();
        shut();
    }
}
