package dev.thorfiles.nav;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Access;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Place;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Note;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

/** One pane on the display: where it is, and what is there. */
final class PaneView extends LinearLayout implements FileRows.Taps {
    private final Kit k;
    private final PaneModel pane;
    private final FileRows rows;
    private final PlaceRows placeRows;
    private final Lines list;
    private final FrameLayout middle;
    private final LinearLayout top, noteLine;
    private TextView path, count;
    private View state;
    private Tab shownTab;
    private Spot shownSpot;
    private int shownVersion = -1;
    private String stateNow = "";

    PaneView(Kit kit, PaneModel pane) {
        super(kit.context);
        k = kit.pane(!pane.first);
        this.pane = pane;
        setOrientation(VERTICAL);
        setBackgroundColor(k.look.ground);

        path = k.text(Type.HEAD, "");
        path.setSingleLine(true);
        count = k.text(Type.NOTE, "", k.look.dim);
        top = k.line(k.iconButton(Icons.UP, "Up", this::up), k.gap(6), k.grow(path), count, k.gap(10));
        top.setBackgroundColor(k.look.bar);
        top.setMinimumHeight(k.dp(44));
        addView(top);

        noteLine = k.line();
        noteLine.setBackgroundColor(k.look.bar);
        addView(noteLine, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        rows = new FileRows(k, this);
        placeRows = new PlaceRows(k, this::open);
        // One list for both, so that the focus stays where it is when a place opens.
        list = new Lines(k, rows);
        list.onRow(i -> focused(list.adapter() == rows ? rows.item(i) : null));
        middle = new FrameLayout(k.context);
        middle.addView(list);
        addView(k.growDown(middle));
        pane.view(this);
        update();
    }

    Lines list() {
        return list;
    }

    Lines.Place place() {
        return list.adapter() == rows ? list.place() : null;
    }

    private void up() {
        pane.up();
    }

    private void focused(FileItem i) {
        pane.current = i;
        pane.home.focusMoved();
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
        Lines.Adapter shows = spot == null ? placeRows : rows;
        if (list.adapter() != shows) list.adapter(shows);
        path.setText(spot == null ? "Places" : spot.source.name() + (spot.path.equals("/") ? "" : spot.path.replace("/", "  ›  ")));
        if (spot == null) {
            count.setText("");
            note(null);
            state("", null);
            if (other) fillPlaces();
            return;
        }
        Listing l = t.listing();
        rows.show(t);
        if (other || l.version() != shownVersion) {
            shownVersion = l.version();
            if (other && t.place == null && t.wanted == null) list.place(null);
            list.changed();
        } else {
            list.bindAgain();
        }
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
        int marked = t.marked.size();
        count.setText(marked > 0 ? marked + " marked" : rows.count() == 0 ? "" : String.valueOf(rows.count()));
        note(l.note());
        states(l, spot);
    }

    private void states(Listing l, Spot spot) {
        if (!Access.has() && spot.source.file("/") != null) {
            state("access", k.empty(Icons.LOCK, "FileDeck can't see your files yet",
                    "Android asks you to allow it once. Nothing leaves the device.", k.mainButton(null, "Allow access", Access::ask)));
            return;
        }
        if (rows.count() > 0) {
            state("", null);
            return;
        }
        Exception e = l.problem();
        if (e != null) {
            boolean locked = Deck.canSolve(spot.source, e);
            state("problem " + e.getMessage(), k.empty(locked ? Icons.LOCK : Icons.WARNING, locked ? "Locked" : "This folder can't be shown", Say.why(e),
                    k.mainButton(locked ? Icons.UNLOCK : Icons.REFRESH, locked ? "Unlock" : "Try again", () -> retry(e))));
        } else if (l.loaded()) {
            boolean hidden = l.count() > 0;
            state("empty " + hidden, k.empty(Icons.FOLDER_LINES, hidden ? "Nothing to show" : "Empty folder",
                    hidden ? "Everything in here is hidden." : null, null));
        } else {
            state("", null);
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

    private void state(String name, View v) {
        if (name.equals(stateNow)) return;
        stateNow = name;
        if (state != null) middle.removeView(state);
        state = v;
        if (v != null) middle.addView(v);
    }

    private void note(Note n) {
        noteLine.removeAllViews();
        noteLine.setVisibility(n == null ? GONE : VISIBLE);
        if (n == null) return;
        TextView t = k.text(Type.NOTE, n.text, n.warning ? k.look.warn : k.look.text);
        k.pad(t, 14, 6);
        noteLine.addView(k.grow(t));
        if (n.hasBar()) {
            Bar b = k.bar(n.part);
            noteLine.addView(b, new LayoutParams(k.dp(120), LayoutParams.WRAP_CONTENT));
        }
        if (n.button != null) {
            Btn b = k.button(n.button, n.run);
            noteLine.addView(b);
        }
        noteLine.addView(k.gap(8));
    }

    // What the user does.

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
        list.changed(rows.find(i.path));
        update();
        pane.home.changed(pane);
    }

    @Override
    public void held(FileItem i) {
        pane.current = i;
        pane.home.menu(pane.pick(i));
    }

    void markCurrent() {
        FileItem i = rows.item(list.row());
        if (i == null) return;
        mark(i);
        if (list.row() + 1 < rows.count()) list.row(list.row() + 1);
    }

    boolean placeMenu() {
        return placeRows.menu(list.row());
    }
}
