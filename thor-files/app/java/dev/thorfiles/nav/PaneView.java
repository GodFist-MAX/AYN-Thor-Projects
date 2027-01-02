package dev.thorfiles.nav;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Access;
import dev.thorfiles.app.Deck;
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
import java.util.function.Predicate;

/** One pane on the display: its tabs, where it is, and what is there. */
final class PaneView extends LinearLayout implements FileRows.Taps, Crumbs.Taps, TabStrip.Taps {
    private static final long SLOW = 350;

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

    private static LayoutParams wide() {
        return new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
    }

    Lines list() {
        return list;
    }

    View path() {
        return path;
    }

    /** What has the focus while nothing else does: the files, or the button that stands in their place. */
    View target() {
        return stateButton != null ? stateButton : list;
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
        pane.home.focusMoved();
    }

    /** Shows whether this is the pane that the tools are for. */
    void active() {
        boolean now = pane.home.front() == pane;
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
        shownTab = t;
        shownSpot = spot;
        tabs();
        if (other) path.set(spot);
        Lines.Adapter shows = spot == null ? placeRows : rows;
        if (list.adapter() != shows) list.adapter(shows);
        int there = spot == null ? GONE : VISIBLE;
        count.setVisibility(there);
        look.setVisibility(there);
        count(spot);
        if (spot == null) {
            head.setVisibility(GONE);
            filterLine.setVisibility(GONE);
            note(null);
            noState();
            reading(false);
            if (other) fillPlaces();
            list.cells(k.dp(270));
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
            } else if (l.loaded()) {
                t.wanted = null;
            }
        }
        if (pane.current != null && rows.find(pane.current.path) < 0) pane.current = null;
        if (pane.current == null) pane.current = rows.item(list.row());
        counted(t, l);
        filter(t, l);
        note(l.note());
        states(t, l, spot);
        reading(l.loading() && !l.loaded());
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
            count.label(l.loaded() || rows.count() > 0 ? Texts.count(rows.count(), "item", "items") : "").on(false);
            return;
        }
        long size = size(t.marked());
        count.label(Texts.number(marked) + " marked" + (size > 0 ? ", " + Texts.size(size) : "")).on(true);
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
            state("access", Icons.LOCK, "FileDeck can't see your files yet", "Android asks you to allow it once. Nothing leaves the device.",
                    k.mainButton(null, "Allow access", Access::ask));
            return;
        }
        if (rows.count() > 0) {
            noState();
            return;
        }
        Exception e = l.problem();
        if (e != null) {
            boolean locked = Deck.canSolve(spot.source, e);
            state("problem " + e.getMessage(), locked ? Icons.LOCK : Icons.WARNING, locked ? "Locked" : "This folder can't be shown", Say.why(e),
                    k.mainButton(locked ? Icons.UNLOCK : Icons.REFRESH, locked ? "Unlock" : "Try again", () -> retry(e)));
        } else if (!l.loaded()) {
            noState();
        } else if (t.mode().filters()) {
            state("filter", Icons.FILTER, "Nothing fits the filter", Texts.count(l.count(), "item is", "items are") + " in this folder.",
                    k.button(Icons.CLOSE, "Show all", this::showAll));
        } else if (l.count() > 0) {
            state("hidden", Icons.EYE_OFF, "Only hidden files", Texts.count(l.count(), "name starts", "names start") + " with a dot.",
                    k.button(Icons.EYE, "Show them", () -> pane.home.view(spot, t.mode().hidden(true))));
        } else {
            state("empty", Icons.FOLDER_LINES, "Empty folder", null, null);
        }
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
        pane.current = i;
        if (pane.tab().marked.contains(i.path)) pane.home.menu(pane.pick(i));
        else mark(i);
    }

    @Override
    public void heldIcon(FileItem i) {
        pane.current = i;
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
