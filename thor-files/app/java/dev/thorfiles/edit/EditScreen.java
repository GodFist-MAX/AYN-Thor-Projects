package dev.thorfiles.edit;

import android.graphics.Rect;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;
import dev.thorfiles.view.DeskScreen;
import dev.thorfiles.view.Keep;
import dev.thorfiles.view.Places;
import dev.thorfiles.view.Tabs;
import dev.thorfiles.view.ViewIcons;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Reads and writes text and code: the text on top, and below it keys, search, outline and options. */
final class EditScreen extends DeskScreen {
    static final String STATE = "edit";
    private static final String KEYS = "keys", FIND = "find", OUTLINE = "outline", OPTIONS = "options";
    private static final String WRAP = "text.wrap", NUMBERS = "text.numbers", SIZE = "text.size";
    /** A part of a text that is still being read shows from this length on. */
    private static final int ENOUGH = 20_000;
    /** Longer texts are changed as a whole on another thread. */
    private static final int LONG = 2_000_000;
    private static final Executor COLORS = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "colors");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final Highlighter.Later SCREEN = (r, ms) -> Work.later(ms, r);
    private static final List<EditScreen> OPEN = new ArrayList<>();

    private final Prefs prefs = Prefs.of("view");
    private final FindPane find = new FindPane(new OfFind());
    private final Closeable events;
    private final Runnable look = this::look;
    private final TextDoc.Watcher watcher = new OfText();
    private String called;
    /** Null for a text whose file can't be reached any more. */
    private Spot spot;
    private EditFile.Left left;

    private StopSwitch opening;
    /** Counts the texts that were opened, so that what comes late for an older one is known. */
    private int turn;
    private Spot held;
    private EditFile file;
    private TextDoc doc;
    private Typing typing;
    private Highlighter colors;
    private Syntax syntax = Syntax.NONE, picked;
    private List<Highlighter.Symbol> symbols = Collections.emptyList();
    /** Where the text was, for when its views are built again or the file is read again. */
    private int top, caret;
    private boolean placed;
    /** The line to begin at, or -1. */
    private int start = -1;
    private String problem;
    private boolean notText, tooLarge;
    private double part = -1;

    private boolean selects, told, drop, closeThen;
    /** Another screen lies over it. */
    private boolean covered;
    /** It is about to ask what to do with the changes. */
    private boolean asking;
    private StopSwitch saving;

    private FrameLayout stage, body;
    private LinearLayout page;
    private CodeView view;
    private CodeKeys keys, strip;
    private PickBar pick;
    private Btn undo, redo, save;
    private Lines outline;
    private boolean keyboard;

    /** Whether the editor is meant, and not a viewer for the same kind of file. */
    static boolean wants(Opening what) {
        return what.edit || what.state != null && what.state.startsWith(STATE);
    }

    EditScreen(Opening what) {
        this(what.file, what.item.name);
        place(what.state);
        open(null);
    }

    /** Opens a file at a line. */
    EditScreen(Spot spot, int line) {
        this(spot, spot.name());
        start = line;
        open(null);
    }

    /** Goes on with a text from before. */
    EditScreen(Spot spot, EditFile.Left left) {
        this(spot, left.name);
        this.left = left;
        open(null);
    }

    private EditScreen(Spot spot, String called) {
        this.spot = spot;
        this.called = called;
        lists = false;
        OPEN.add(this);
        events = Events.listen(new Events.Listener() {
            @Override
            public void changed(String id, String folder) {
                Work.main(() -> {
                    if (EditScreen.this.spot == null || !id.equals(EditScreen.this.spot.source.id()) || !folder.equals(FilePath.parent(EditScreen.this.spot.path))) return;
                    Work.never(look);
                    Work.later(500, look);
                });
            }

            @Override
            public void moved(String source, String from, String toSource, String to) {
                Work.main(() -> follow(source, from, toSource, to));
            }
        });
    }

    /** The app is in front again. */
    static void appShows() {
        for (EditScreen s : OPEN) s.look();
    }

    /** Android may end the app from now on. */
    static void appHides() {
        for (EditScreen s : OPEN) {
            if (s.file != null) s.file.keeping();
            s.keepPlace();
        }
        EditFile.settle();
    }

    // ---------- opening ----------

    private static final class Found {
        Spot held;
        EditFile file;
        Places.Place place;
        /** Why unsaved text of this file didn't come back. */
        IOException lost;
    }

    private void open(Encoding as) {
        int mine = ++turn;
        problem = null;
        notText = tooLarge = false;
        part = 0;
        Spot s = spot;
        EditFile.Left l = left;
        opening = Work.run(stop -> {
            Found f = new Found();
            try {
                f.held = s == null ? null : s.hold();
                // Unsaved text lies in the app itself, so nothing else here would find out that its place is locked.
                if (f.held != null) Reach.check(f.held, Deck::ask, stop);
                if (f.held != null && l != null) Reach.checkArchive(f.held, Deck::ask, stop);
                if (as == null) bring(f, l != null ? Collections.singletonList(l) : before(f.held, stop), stop);
                if (f.held == null && f.file == null) throw new SourceException(SourceException.Kind.DAMAGED, "This unsaved text can't be read any more.", f.lost);
                if (f.file == null) f.file = EditFile.open(f.held.source, s.path, Drafts.folder(), Drafts.KEYS, as, Keep.GUESS, (done, total, soFar) -> Work.main(() -> part(mine, done, total, soFar)), stop);
                if (f.held != null && f.file.size() >= 0) f.place = Keep.places().get(s, f.file.size());
            } catch (IOException | RuntimeException | Error e) {
                if (f.held != null) f.held.release();
                throw e;
            }
            Work.main(() -> there(f, mine));
            return f;
        }, f -> { }, e -> failed(e, mine));
        build();
    }

    /** Brings the newest unsaved text back that can be read. One that can't be read doesn't keep the file from opening. */
    private static void bring(Found f, List<EditFile.Left> all, Stop stop) throws IOException {
        for (EditFile.Left l : all) {
            try {
                f.file = EditFile.restore(f.held == null ? null : f.held.source, l, stop);
                if (f.file != null) return;
            } catch (StoppedException e) {
                throw e;
            } catch (IOException e) {
                f.lost = e;
            }
        }
    }

    /**
     * What earlier runs of the app left of this file, newest first. A file in a vault also finds a text again that has lost
     * sight of it.
     */
    private static List<EditFile.Left> before(Spot s, Stop stop) throws IOException {
        List<EditFile.Left> all = new ArrayList<>();
        FileItem f = null;
        for (EditFile.Left l : EditFile.left(Drafts.folder(), Drafts.KEYS)) {
            if (l.hidden != s.isPrivate()) continue;
            if (l.source.equals(s.source.id()) && l.path.equals(s.path)) {
                all.add(l);
            } else if (Reach.isLost(l, stop)) {
                if (f == null) f = s.source.stat(s.path, stop);
                if (f == null || !l.isOf(f)) continue;
                try {
                    l.moved(s);
                    all.add(l);
                } catch (IOException e) {
                    // The storage is full. The text waits for the next time, and the file opens without it.
                }
            }
        }
        return all;
    }

    private void part(int of, long done, long total, Rope soFar) {
        if (of != turn || file != null) return;
        part = total <= 0 ? -1 : done / (double) total;
        if (doc == null && soFar != null && soFar.length() > ENOUGH && !placed && top == 0) {
            doc = new TextDoc(soFar, Encoding.UTF_8, LineEnd.LF);
            color();
            put();
            build();
        }
        note();
    }

    private void there(Found f, int of) {
        if (of != turn) {
            f.file.close(true);
            if (f.held != null) f.held.release();
            return;
        }
        held = f.held;
        file = f.file;
        left = null;
        if (view != null && doc != null && !placed) top = view.topPlace();
        doc = file.doc;
        doc.watch(watcher);
        file.onProblem(() -> Work.main(this::note));
        color();
        if (!placed && top == 0 && f.place != null) top = caret = (int) Math.min(f.place.at, doc.text().length());
        if (!file.restored && caret > 0) doc.moveTo(Math.min(caret, doc.text().length()));
        placed = true;
        boolean away = file.restored && top == 0 || start > 0;
        if (start >= 0) doc.moveTo(top = doc.text().lineStart(Math.min(start, doc.text().lines() - 1)));
        put();
        build();
        if (away && view != null) view.reveal(doc.caret(), true);
        start = -1;
        if (find.active()) find.changed();
        if (file.restored && doc.unsaved()) {
            Say.it("Your unsaved changes from last time are back.", "Discard them", this::discard);
            look();
        } else if (f.lost != null) {
            Say.it("Your unsaved changes from last time can't be read any more. This is the text in the file.");
        } else if (file.loaded.broken > 0) {
            Say.it(Texts.count(file.loaded.broken, "place", "places") + " can't be read as " + file.loaded.encoding.label() + ". "
                    + (file.loaded.fragile ? "Saving would change them." : "They stay as they are."), "Encoding", this::readAs);
        }
    }

    private void failed(Exception e, int of) {
        if (of != turn) return;
        part = -1;
        doc = null;
        notText = e instanceof EditFile.NotText;
        tooLarge = e instanceof EditFile.TooLarge;
        problem = notText ? "Its bytes aren't text in any encoding." : e instanceof EditFile.TooLarge && ((EditFile.TooLarge) e).always
                ? "It is larger than " + Texts.size(EditFile.LARGEST) + "." : tooLarge ? "There isn't enough free space on this device to work with it." : Say.why(e);
        build();
    }

    /** The colors for the text that is there now. */
    private void color() {
        if (colors != null) colors.close();
        Rope t = doc.text();
        syntax = picked != null ? picked : Languages.of(called, t.subSequence(0, Math.min(t.length(), 4096)));
        Typing.Indent before = typing == null ? null : typing.indent();
        typing = new Typing(doc, syntax);
        typing.onUnreadable(() -> Say.it("Some characters here can't be read as " + doc.encoding().label() + ". This would change them, so nothing was done.", "Encoding", this::readAs));
        if (before != null && file != null && typing.indent().size == before.size) typing.setIndent(before);
        colors = new Highlighter(syntax, t, COLORS, SCREEN, () -> {
            if (view != null) view.faded();
        });
        symbols = Collections.emptyList();
        colors.outline(all -> {
            symbols = all;
            if (outline != null) outline.changed();
            section();
        });
    }

    private void put() {
        if (view == null || doc == null) return;
        view.set(doc, typing, colors, file != null);
        view.top(top);
    }

    /** Reads the file again, and throws away what isn't saved. */
    private void again(Encoding as) {
        if (saving != null) {
            Say.it("The text is being saved. Try again in a moment.");
            return;
        }
        keepView();
        shut(false);
        open(as);
    }

    private void shut(boolean keep) {
        turn++;
        if (opening != null) opening.stop();
        if (colors != null) colors.close();
        colors = null;
        if (file != null) file.close(keep);
        file = null;
        doc = null;
        told = asking = false;
        if (held != null) held.release();
        held = null;
    }

    private void discard() {
        if (file == null || !doc.unsaved()) return;
        new Ask("Discard the changes?").icon(Icons.UNDO).text("The text goes back to what is in the file.").danger("Discard", () -> again(null)).cancel("Cancel").show();
    }

    // ---------- places ----------

    private void place(String state) {
        if (state == null) return;
        String[] s = state.split(" ");
        if (s.length != 3 || !s[0].equals(STATE)) return;
        try {
            top = Integer.parseInt(s[1]);
            caret = Integer.parseInt(s[2]);
            placed = true;
        } catch (NumberFormatException e) {
            top = caret = 0;
        }
    }

    private void keepView() {
        if (doc == null) return;
        caret = doc.caret();
        if (view != null) top = view.topPlace();
    }

    private void keepPlace() {
        if (file == null || held == null || file.size() < 0 || doc.unsaved()) return;
        keepView();
        int all = doc.text().length();
        Keep.places().put(held, file.size(), all < ENOUGH || top == 0 ? null : new Places.Place(top, all, System.currentTimeMillis(), null));
        Keep.write();
    }

    // ---------- the views ----------

    @Override
    protected void attach(ViewGroup above, ViewGroup below) {
        Kit k = Kit.of(above), low = below == null ? k : Kit.of(below).pane(true);
        stage = new FrameLayout(k.context);
        stage.setBackgroundColor(k.look.ground);
        body = new FrameLayout(k.context);
        Kit.fill(stage, body);
        pick = new PickBar(k, stage);
        view = new CodeView(k, new OfView());
        view.secret(isPrivate());
        view.look(prefs.is(WRAP, true), prefs.is(NUMBERS, true), prefs.number(SIZE, Math.round(CodeView.NORMAL * 2)) / 2f);
        page = k.column(k.growDown(view));
        put();
        undo = low.iconButton(Icons.UNDO, "Undo", this::undo);
        redo = low.iconButton(Icons.REDO, "Redo", this::redo);
        save = low.mainButton(ViewIcons.SAVE, "Save", () -> save(null));
        Btn board = low.iconButton(Icons.KEYBOARD, "Android's keyboard", this::keyboard), more = low.iconButton(Icons.MORE, "Menu", this::menu);
        desk(low, above, below, stage, bar(low, below == null, null, keys(low, save, Arrays.asList(undo, redo), Arrays.asList(board, more)), null));
        build();
    }

    private void build() {
        if (!there()) return;
        List<Tabs.Tab> all = new ArrayList<>();
        if (file != null) {
            all.add(new Tabs.Tab(KEYS, "Keys", Icons.KEYBOARD, this::keys));
            all.add(new Tabs.Tab(FIND, "Find", Icons.SEARCH, this::find));
            if (syntax != Syntax.NONE) all.add(new Tabs.Tab(OUTLINE, "Outline", Icons.TREE, this::outline));
        }
        all.add(new Tabs.Tab(OPTIONS, "Options", Icons.SETTINGS, this::options));
        tabs.set(all, tab != null ? tab : KEYS);
        Kit k = Kit.of(stage);
        if (strip != null) page.removeView(strip);
        strip = new CodeKeys(k, syntax, true, new OfKeys());
        strip.setVisibility(View.GONE);
        page.addView(strip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, k.dp(42)));
        if (doc != null) {
            if (page.getParent() == null) {
                Kit.fill(body, page);
                arrived(body);
            }
        } else if (problem != null) {
            Kit.fill(body, k.empty(Icons.TEXT, notText ? "This isn't a text" : tooLarge ? "It is too large for the editor" : "This file can't be opened", problem,
                    notText ? k.button(Icons.TEXT, "Open it as text anyway", () -> again(Encoding.named("ISO-8859-1", false))) : k.button(Icons.OPEN_WITH, "Open with another app", this::elsewhere)));
            arrived(body);
        } else {
            Kit.fill(body, k.empty(Icons.TEXT, "Opening…", null, null));
        }
        show();
        arrange();
        changed();
    }

    private void show() {
        if (!there()) return;
        boolean unsaved = file != null && doc.unsaved();
        name.setText(unsaved ? "• " + called : called);
        undo.enabled(file != null && doc.canUndo());
        redo.enabled(file != null && doc.canRedo());
        save.enabled(unsaved && saving == null).label(saving != null ? "Saving…" : "Save");
        note();
    }

    private void note() {
        if (!there()) return;
        int ink = Kit.of(note).look.dim;
        if (file == null) {
            note.setText(problem != null ? "" : part > 0 ? "Opening… " + Math.round(part * 100) + " %" : "Opening…");
        } else if (file.problem() != null && doc.unsaved()) {
            note.setText("Save soon: your changes can't be kept safe until then. " + why(file.problem()));
            ink = Kit.of(note).look.warn;
        } else {
            Rope t = doc.text();
            int at = doc.caret(), line = t.lineAt(at);
            String where = doc.selected() ? Texts.count(doc.to() - doc.from(), "character", "characters") + " selected"
                    : "Line " + Texts.number(line + 1) + " of " + Texts.number(t.lines()) + ", column " + Texts.number(at - t.lineStart(line) + 1);
            note.setText(where + "  ·  " + syntax.name + "  ·  " + doc.encoding().label() + (doc.end() == LineEnd.LF ? "" : "  ·  " + doc.end().name()));
        }
        note.setTextColor(ink);
    }

    @Override
    protected void turned() {
        if (!tabs.shows(KEYS)) keys = null;
        if (!tabs.shows(OUTLINE)) outline = null;
        if (!tabs.shows(FIND)) find.gone();
        arrange();
        changed();
    }

    private View keys(Kit k) {
        keys = new CodeKeys(k, syntax, false, new OfKeys());
        keys.setContentDescription("Keyboard");
        FrameLayout f = new FrameLayout(k.context);
        Kit.fill(f, keys);
        f.setPadding(k.dp(6), 0, k.dp(6), k.dp(6));
        return f;
    }

    private View find(Kit k) {
        find.take();
        return find.make(k);
    }

    // The outline.

    private View outline(Kit k) {
        outline = new Lines(k, new Names(k));
        marked = section(doc.caret());
        if (marked >= 0) outline.row(marked);
        return outline;
    }

    private int marked = -1;

    /** The name that the caret is in, or -1. */
    private int section(int at) {
        int line = doc.text().lineAt(at), a = 0, z = symbols.size();
        while (a < z) {
            int mid = (a + z) / 2;
            if (symbols.get(mid).line <= line) a = mid + 1;
            else z = mid;
        }
        return a - 1;
    }

    private void section() {
        if (outline == null || doc == null) return;
        int old = marked;
        marked = section(doc.caret());
        if (marked == old) return;
        outline.changed(old);
        outline.changed(marked);
        if (!outline.hasFocus() && marked >= 0) outline.row(marked);
    }

    private static final String DEEPER = "\u2003".repeat(12);

    private final class Names extends Lines.Adapter {
        private final Kit k;

        Names(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return Math.max(1, symbols.size());
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, true);
        }

        @Override
        public boolean takesFocus(int i) {
            return !symbols.isEmpty();
        }

        @Override
        public View make(Kit k, int kind) {
            return k.row(null, "", null).compact(true);
        }

        @Override
        public void bind(View v, int i) {
            Row r = (Row) v;
            if (symbols.isEmpty()) {
                r.title("Nothing to list in this text").end(null).marked(false);
                return;
            }
            Highlighter.Symbol s = symbols.get(i);
            r.title(DEEPER.substring(0, 2 * Math.min(6, s.depth)) + s.name).end(Texts.number(s.line + 1)).marked(i == marked).onIcon(null);
        }

        @Override
        public void click(int i) {
            if (symbols.isEmpty() || i >= symbols.size()) return;
            line(symbols.get(i).line);
        }

        @Override
        public String hint(int i) {
            return "Go there";
        }
    }

    private void line(int line) {
        Rope t = doc.text();
        int at = t.lineStart(Math.max(0, Math.min(t.lines() - 1, line)));
        doc.moveTo(at);
        if (view != null) view.reveal(at, true);
    }

    // The options.

    private View options(Kit k) {
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        l.addView(k.toggle("Wrap long lines", "Otherwise they run past the edge, and you scroll sideways", prefs.is(WRAP, true), on -> looks(WRAP, on)));
        l.addView(k.toggle("Line numbers", null, prefs.is(NUMBERS, true), on -> looks(NUMBERS, on)));
        l.addView(k.slide("Text size", Math.round(CodeView.LEAST * 2), Math.round(CodeView.MOST * 2), 1, prefs.number(SIZE, Math.round(CodeView.NORMAL * 2)),
                v -> v % 2 == 0 ? Long.toString(v / 2) : v / 2 + ".5", (v, done) -> {
                    if (done) prefs.put(SIZE, v);
                    view.look(prefs.is(WRAP, true), prefs.is(NUMBERS, true), v / 2f);
                }));
        if (file != null) {
            l.addView(k.link(Icons.CODE, "Language", syntax.name, this::language));
            String how = doc.encoding().label() + (file.loaded.guessed && doc.encoding().equals(file.loaded.encoding) ? ", a guess" : "");
            l.addView(k.link(ViewIcons.LETTERS, "Encoding", how, this::encoding));
            List<String> ends = new ArrayList<>();
            for (LineEnd e : LineEnd.values()) ends.add(e.label);
            l.addView(k.choice("Line endings", file.loaded.mixedEnds ? "This file mixes them. Lines that you don't change keep theirs." : null,
                    ends.toArray(new String[0]), doc.end().ordinal(), i -> ends(LineEnd.values()[i])));
            l.addView(k.choice("Indent with", null, new String[] {"A tab", "2 spaces", "3 spaces", "4 spaces", "8 spaces"}, step(), this::step));
            l.addView(k.link(Icons.COMPARE, "Compare with the saved file", null, this::compareSaved));
            l.addView(k.link(ViewIcons.SAVE, "Save as…", null, () -> saveAs(null)));
            l.addView(k.link(Icons.REFRESH, "Reload the file", "Without your unsaved changes", () -> {
                if (doc.unsaved()) discard();
                else again(null);
            }));
        }
        l.addView(k.link(Icons.OPEN_WITH, "Open with another app", null, this::elsewhere));
        return k.scroll(l);
    }

    private void looks(String what, boolean on) {
        prefs.put(what, on);
        view.look(prefs.is(WRAP, true), prefs.is(NUMBERS, true), prefs.number(SIZE, Math.round(CodeView.NORMAL * 2)) / 2f);
    }

    private static final int[] STEPS = {0, 2, 3, 4, 8};

    private int step() {
        Typing.Indent i = typing.indent();
        for (int n = 1; n < STEPS.length; n++) if (!i.tabs && STEPS[n] == i.size) return n;
        return 0;
    }

    private void step(int i) {
        typing.setIndent(i == 0 ? new Typing.Indent(true, 4) : new Typing.Indent(false, STEPS[i]));
        view.colors(typing, colors);
    }

    private void language() {
        Menu m = new Menu("Language").icon(Icons.CODE, Kit.of(stage).look.dim);
        m.check("Automatic", picked == null, () -> speak(null));
        for (String n : Languages.names()) {
            Syntax s = Languages.named(n);
            m.check(n, picked != null && s.name.equals(syntax.name), () -> speak(s));
        }
        m.show();
    }

    private void speak(Syntax s) {
        picked = s;
        color();
        view.colors(typing, colors);
        build();
    }

    private void encoding() {
        new Menu("Encoding").note(doc.encoding().label()).icon(ViewIcons.LETTERS, Kit.of(stage).look.dim)
                .sub(Icons.REFRESH, "Read the file in another encoding", encodings(e -> file.loaded.encoding.equals(e), this::read))
                .sub(ViewIcons.SAVE, "Save the text in another encoding", encodings(e -> doc.encoding().equals(e), e -> writeIn(e, this::refill))).show();
    }

    /** What can't be read only stays as it is in the encoding that the file has. */
    private void writeIn(Encoding e, Runnable then) {
        Runnable go = () -> {
            doc.setEncoding(e);
            then.run();
        };
        if (e.charset.equals(file.loaded.encoding.charset) || !doc.text().unreadable(0, doc.text().length())) go.run();
        else new Ask("Some characters can't be read").icon(Icons.WARNING).text("Saving as " + e.label() + " turns each of them into a “\uFFFD”. Only " + file.loaded.encoding.label() + " keeps them as they are in the file.")
                .danger("Save as " + e.label(), go).cancel("Cancel").show();
    }

    private void readAs() {
        if (file != null) encodings(e -> file.loaded.encoding.equals(e), this::read).show();
    }

    private static Menu encodings(Function<Encoding, Boolean> now, Consumer<Encoding> chosen) {
        Menu m = new Menu("Encoding");
        for (Encoding e : Encoding.choices()) m.check(e.label(), now.apply(e), () -> chosen.accept(e));
        return m;
    }

    private void read(Encoding e) {
        if (!doc.unsaved()) {
            again(e);
            return;
        }
        new Ask("Reload the file?").icon(Icons.REFRESH).text("Your unsaved changes will be lost.").danger("Reload", () -> again(e)).cancel("Cancel").show();
    }

    private void refill() {
        if (there() && tabs.shows(OPTIONS)) tabs.fill();
    }

    private void ends(LineEnd to) {
        change(t -> TextDoc.toEnds(t, to), (t, r, e) -> doc.adoptEnds(t, r, e, to));
    }

    private interface Adopt {
        boolean take(Rope from, Rope result, Edits e);
    }

    /** Finds changes of the whole text and makes them, on another thread if it is long. */
    private void change(Function<Rope, Edits> what, Adopt adopt) {
        Rope t = doc.text();
        EditFile f = file;
        if (t.length() < LONG) {
            Edits e = what.apply(t);
            if (e != null) adopt.take(t, e.count() == 0 ? t : e.apply(t), e);
            return;
        }
        Say.it("This takes a moment…");
        Work.run(stop -> {
            Edits e = what.apply(t);
            return new Object[] {e, e == null || e.count() == 0 ? t : e.apply(t)};
        }, r -> {
            if (f != file || r[0] == null) return;
            if (!adopt.take(t, (Rope) r[1], (Edits) r[0])) Say.it("The text was changed meanwhile. Try it again.");
        }, Say::failed);
    }

    private boolean adopt(Rope from, Rope result, Edits e) {
        if (e.count() == 0) return true;
        return doc.adopt(from, result, e, e.moved(doc.anchor(), false), e.moved(doc.caret(), false));
    }

    // ---------- what happens in the text ----------

    private final class OfText implements TextDoc.Watcher {
        @Override
        public void changed(TextDoc.Change c) {
            colors.change(c, doc.text());
            find.changed();
            show();
        }

        @Override
        public void moved() {
            note();
            find.moved();
            section();
        }

        @Override
        public void state() {
            show();
            refill();
        }
    }

    private final class OfView implements CodeView.Host {
        @Override
        public void type(boolean byPad) {
            pick.hide();
            if (file == null) return;
            view.typingNow(true);
            if (!one() || byPad || lists && bars && tabs.shows(KEYS)) board(byPad);
            else view.showKeyboard();
        }

        @Override
        public void picked() {
            Rect r = new Rect();
            if (file == null || !view.place(r)) return;
            pick.clear();
            if (doc.selected()) {
                pick.add(Icons.CUT, "Cut", () -> cut());
                pick.add(Icons.COPY, "Copy", () -> copy());
            }
            pick.add(Icons.PASTE, "Paste", () -> paste());
            pick.add(ViewIcons.SELECT, "All", () -> doc.select(0, doc.text().length()));
            pick.more(Icons.MORE, "More", EditScreen.this::menu);
            pick.show(r);
        }

        @Override
        public void moved() {
            pick.hide();
        }

        @Override
        public void size(float sp) {
            prefs.put(SIZE, Math.round(sp * 2));
            refill();
        }

        @Override
        public boolean command(int key, boolean shift) {
            return EditScreen.this.command(key, shift);
        }

        @Override
        public void resized() {
            stage.post(EditScreen.this::arrange);
        }

        @Override
        public void back() {
            look();
        }
    }

    private final class OfKeys implements CodeKeys.Out {
        @Override
        public void type(String s) {
            if (file == null) return;
            view.typingNow(true);
            typing.type(s);
        }

        @Override
        public void does(CodeKeys.Does what, boolean far) {
            if (file == null) return;
            view.typingNow(true);
            switch (what) {
                case ENTER:
                    typing.newLine();
                    break;
                case DELETE:
                    typing.backspace(far);
                    break;
                case TAB:
                    if (far) typing.untab();
                    else typing.tab();
                    break;
                case LEFT:
                    view.go(Press.Key.LEFT, selects, far);
                    break;
                case RIGHT:
                    view.go(Press.Key.RIGHT, selects, far);
                    break;
                case UP:
                    view.go(Press.Key.UP, selects, far);
                    break;
                case DOWN:
                    view.go(Press.Key.DOWN, selects, far);
                    break;
                case SELECT:
                    selects = !selects;
                    break;
                case CUT:
                    cut();
                    break;
                case COPY:
                    copy();
                    break;
                case PASTE:
                    paste();
                    break;
                case CLOSE:
                    focus(view);
                    break;
                case TYPE:
                case SHIFT:
                case PAGE:
                case SPACE:
                    break;
                default:
                    throw new AssertionError(what);
            }
        }

        @Override
        public boolean selects() {
            return selects;
        }
    }

    private final class OfFind implements FindPane.Host {
        @Override
        public TextDoc doc() {
            return file == null ? null : doc;
        }

        @Override
        public void hits(Search.Hits hits, Rope of) {
            if (view != null) view.hits(hits, of);
        }

        @Override
        public void reveal(int at) {
            if (view != null) view.reveal(at, true);
        }

        @Override
        public boolean editable() {
            return file != null;
        }
    }

    // ---------- where one types ----------

    /** Brings up the keys of the app, for fingers or for the controller. */
    private void board(boolean byPad) {
        if (one()) {
            lists = true;
            if (!bars) bars(true);
            else arrange();
        }
        tab = KEYS;
        tabs.turnTo(KEYS);
        if (byPad && keys != null) stage.post(() -> focus(keys));
    }

    private void keyboard() {
        if (file == null) return;
        view.typingNow(true);
        if (imeShows()) view.hideKeyboard();
        else view.showKeyboard();
    }

    private static Stage stage(View v) {
        for (ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p instanceof Stage) return (Stage) p;
        return null;
    }

    private static void focus(View v) {
        Stage s = v == null ? null : stage(v);
        if (s == null) return;
        Stages.use(s);
        s.focus(v);
    }

    private static boolean has(View v) {
        Stage s = Stages.front();
        return v != null && s != null && s.focus() == v;
    }

    private boolean imeShows() {
        WindowInsets i = stage == null ? null : stage.getRootWindowInsets();
        return i != null && i.isVisible(WindowInsets.Type.ime());
    }

    /** The keys need more height than a list. */
    @Override
    protected double share() {
        return tabs.shows(KEYS) ? 0.68 : super.share();
    }

    /** Next to Android's keyboard there is only room for the text and one row of keys. */
    @Override
    protected boolean barShows() {
        return bars && !(one() && imeShows());
    }

    @Override
    protected void arrange() {
        super.arrange();
        if (view == null) return;
        view.ring(!one() || bars);
        frame(view);
        if (strip == null) return;
        boolean now = one() && imeShows() && view.isFocused() && file != null;
        if (now != (strip.getVisibility() == View.VISIBLE)) strip.setVisibility(now ? View.VISIBLE : View.GONE);
    }

    // ---------- commands ----------

    private void undo() {
        if (file != null) doc.undo();
    }

    private void redo() {
        if (file != null) doc.redo();
    }

    private void copy() {
        copy(false);
    }

    private void cut() {
        copy(true);
    }

    /** With nothing selected, it is about the whole line. */
    private void copy(boolean cut) {
        if (file == null) return;
        if (!doc.selected()) typing.selectLines();
        if (!doc.selected()) return;
        if (doc.to() - doc.from() > 64 << 20) {
            Say.it("That is too much to copy.");
            return;
        }
        Clip.put(doc.text().text(doc.from(), doc.to()), spot);
        if (cut) doc.replace(doc.from(), doc.to(), "", TextDoc.Kind.OTHER);
    }

    private void paste() {
        if (file == null) return;
        String s = Clip.get(stage.getContext());
        if (s == null) Say.it("There is no text to paste.");
        else doc.replace(doc.from(), doc.to(), doc.end().in(s), TextDoc.Kind.OTHER);
    }

    private void menu() {
        if (file == null) {
            files();
            return;
        }
        Menu m = new Menu(called).icon(Icons.TEXT, Kit.of(stage).look.dim);
        if (doc.selected()) m.add(Icons.CUT, "Cut", this::cut).add(Icons.COPY, "Copy", this::copy);
        m.add(Icons.PASTE, "Paste", this::paste);
        m.add(ViewIcons.SELECT, "Select all", () -> doc.select(0, doc.text().length()));
        m.add(ViewIcons.JUMP, "Go to line…", this::goTo);
        m.add(Icons.SEARCH, "Find and replace", Press.second(Press.Key.X), this::search);
        Menu lines = new Menu("Lines");
        lines.add(ViewIcons.SELECT, "Select", typing::selectLines);
        if (syntax.comment != null || syntax.open != null) lines.add(Icons.CODE, "Comment or uncomment", typing::comment);
        lines.add(Icons.UP, "Move up", () -> typing.moveLines(false)).add(Icons.DOWN, "Move down", () -> typing.moveLines(true));
        lines.add(Icons.COPY, "Duplicate", typing::copyLines).add(ViewIcons.TAB_KEY, "Indent", this::in).add(Icons.BACK, "Unindent", typing::untab);
        lines.add(Icons.SORT, doc.selected() ? "Sort" : "Sort all", this::sort).add(Icons.CLOSE, "Trim spaces at the line ends", () -> change(Typing::trimmed, this::adopt));
        lines.danger(Icons.TRASH, "Delete", null, typing::deleteLines);
        m.sub(ViewIcons.CHAPTERS, "Lines", lines);
        m.sub(ViewIcons.LETTERS, "Upper and lower case", new Menu("Upper and lower case").add(ViewIcons.LETTERS, "UPPER CASE", () -> typing.letters(true)).add(ViewIcons.LETTERS, "lower case", () -> typing.letters(false)));
        if (spot != null) {
            m.line().add(Icons.FILE, "What to do with the file…", this::files);
            if (doc.unsaved()) m.danger(Icons.UNDO, "Discard the changes…", null, this::discard);
        }
        m.show();
    }

    private void in() {
        if (!doc.selected()) typing.selectLines();
        typing.tab();
    }

    private void sort() {
        int[] lines = typing.toSort();
        if (!typing.keeps(doc.text().lineStart(lines[0]), doc.text().lineEnd(lines[1]))) return;
        LineEnd end = doc.end();
        change(t -> Typing.sorted(t, lines[0], lines[1], end), (t, r, e) -> e.count() == 0 || doc.adopt(t, r, e, e.from(0), e.from(0) + e.with(0).length()));
    }

    private void files() {
        if (spot == null) return;
        Spot s = spot;
        Work.run(stop -> s.source.stat(s.path, stop), i -> {
            if (i != null) Deck.menu(new Pick(null, s.source, FilePath.parent(s.path), Collections.singletonList(i), null));
        }, Say::failed);
    }

    private void elsewhere() {
        if (spot == null) return;
        Spot s = spot;
        if (doc != null && file != null && doc.unsaved()) {
            save(this::elsewhere);
            return;
        }
        Work.run(stop -> s.source.stat(s.path, stop), i -> {
            if (i != null) Deck.openElsewhere(s, i);
        }, Say::failed);
    }

    private void goTo() {
        Field[] f = new Field[1];
        int lines = doc.text().lines();
        new Ask("Go to line").icon(ViewIcons.JUMP).text("1 to " + Texts.number(lines)).view(k -> f[0] = k.field("Line", "").number()).mainIf("Go", () -> {
            try {
                int n = Integer.parseInt(f[0].text().trim());
                if (n >= 1 && n <= lines) {
                    line(n - 1);
                    return true;
                }
            } catch (NumberFormatException e) {
                // Said below.
            }
            f[0].error("A number from 1 to " + Texts.number(lines));
            return false;
        }).cancel("Cancel").show();
    }

    private void search() {
        if (file == null) return;
        if (one()) {
            lists = true;
            if (!bars) bars(true);
            else arrange();
        }
        tab = FIND;
        if (tabs.shows(FIND)) tabs.fill();
        else tabs.turnTo(FIND);
        stage.post(find::type);
    }

    private boolean command(int key, boolean shift) {
        if (file == null) return false;
        switch (key) {
            case KeyEvent.KEYCODE_S:
                if (shift) saveAs(null);
                else save(null);
                return true;
            case KeyEvent.KEYCODE_Z:
                if (shift) doc.redo();
                else doc.undo();
                return true;
            case KeyEvent.KEYCODE_Y:
                doc.redo();
                return true;
            case KeyEvent.KEYCODE_X:
            case KeyEvent.KEYCODE_C:
                copy(key == KeyEvent.KEYCODE_X);
                return true;
            case KeyEvent.KEYCODE_V:
                paste();
                return true;
            case KeyEvent.KEYCODE_A:
                doc.select(0, doc.text().length());
                return true;
            case KeyEvent.KEYCODE_F:
            case KeyEvent.KEYCODE_H:
                search();
                return true;
            case KeyEvent.KEYCODE_G:
                goTo();
                return true;
            case KeyEvent.KEYCODE_F3:
                find.next(shift);
                return true;
            case KeyEvent.KEYCODE_L:
                typing.selectLines();
                return true;
            case KeyEvent.KEYCODE_D:
                typing.copyLines();
                return true;
            case KeyEvent.KEYCODE_K:
                if (!shift) return false;
                typing.deleteLines();
                return true;
            case KeyEvent.KEYCODE_SLASH:
            case KeyEvent.KEYCODE_NUMPAD_DIVIDE:
                typing.comment();
                return true;
            case KeyEvent.KEYCODE_EQUALS:
            case KeyEvent.KEYCODE_PLUS:
            case KeyEvent.KEYCODE_NUMPAD_ADD:
                larger(2);
                return true;
            case KeyEvent.KEYCODE_MINUS:
            case KeyEvent.KEYCODE_NUMPAD_SUBTRACT:
                larger(-2);
                return true;
            default:
                return false;
        }
    }

    private void larger(int by) {
        long v = Math.max(Math.round(CodeView.LEAST * 2), Math.min(Math.round(CodeView.MOST * 2), prefs.number(SIZE, Math.round(CodeView.NORMAL * 2)) + by));
        prefs.put(SIZE, v);
        view.look(prefs.is(WRAP, true), prefs.is(NUMBERS, true), v / 2f);
        refill();
    }

    // ---------- saving ----------

    private boolean canWrite() {
        return file.source() != null && file.source().can().contains(Can.WRITE);
    }

    private void save(Runnable then) {
        save(then, false);
    }

    /** sure: also if somebody else changed the file. */
    private void save(Runnable then, boolean sure) {
        if (file == null || saving != null) return;
        if (!canWrite()) {
            saveAs(then);
            return;
        }
        EditFile f = file;
        EditFile.Saving s = f.saving();
        write(f, s, f.source(), stop -> {
            if (!sure) return s.run(stop);
            s.runAnyway(stop);
            return true;
        }, () -> changedBefore(then), then);
    }

    private interface Write {
        /** False if something has to be asked first. */
        boolean run(Stop stop) throws IOException;
    }

    private void write(EditFile f, EditFile.Saving s, FileSource to, Write how, Runnable ask, Runnable then) {
        FileSource use;
        try {
            // For itself, because it goes on when the screen is closed.
            use = Sources.hold(to);
        } catch (IOException e) {
            cantSave(e, then);
            return;
        }
        saving = Work.run(stop -> {
            Closeable busy = use.busy();
            try {
                return how.run(stop);
            } finally {
                busy.close();
                Sources.release(use);
            }
        }, done -> {
            saving = null;
            boolean close = closeThen;
            closeThen = false;
            if (!done) {
                if (!isOpen()) f.close(true);
                else if (f == file) ask.run();
                show();
                return;
            }
            s.done();
            told = false;
            Events.changed(f.source().id(), FilePath.parent(f.path()));
            if (!isOpen()) {
                f.close(true);
                return;
            }
            // The screen shows something else by now, which has closed this one.
            if (f == file) moved(f);
            show();
            if (f != file) return;
            if (then != null) {
                then.run();
            } else if (close && !doc.unsaved()) {
                close();
            } else {
                Say.it("Saved");
            }
        }, e -> {
            saving = null;
            closeThen = false;
            if (!isOpen()) {
                f.close(true);
                return;
            }
            show();
            if (f == file) cantSave(e, then);
            else Say.failed(e);
        });
        show();
    }

    /** The file was renamed or moved in the app, or a folder that it is in. */
    private void follow(String source, String from, String toSource, String to) {
        String was = spot == null ? null : spot.save(), now = was == null ? null : Spot.moved(was, source, from, toSource, to);
        if (now == null || now.equals(was)) return;
        try {
            Spot there = Spot.parse(now);
            if (file != null) {
                file.moved(there);
                moved(file);
                look();
                return;
            }
            spot = there;
            called = there.name();
            again(null);
        } catch (IOException e) {
            // It went where nobody can reach it. The text stays, and saving says what is wrong.
        }
    }

    /** After saving under another name, or when the file has another one, the editor goes on with that file. */
    private void moved(EditFile f) {
        if (spot != null && f.source() == spot.source && f.path().equals(spot.path)) return;
        Spot before = held;
        spot = new Spot(f.source(), f.path());
        called = f.name();
        try {
            held = spot.hold();
        } catch (IOException e) {
            // It was open a moment ago. The next save says what is wrong.
            held = null;
        }
        if (before != null) before.release();
        if (view != null) view.secret(isPrivate());
        if (picked == null && !Languages.of(called, doc.text().subSequence(0, Math.min(doc.text().length(), 4096))).name.equals(syntax.name)) {
            color();
            view.colors(typing, colors);
        }
        build();
    }

    private void changedBefore(Runnable then) {
        new Ask("This file changed outside the editor").icon(Icons.WARNING).text("It isn't what you opened any more. Saving replaces those other changes with yours.")
                .main("Compare", this::compareSaved).button("Save as…", () -> saveAs(then)).danger("Save anyway", () -> save(then, true)).cancel("Cancel").show();
    }

    private void cantSave(Exception e, Runnable then) {
        if (e instanceof Save.Unknown) {
            Save.Unknown u = (Save.Unknown) e;
            new Ask("“" + u.character + "” doesn't exist in " + doc.encoding().label()).icon(ViewIcons.LETTERS).text("UTF-8 has every letter and sign there is.")
                    .main("Save as UTF-8", () -> writeIn(Encoding.UTF_8, () -> save(then))).button("Show it", () -> {
                doc.select(u.at, u.at + u.character.length());
                view.reveal(u.at, true);
            }).cancel("Cancel").show();
            return;
        }
        if (Deck.canSolve(file.source(), e)) {
            Deck.solve(file.source(), (SourceException) e, ok -> {
                if (ok) save(then);
            });
            return;
        }
        kept(full -> new Ask("It couldn't be saved").icon(Icons.WARNING).text(Say.why(e) + "\n\n" + (full == null ? "Nothing is lost: the text is kept in the app until it is saved."
                : "Save it somewhere else before you close it. The app can't keep it for later either.")).main("Save as…", () -> saveAs(then)).cancel("Back to the text").show());
    }

    /** Finds out whether the app can keep what isn't saved, without holding up the screen. then gets why it can't, or null. */
    private void kept(Consumer<IOException> then) {
        EditFile f = file;
        Supplier<IOException> end = f.keeping();
        Work.run(stop -> end.get(), full -> {
            if (f == file) then.accept(full);
        }, e -> {
            if (f == file) then.accept(new IOException(e));
        });
    }

    private static String why(IOException full) {
        return Say.why(full.getCause() instanceof OutOfMemoryError ? full.getCause() : full);
    }

    private void saveAs(Runnable then) {
        if (file == null || saving != null) return;
        EditFile f = file;
        Deck.saveAs("Save the text", spot == null ? null : spot.up(), called, to -> {
            if (f != file || saving != null) return;
            EditFile.Saving s = f.saving();
            boolean own = spot != null && to.equals(spot);
            write(f, s, to.source, stop -> {
                if (own) return s.run(stop);
                if (to.source.stat(to.path, stop) != null) return false;
                s.run(to.source, to.path, to.name(), false, stop);
                return true;
            }, () -> new Ask("Replace “" + to.name() + "”?").icon(Icons.WARNING)
                    .text(own ? "It changed outside the editor. Those other changes will be gone." : "There is a file with this name already.").danger("Replace", () -> {
                EditFile.Saving again = f.saving();
                write(f, again, to.source, stop -> {
                    again.run(to.source, to.path, to.name(), true, stop);
                    return true;
                }, null, then);
            }).button("Another name", () -> saveAs(then)).cancel("Cancel").show(), then);
        });
    }

    /** Whether somebody else changed the file. A screen above this one may be reading its text, so nothing changes until it is gone. */
    private void look() {
        if (file == null || saving != null || file.source() == null) return;
        EditFile f = file;
        Work.run(f::now, now -> {
            if (f != file || saving != null || told || covered || now != EditFile.Now.CHANGED) return;
            if (!doc.unsaved()) {
                again(null);
                return;
            }
            told = true;
            Say.it("This file changed outside the editor.", "Show", () -> {
                if (f == file) new Ask("This file changed outside the editor").icon(Icons.WARNING).text("You have unsaved changes here too.").main("Compare", this::compareSaved)
                        .button("Keep mine", () -> { }).danger("Reload the file", () -> again(null)).cancel("Cancel").show();
            });
        }, e -> { });
    }

    private void compareSaved() {
        if (file == null || spot == null) return;
        Deck.open(new CompareScreen(new CompareScreen.Side(spot), new CompareScreen.Side(called + " (edited)", doc.text())));
    }

    // ---------- the controller ----------

    @Override
    protected boolean key(KeyEvent e) {
        if (view == null || doc == null) return false;
        int code = e.getKeyCode();
        if (KeyEvent.isGamepadButton(code) || code == KeyEvent.KEYCODE_BACK || e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false;
        // Somebody moves through the lists with the keys of a keyboard.
        Stage s = Stages.front();
        boolean elsewhere = s != null && s.ringShows() && s.focus() != null && s.focus() != view;
        boolean moves = code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_TAB || code == KeyEvent.KEYCODE_ESCAPE;
        if (elsewhere && moves || s != null && s.front() != null) return false;
        return view.key(e);
    }

    @Override
    protected boolean press(Press p) {
        if (file == null) return super.press(p);
        if (has(keys) && p.key != Press.Key.A && !p.key.isWay() && p.key != Press.Key.SELECT) return keys.press(p);
        if (p.is(Press.Key.X)) {
            if (!p.again && doc.unsaved()) save(null);
        } else if (p.is(Press.Key.Y)) {
            if (!p.again) menu();
        } else if (p.is(Press.Key.L1)) {
            undo();
        } else if (p.is(Press.Key.R1)) {
            redo();
        } else if (p.same(Press.second(Press.Key.L1))) {
            find.next(true);
        } else if (p.same(Press.second(Press.Key.R1))) {
            find.next(false);
        } else if (p.same(Press.second(Press.Key.X))) {
            if (!p.again) search();
        } else if (p.is(Press.Key.B) && imeShows() && view.isFocused()) {
            view.hideKeyboard();
        } else if (p.is(Press.Key.B) && pick.shows()) {
            pick.hide();
        } else {
            return super.press(p);
        }
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (file == null) return hintsWith();
        if (has(keys)) {
            return second ? Hints.of("A", "Capital", "X", "Delete a word", "L1/R1", "Previous, next word")
                    : Hints.of("X", "Delete", "Y", "Space", "L1/R1", "Left, right", "R2", "Symbols", "Start", "New line", "B", "Text");
        }
        if (second) return Hints.of("↕↔", "Select", "A", "Select the word", "L1/R1", "Previous, next match", "X", "Find");
        return hintsWith("X", "Save", "Y", "Menu", "L1/R1", "Undo, redo", "L2", "Select");
    }

    @Override
    protected View first(boolean second) {
        return second ? null : doc == null ? null : view;
    }

    // ---------- its life ----------

    @Override
    protected String title() {
        return called;
    }

    @Override
    protected Spot spot() {
        return spot;
    }

    @Override
    protected boolean back() {
        if (!super.back()) return false;
        if (saving != null) {
            closeThen = true;
            return false;
        }
        if (file == null || !doc.unsaved()) return true;
        if (asking) return false;
        asking = true;
        kept(full -> {
            asking = false;
            ask(full);
        });
        return false;
    }

    /** full: why the app can't keep the changes for later; null if it can. */
    private void ask(IOException full) {
        if (saving != null || !doc.unsaved()) return;
        Ask a = new Ask("Save the changes?").icon(ViewIcons.SAVE).text(full == null ? called : called + "\n\nThe app can't keep them for later. " + why(full)).main("Save", () -> save(this::close));
        if (full == null) a.button("Keep them for later", this::keepForLater);
        a.danger("Discard them", () -> {
            drop = true;
            close();
        }).cancel("Cancel").show();
    }

    private void keepForLater() {
        String id = file == null ? null : file.draft();
        if (id != null) Drafts.known(id);
        close();
    }

    @Override
    protected String save() {
        keepView();
        keepPlace();
        return STATE + " " + top + " " + caret;
    }

    @Override
    protected void covered(boolean now) {
        covered = now;
        if (!now) look();
        else if (file != null) file.keeping();
    }

    @Override
    protected void detach() {
        keepView();
        super.detach();
        find.gone();
        stage = body = null;
        page = null;
        view = null;
        keys = strip = null;
        outline = null;
    }

    @Override
    protected void closed() {
        OPEN.remove(this);
        Work.never(look);
        find.closed();
        try {
            events.close();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        if (file != null) keepPlace();
        if (saving != null) {
            // The text is on its way into the file. What comes after that closes it.
            file = null;
        }
        shut(!drop);
    }
}
