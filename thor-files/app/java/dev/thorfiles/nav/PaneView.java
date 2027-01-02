package dev.thorfiles.nav;

import android.graphics.PointF;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Access;
import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Sizes;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Note;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** One pane on the display: its tabs, where it is, and what is there. */
final class PaneView extends LinearLayout implements FileRows.Taps, Crumbs.Taps, TabStrip.Taps {
    private static final long SLOW = 350;
    private static final Press COPY = Press.second(Press.Key.A);
    /** Half of the small display is narrower than this. */
    private static final int NARROW = 340;

    private final Kit k;
    private final PaneModel pane;
    private final FileRows rows;
    private final PlaceRows placeRows;
    private final Lines list;
    private final FrameLayout middle;
    private final TabStrip tabs;
    private final Crumbs path;
    private final Btn side, count, look, plus;
    private final LinearLayout filterLine, noteLine;
    private final TextView filterText;
    private final View edge;
    private final ColumnHead head;
    private final Bar reading;
    private final Runnable showReading = this::showReading;
    private View state;
    private Btn stateButton;
    private Tab shownTab;
    private Spot shownSpot;
    private int shownVersion = -1;
    private boolean shownGrid;
    private String stateNow = "";
    private Spot counted;
    private Closeable sizes;
    private boolean narrow;
    /** The row that was held was marked already, so its menu opens once the finger is up. */
    private boolean menuNext;
    /** From which side the next files come in: 1 from the right, -1 from the left, 0 from nowhere. */
    private int entering;

    PaneView(Kit kit, PaneModel pane) {
        super(kit.context);
        k = kit.pane(!pane.first);
        this.pane = pane;
        setOrientation(VERTICAL);
        setBackgroundColor(k.look.ground);

        tabs = new TabStrip(k, this);
        addView(tabs, wide());

        side = k.iconButton(Icons.TREE, "Places and folders", () -> pane.home.sideButton(pane));
        path = new Crumbs(k, this);
        count = k.flatButton(null, "", this::marks);
        look = k.iconButton(Icons.GRID, "Order and view", () -> ViewMenu.show(pane));
        plus = k.iconButton(Icons.PLUS, "New tab", this::add);
        LinearLayout top = k.line(side, k.grow(path), count, look, plus);
        top.setBackgroundColor(k.look.bar);
        addView(top, wide());

        filterText = k.text(Type.NOTE, "");
        filterLine = k.line(k.gap(8), k.iconButton(Icons.FILTER, "Filter", () -> ViewMenu.show(pane)), k.grow(filterText),
                k.flatButton(Icons.CLOSE, "Show all", this::showAll), k.gap(6));
        filterLine.setBackgroundColor(k.look.bar);
        addView(filterLine, wide());

        noteLine = k.line();
        noteLine.setBackgroundColor(k.look.bar);
        addView(noteLine, wide());

        edge = new View(k.context);
        addView(edge, new LayoutParams(LayoutParams.MATCH_PARENT, k.dp(2)));

        head = new ColumnHead(k, o -> pane.home.view(pane.spot(), pane.tab().mode().order(o)));
        addView(head, wide());

        rows = new FileRows(k, this);
        placeRows = new PlaceRows(k, this::open);
        // One list for both, so that the focus stays where it is when a place opens.
        list = new Lines(k, rows);
        rows.in(list);
        list.onRow(i -> focused(list.adapter() == rows ? rows.item(i) : null));
        middle = new FrameLayout(k.context);
        middle.addView(list);
        reading = k.bar(-1);
        reading.setVisibility(GONE);
        middle.addView(reading, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, k.dp(4)));
        addView(k.growDown(middle));
        pane.view(this);
        active();
        update();
    }

    /** Any touch makes this the pane in use, also one where nothing is. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            pane.home.use(pane);
            if (e.getY() >= middle.getTop()) pane.home.touched(pane);
        }
        return super.dispatchTouchEvent(e);
    }

    private static LayoutParams wide() {
        return new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
    }

    Lines list() {
        return list;
    }

    /** The path bar, at its end, where the open folder is. */
    View path() {
        path.toEnd();
        return path;
    }

    /** What has the focus while nothing else does: the files, or the button that stands in their place. */
    View target() {
        return stateButton != null ? stateButton : list;
    }

    /** Whether this is the list and a message with a button stands in its place. */
    boolean isCovered(View v) {
        return v == list && stateButton != null;
    }

    /** Goes to the first name that starts like this, or else to one that has it in it. */
    void find(String start) {
        String s = Order.key(start);
        List<FileItem> all = pane.items();
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < all.size(); i++) {
                String name = Order.key(all.get(i).name);
                if (pass == 0 ? !name.startsWith(s) : !name.contains(s)) continue;
                list.row(i);
                return;
            }
        }
    }

    Lines.Place place() {
        return list.adapter() == rows ? list.place() : null;
    }

    /** The views go away for good. */
    void end() {
        count(null);
        removeCallbacks(showReading);
    }

    private void focused(FileItem i) {
        pane.current = i;
        pane.home.rowMoved(pane);
    }

    /** Shows whether this is the pane that the tools are for. */
    void active() {
        boolean now = pane.home.forTools() == pane;
        path.active(now);
        tabs.active(now);
        edge.setBackgroundColor(now ? k.accent : k.look.line);
    }

    // What shows.

    void fillPlaces() {
        placeRows.fill(pane.home.groups(), pane.home.tools(), t -> Deck.openTool(t.id));
        if (list.adapter() == placeRows) list.changed();
    }

    void update() {
        Tab t = pane.tab();
        Spot spot = t.spot();
        boolean other = t != shownTab || spot != shownSpot;
        if (other && t == shownTab) entering = way(shownSpot, spot);
        else if (other) entering = 0;
        shownTab = t;
        shownSpot = spot;
        tabs();
        if (other) path.set(spot);
        Lines.Adapter shows = spot == null ? placeRows : rows;
        if (list.adapter() != shows) list.adapter(shows);
        topLine();
        count(spot);
        if (spot == null) {
            head.setVisibility(GONE);
            filterLine.setVisibility(GONE);
            note(null);
            noState();
            reading(false);
            if (other) fillPlaces();
            list.cells(k.dp(270));
            enter();
            return;
        }
        Listing l = t.listing();
        rows.show(t);
        boolean grid = t.grid();
        if (other || l.version() != shownVersion || grid != shownGrid) {
            shownVersion = l.version();
            shownGrid = grid;
            if (other && t.place == null && t.wanted == null) list.place(null);
            list.cells(rows.cells());
            list.changed();
        } else {
            list.cells(rows.cells());
            list.bindAgain();
        }
        head.setVisibility(grid ? GONE : VISIBLE);
        head.set(t.mode().order);
        look.icon(grid ? Icons.GRID : Icons.LIST);
        if (t.place != null) {
            list.place(t.place);
            if (l.loaded()) t.place = null;
        }
        if (t.wanted != null) {
            int i = rows.find(t.wanted);
            if (i >= 0) {
                list.row(i);
                t.wanted = null;
            } else if (l.settled()) {
                t.wanted = null;
            }
        }
        arrivals(l);
        if (pane.current != null && rows.find(pane.current.path) < 0) pane.current = null;
        if (pane.current == null) pane.current = rows.item(list.row());
        counted(t, l);
        filter(t, l);
        note(l.note());
        states(t, l, spot);
        reading(l.loading() && !l.loaded());
        if (rows.count() > 0 || l.loaded() || l.problem() != null) enter();
    }

    @Override
    protected void onMeasure(int w, int h) {
        boolean now = MeasureSpec.getSize(w) < k.dp(NARROW);
        if (now != narrow) {
            narrow = now;
            topLine();
            if (pane.spot() != null) counted(pane.tab(), pane.tab().listing());
        }
        super.onMeasure(w, h);
    }

    /** In a narrow pane, the path needs the room: the view is in the folder's menu too, and only marks have to be counted. */
    private void topLine() {
        boolean files = pane.spot() != null;
        look.setVisibility(files && !narrow ? VISIBLE : GONE);
        count.setVisibility(files && (!narrow || !pane.tab().marked.isEmpty()) ? VISIBLE : GONE);
    }

    /** Deeper in comes from the right, and back up from the left. */
    private static int way(Spot from, Spot to) {
        if (to == null) return -1;
        if (from == null) return 1;
        for (Spot s = Closed.up(to); s != null; s = Closed.up(s)) if (s.equals(from)) return 1;
        for (Spot s = Closed.up(from); s != null; s = Closed.up(s)) if (s.equals(to)) return -1;
        return 0;
    }

    /** A short slide that says whether it went down or up. The list can be used all the time. */
    private void enter() {
        if (entering == 0) return;
        middle.setTranslationX(entering * k.dp(22));
        middle.setAlpha(0.25f);
        middle.animate().translationX(0).alpha(1).setDuration(130).start();
        entering = 0;
    }

    /** All of it comes in from there, for a swap of the panes. In parts of its own size. */
    void arrive(float x, float y) {
        setTranslationX(x * getWidth());
        setTranslationY(y * getHeight());
        setAlpha(0.2f);
        animate().translationX(0).translationY(0).alpha(1).setDuration(190).setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    /** Where the first of these can be seen, in the coordinates of the stage, or the middle of the list. */
    PointF place(Stage s, Set<String> paths) {
        for (int i = Math.max(0, list.firstShown()); list.adapter() == rows && i <= list.lastShown(); i++) {
            FileItem f = rows.item(i);
            View v = f == null || !paths.contains(f.path) ? null : list.view(i);
            if (v == null) continue;
            Rect r = Drag.on(s, v);
            return new PointF(Math.min(r.centerX(), r.left + k.dp(140)), r.centerY());
        }
        return landing(s);
    }

    /** Where files that come in land. */
    PointF landing(Stage s) {
        Rect r = Drag.on(s, list);
        return new PointF(r.centerX(), r.top + r.height() / 3f);
    }

    /** Files that the user has sent here have come in: the first one gets into view. */
    private void arrivals(Listing l) {
        if (!pane.expects) return;
        int first = -1;
        for (int i = 0; i < rows.count(); i++) {
            if (l.arrived(rows.item(i).path) == 0) continue;
            if (i >= list.firstShown() && i <= list.lastShown()) return;
            if (first < 0) first = i;
        }
        if (first >= 0) list.row(first);
    }

    private void tabs() {
        tabs.setVisibility(pane.tabs.size() > 1 ? VISIBLE : GONE);
        plus.setVisibility(pane.tabs.size() > 1 ? GONE : VISIBLE);
        List<String> names = new ArrayList<>();
        for (Tab t : pane.tabs) names.add(t.title());
        tabs.set(names, pane.at());
    }

    private void counted(Tab t, Listing l) {
        int marked = t.marked.size();
        if (marked == 0) {
            boolean known = l.problem() == null && l.loaded() || rows.count() > 0;
            count.label(known ? Texts.count(rows.count(), "item", "items") : "").on(false);
            return;
        }
        long size = size(t.marked());
        count.label(Texts.number(marked) + " marked" + (size > 0 && !narrow ? ", " + Texts.size(size) : "")).on(true);
    }

    /** All of them together, or -1 if the size of a folder isn't known. */
    private long size(List<FileItem> items) {
        long size = 0;
        for (FileItem i : items) {
            long one = i.size;
            if (i.folder) {
                Sizes.Size s = Registry.get().sizes().get(pane.tab().listing().source(), i.path);
                one = s == null || s.counting ? -1 : s.bytes;
            }
            if (one < 0) return -1;
            size += one;
        }
        return size;
    }

    private void filter(Tab t, Listing l) {
        boolean on = t.mode().filters();
        filterLine.setVisibility(on ? VISIBLE : GONE);
        if (on) filterText.setText("Only " + ViewMenu.words(t.mode()) + ": " + Texts.number(rows.count()) + " of " + Texts.count(l.count(), "item", "items"));
    }

    private void showAll() {
        pane.home.view(pane.spot(), pane.tab().mode().only("", Collections.emptySet()));
    }

    private void reading(boolean now) {
        removeCallbacks(showReading);
        if (now) postDelayed(showReading, SLOW);
        else reading.setVisibility(GONE);
    }

    private void showReading() {
        reading.setVisibility(VISIBLE);
    }

    private void count(Spot spot) {
        if (spot == counted) return;
        counted = spot;
        try {
            if (sizes != null) sizes.close();
        } catch (IOException ignored) {
            // It only stops counting.
        }
        sizes = null;
        if (spot == null || !PanesPage.sizes() || spot.source.can().contains(Can.FAR)) return;
        sizes = Registry.get().sizes().show(spot.source, spot.path, paths -> Work.main(() -> {
            rows.sizes(paths);
            if (counted == spot && !pane.tab().marked.isEmpty()) counted(pane.tab(), pane.tab().listing());
        }));
    }

    private void states(Tab t, Listing l, Spot spot) {
        if (!Access.has() && spot.source.file("/") != null) {
            state("access", Icons.LOCK, Deck.name() + " can't see your files yet", "Android asks you to allow it once. Nothing leaves the device.",
                    k.mainButton(null, "Allow access", Access::ask));
            return;
        }
        if (rows.count() > 0) {
            noState();
            return;
        }
        Exception e = l.problem();
        if (e != null) {
            SourceException.Kind kind = Deck.canSolve(spot.source, e) ? SourceException.kind(e) : null;
            Note way = SourceException.kind(e) == SourceException.Kind.DENIED ? Closed.advice(spot) : null;
            if (way != null) {
                state("closed " + way.text, Icons.LOCK, "This folder is closed", way.text, way.button == null ? null : k.mainButton(Icons.KEY, way.button, way.run));
            } else if (kind == SourceException.Kind.LOCKED) {
                state("locked", Icons.LOCK, "Locked", Say.why(e), k.mainButton(Icons.UNLOCK, "Unlock", () -> retry(e)));
            } else if (kind == SourceException.Kind.SIGN_IN) {
                state("sign in", Icons.KEY, "You are signed out", Say.why(e), k.mainButton(Icons.KEY, "Sign in", () -> retry(e)));
            } else {
                boolean away = SourceException.kind(e) == SourceException.Kind.OFFLINE;
                state("problem " + e.getMessage(), away ? Icons.PLUG : Icons.WARNING, away ? "Not connected" : "This folder can't be shown", Say.why(e), k.mainButton(Icons.REFRESH, "Try again", () -> retry(e)));
            }
        } else if (!l.loaded()) {
            noState();
        } else if (t.mode().filters()) {
            state("filter", Icons.FILTER, "Nothing fits the filter", Texts.count(l.count(), "item is", "items are") + " in this folder.",
                    k.button(Icons.CLOSE, "Show all", this::showAll));
        } else if (l.count() > 0) {
            state("hidden", Icons.EYE_OFF, "Only hidden files", Texts.count(l.count(), "name starts", "names start") + " with a dot.",
                    k.button(Icons.EYE, "Show them", () -> pane.home.view(spot, t.mode().hidden(true))));
        } else {
            empty();
        }
    }

    /** What can be done with an empty folder: put something in. */
    private void empty() {
        Pick p = pane.pickFolder();
        Btn make = null;
        boolean copies = false;
        for (Action a : Registry.get().actions()) {
            if (make == null && a.group() == Action.Group.MAKE && a.fits(p)) make = k.button(a.icon, a.label(p), () -> a.start(pane.pickFolder()));
            copies |= COPY.same(a.button());
        }
        copies &= p.can(Can.WRITE);
        state("empty " + copies + (make != null), Icons.FOLDER_LINES, "Empty folder", copies ? COPY.text() + " in the other pane copies files here." : null, make);
    }

    private void retry(Exception e) {
        Tab t = pane.tab();
        if (e instanceof SourceException && Deck.canSolve(t.spot().source, e)) {
            Deck.solve(t.spot().source, (SourceException) e, ok -> {
                if (ok) pane.refresh();
            });
        } else {
            pane.refresh();
        }
    }

    private void noState() {
        state("", null, null, null, null);
    }

    private void state(String name, Icon icon, String title, String text, Btn button) {
        if (name.equals(stateNow)) return;
        stateNow = name;
        Stage s = Stage.of(this);
        boolean had = s != null && s.focus() == target();
        if (state != null) middle.removeView(state);
        state = icon == null ? null : k.empty(icon, title, text, button);
        stateButton = button;
        if (state != null) middle.addView(state);
        if (had) s.focus(target());
    }

    private void note(Note n) {
        noteLine.removeAllViews();
        noteLine.setVisibility(n == null ? GONE : VISIBLE);
        if (n == null) return;
        TextView t = k.text(Type.NOTE, n.text, n.warning ? k.look.warn : k.look.text);
        k.pad(t, 14, 6);
        noteLine.addView(k.grow(t));
        if (n.hasBar()) noteLine.addView(k.bar(n.part), new LayoutParams(k.dp(120), LayoutParams.WRAP_CONTENT));
        if (n.button != null) noteLine.addView(k.button(n.button, n.run));
        noteLine.addView(k.gap(8));
    }

    // Files and places.

    private void open(Place p) {
        if (p.run() != null) {
            p.run().run();
            return;
        }
        Work.run(stop -> Spot.parse(p.saved()), pane::go, Say::failed);
    }

    @Override
    public void open(FileItem i) {
        if (!pane.tab().marked.isEmpty() && !pane.home.ringShows()) {
            mark(i);
            return;
        }
        pane.home.open(pane, i);
    }

    @Override
    public void mark(FileItem i) {
        pane.tab().mark(i);
        pane.changed();
    }

    @Override
    public void held(FileItem i) {
        // The menu waits until the finger is up, because it may be about to drag what is marked.
        menuNext = pane.tab().marked.contains(i.path);
        if (!menuNext) mark(i);
    }

    @Override
    public void letGo(FileItem i) {
        if (menuNext) pane.home.menu(pane.pick(i));
        menuNext = false;
    }

    @Override
    public boolean pulled(FileItem i) {
        menuNext = false;
        Stage s = Stage.of(this);
        Pick what = pane.pick(i);
        View row = list.view(rows.find(i.path));
        if (s == null || what == null || row == null) return false;
        s.grab(new Drag(pane.home, pane, what, s, Drag.on(s, row)));
        return true;
    }

    @Override
    public void heldEmpty() {
        if (pane.spot() != null) pane.home.menu(pane.pickFolder());
    }

    /** What files would go to if they were let go at this place of the stage, or null. */
    Drag.Target target(Stage s, float x, float y, Pick what) {
        Rect r = Drag.on(s, path), box = new Rect();
        if (r.contains((int) x, (int) y)) {
            Spot to = path.spotAt(x - r.left, box);
            box.offset(r.left, r.top);
            return to == null ? null : target(to, to.name(), box, null, what);
        }
        r = Drag.on(s, list);
        if (!r.contains((int) x, (int) y)) return null;
        int i = list.rowAt(x - r.left, y - r.top);
        View row = i < 0 ? null : list.view(i);
        if (row != null) box = Drag.on(s, row);
        if (!box.intersect(r)) box = r;
        if (list.adapter() == placeRows) {
            Place p = placeRows.place(i);
            return p == null || p.run() != null || p.saved() == null ? null : new Drag.Target(p.name, p.saved(), box, null);
        }
        FileItem f = rows.item(i);
        if (f != null && f.folder && pane.tab().listing() != null) {
            Spot in = new Spot(pane.tab().listing().source(), f.path);
            Drag.Target t = target(in, f.name, box, () -> pane.go(in), what);
            if (t != null) return t;
        }
        return pane.spot() == null ? null : target(pane.spot(), pane.spot().name(), r, null, what);
    }

    private static Drag.Target target(Spot to, String name, Rect box, Runnable enter, Pick what) {
        if (!to.source.can().contains(Can.WRITE) || to.equals(what.spot())) return null;
        if (to.source.id().equals(what.source.id())) {
            // Nothing can go into itself.
            for (FileItem i : what.items) if (i.folder && (to.path.equals(i.path) || to.path.startsWith(i.path + "/"))) return null;
        }
        return new Drag.Target(name, to.save(), box, enter);
    }

    @Override
    public void heldIcon(FileItem i) {
        pane.tab().markUpTo(i);
        pane.changed();
    }

    /** Marks the row with the focus and goes on to the next one. While the button is held, all rows get what the first one got. */
    void markCurrent(boolean again) {
        FileItem i = rows.item(list.row());
        if (i == null) return;
        Tab t = pane.tab();
        boolean on = again ? t.marked.contains(t.anchor) : !t.marked.contains(i.path);
        if (again && i.path.equals(t.anchor)) return;
        t.mark(i, on);
        pane.changed();
        if (list.row() + 1 < rows.count()) list.row(list.row() + 1);
    }

    boolean placeMenu() {
        return placeRows.menu(list.row());
    }

    private void marks() {
        Tab t = pane.tab();
        List<FileItem> all = t.items(), marked = t.marked(), of = marked.isEmpty() ? all : marked;
        int folders = 0;
        for (FileItem i : of) if (i.folder) folders++;
        int files = of.size() - folders;
        long size = size(of);
        String words = folders == 0 ? "" : Texts.count(folders, "folder", "folders");
        if (files > 0) words += (words.isEmpty() ? "" : ", ") + Texts.count(files, "file", "files");
        if (size > 0) words += ", " + Texts.size(size);
        Menu m = new Menu(Texts.count(of.size(), "item", "items") + (marked.isEmpty() ? "" : " marked")).note(words).icon(Icons.CHECK_ALL, 0);
        if (marked.size() < all.size()) m.add(Icons.CHECK_ALL, "Mark all", () -> change(t::markAll));
        if (!marked.isEmpty()) {
            m.add(Icons.CLOSE, "Take the marks away", pane::unmark);
            m.add(Icons.SWAP, "Mark the others instead", () -> change(t::markOthers));
        }
        m.add(Icons.SEARCH, "Mark by name…", this::markByName);
        FileItem now = pane.current;
        String ending = now == null || now.folder ? "" : FilePath.ending(now.name);
        if (!ending.isEmpty()) {
            Icon icon = Icons.of(Kind.of(now));
            m.add(icon, "Mark all ." + ending + " files", () -> mark(i -> !i.folder && FilePath.ending(i.name).equals(ending)));
        }
        m.show();
    }

    private void change(Runnable what) {
        what.run();
        pane.changed();
    }

    private void mark(Predicate<FileItem> which) {
        for (FileItem i : pane.tab().items()) if (which.test(i)) pane.tab().marked.add(i.path);
        pane.changed();
    }

    private void markByName() {
        String[] typed = {""};
        new Ask("Mark by name").icon(Icons.SEARCH).view(k -> {
            Field f = k.field("Part of the name, or a pattern like *.jpg", typed[0]);
            f.onChange(s -> typed[0] = s);
            return f;
        }).main("Mark", () -> {
            if (typed[0].trim().isEmpty()) return;
            Predicate<String> names = ViewMode.names(typed[0]);
            mark(i -> names.test(i.name));
        }).cancel("Cancel").show();
    }

    // Tabs.

    @Override
    public void front(int i) {
        pane.front(i);
        pane.home.focusList(pane);
    }

    @Override
    public void close(int i) {
        pane.close(i);
        pane.home.focusList(pane);
    }

    @Override
    public void menu(int i) {
        Tab t = pane.tabs.get(i);
        Spot s = t.spot();
        Menu m = new Menu(t.title()).icon(Icons.FOLDER, k.accent);
        if (s != null) {
            m.note(s.source.name());
            m.add(Icons.COPY, "The same once more", () -> pane.newTab(s, true));
            m.add(Icons.SWAP, "Over to the other pane", () -> {
                pane.home.opposite(pane).newTab(s, true);
                pane.close(pane.tabs.indexOf(t));
            });
            m.line();
        }
        m.add(Icons.CLOSE, "Close", () -> pane.close(pane.tabs.indexOf(t)));
        m.add(Icons.CLOSE, "Close all others", () -> pane.closeOthers(pane.tabs.indexOf(t)));
        m.show();
    }

    @Override
    public void add() {
        pane.newTab(null, true);
        pane.home.focusList(pane);
    }

    // The path.

    @Override
    public void go(Spot folder) {
        pane.goUpTo(folder);
        pane.home.focusList(pane);
    }

    @Override
    public void inside(Spot folder, String next, float x) {
        drop(x, next).in(folder).show();
    }

    @Override
    public void above(List<Spot> folders, float x) {
        drop(x, null).of(folders).show();
    }

    private FolderDrop drop(float x, String current) {
        Stage s = Stage.of(this);
        int[] mine = new int[2], its = new int[2];
        path.getLocationInWindow(mine);
        s.getLocationInWindow(its);
        return new FolderDrop(k, mine[0] - its[0] - s.getPaddingLeft() + Math.round(x), mine[1] - its[1] - s.getPaddingTop() + path.getHeight(), current, this::go);
    }

    @Override
    public void here() {
        if (pane.spot() != null) pane.home.menu(pane.pickFolder());
        else pane.home.focusList(pane);
    }
}
