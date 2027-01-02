package dev.thorfiles.scan.screens;

import android.graphics.Bitmap;
import android.view.View;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.scan.FileTable;
import dev.thorfiles.scan.Query;
import dev.thorfiles.scan.Search;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** What a search has found. It is marked and opened as in a pane. A mark stays for as long as its file is among the results. */
final class FileList extends Lines.Adapter {
    /** A viewer can go on to so many files before and after the one that was opened. */
    private static final int AROUND = 200;
    private static final long CALM = 200;
    private static final int PLAIN = 0, WITH_TEXT = 1;

    private final Runnable picked;
    private final BitSet marks = new BitSet();
    private final Runnable watch = this::watch;
    private Search search;
    private Search.Results shown;
    private Lines list;
    private Kit k;
    private boolean severalPlaces;
    private int anchor = FileTable.NONE;
    private boolean anchorOn;

    /** "picked" runs when something else is marked. */
    FileList(Runnable picked) {
        this.picked = picked;
    }

    void of(Search s, boolean severalPlaces) {
        search = s;
        shown = s.results();
        this.severalPlaces = severalPlaces;
        marks.clear();
        anchor = FileTable.NONE;
        if (list != null) list.changed();
    }

    /** The view is made anew for each display and for each look. */
    void on(Lines l) {
        list = l;
        list.onScroll(this::scrolled);
        scrolled();
    }

    /** Shows the newest results. */
    void follow() {
        Search.Results now = search.results();
        if (now == shown) return;
        boolean other = !now.query.equals(shown.query);
        shown = now;
        if (!marks.isEmpty()) {
            BitSet there = new BitSet();
            for (int i = 0; i < now.size(); i++) there.set(now.row(i));
            marks.and(there);
            picked.run();
        }
        if (list == null) return;
        list.changed();
        if (other) list.toTop();
        scrolled();
    }

    Search.Results shown() {
        return shown;
    }

    private void scrolled() {
        Work.never(watch);
        Work.later(CALM, watch);
    }

    private void watch() {
        if (!list.isAttachedToWindow()) return;
        int from = Math.max(0, list.firstShown()), to = Math.min(list.lastShown(), count() - 1);
        int[] rows = new int[Math.max(0, to - from + 1)];
        for (int i = 0; i < rows.length; i++) rows[i] = shown.row(from + i);
        search.watch(rows);
    }

    // Marks.

    boolean isMarked() {
        return !marks.isEmpty();
    }

    int markedCount() {
        return marks.cardinality();
    }

    long markedBytes() {
        long bytes = 0;
        for (int row = marks.nextSetBit(0); row >= 0; row = marks.nextSetBit(row + 1)) bytes += Math.max(0, search.table.size(row));
        return bytes;
    }

    void unmark() {
        marks.clear();
        anchor = FileTable.NONE;
        list.bindAgain();
        picked.run();
    }

    void markAll() {
        for (int i = 0; i < count(); i++) marks.set(shown.row(i));
        list.bindAgain();
        picked.run();
    }

    /** What is marked, in the order in which it shows, or the row with the focus if the controller is in the list. */
    List<Integer> chosen() {
        List<Integer> rows = new ArrayList<>();
        if (marks.isEmpty()) {
            if (isInUse()) rows.add(shown.row(list.row()));
            return rows;
        }
        for (int i = 0; i < count(); i++) if (marks.get(shown.row(i))) rows.add(shown.row(i));
        return rows;
    }

    /** Whether the ring is around one of the rows. */
    boolean isInUse() {
        Stage s = list == null ? null : Stage.of(list);
        return s != null && s.ringShows() && s.focus() == list && list.row() >= 0 && list.row() < count();
    }

    private void mark(int i, boolean on) {
        int row = shown.row(i);
        marks.set(row, on);
        anchor = row;
        anchorOn = on;
        list.changed(i);
        picked.run();
    }

    private void markUpTo(int i) {
        int from = -1;
        for (int n = 0; n < count() && from < 0; n++) if (shown.row(n) == anchor) from = n;
        if (from < 0) from = i;
        for (int n = Math.min(from, i); n <= Math.max(from, i); n++) marks.set(shown.row(n));
        list.bindAgain();
        picked.run();
    }

    // The list.

    @Override
    public int count() {
        return shown == null || shown.wrong != null ? 0 : shown.size();
    }

    @Override
    public int kind(int i) {
        return shown.find(shown.row(i)) == null ? PLAIN : WITH_TEXT;
    }

    @Override
    public int height(int kind, int width) {
        return HitRow.heightOf(Kit.of(list), kind == WITH_TEXT);
    }

    @Override
    public View make(Kit kit, int kind) {
        k = kit;
        return new HitRow(kit);
    }

    @Override
    public void bind(View v, int i) {
        HitRow r = (HitRow) v;
        int row = shown.row(i);
        FileSource s = search.table.source(row);
        FileItem f = search.table.item(row);
        Kind kind = search.table.kind(row);
        if (f.folder) r.solidIcon(Icons.FOLDER, k.accent);
        else r.icon(f.link ? Icons.LINK : Icons.of(kind), k.look.kind(kind));
        Bitmap b = Thumbs.get(s, f, k.dp(34), () -> bindAgain(row));
        if (b != null) r.picture(b);
        r.set(f.name, shown.query.marks(f.name), shown.find(row), folder(s, f.path), f.folder ? "" : Texts.size(f.size), Texts.when(f.modified));
        r.marked(marks.get(row));
        r.onIcon(() -> { });
    }

    private void bindAgain(int row) {
        for (int i = Math.max(0, list.firstShown()); i <= list.lastShown() && i < count(); i++) if (shown.row(i) == row) list.changed(i);
    }

    private String folder(FileSource s, String path) {
        String in = FilePath.parent(path);
        if (in == null || in.equals("/")) return s.name();
        return severalPlaces ? s.name() + in : in.substring(1);
    }

    @Override
    public Object id(int i) {
        return shown.row(i);
    }

    @Override
    public void click(int i) {
        Stage s = Stage.of(list);
        if (!marks.isEmpty() && (s == null || !s.ringShows())) mark(i, !marks.get(shown.row(i)));
        else open(i);
    }

    private void open(int i) {
        FileTable table = search.table;
        int row = shown.row(i);
        FileItem f = table.item(row);
        Spot at = new Spot(table.source(row), f.path);
        if (f.folder) {
            Deck.show(at);
            return;
        }
        List<FileItem> around = new ArrayList<>();
        for (int n = Math.max(0, i - AROUND); n < Math.min(count(), i + AROUND); n++) {
            int other = shown.row(n);
            if (!table.is(other, FileTable.FOLDER) && table.source(other) == at.source) around.add(table.item(other));
        }
        Deck.openFile(at, f, around);
    }

    @Override
    public void icon(int i) {
        mark(i, !marks.get(shown.row(i)));
    }

    @Override
    public void hold(int i) {
        if (marks.get(shown.row(i))) Picks.menu(Picks.of(search.table, chosen()));
        else mark(i, true);
    }

    @Override
    public void holdIcon(int i) {
        markUpTo(i);
    }

    /** Marks the row with the focus and goes on. While the button is held, all rows get what the first one got. */
    @Override
    public boolean press(Press p, int i) {
        if (!p.is(Press.Key.X)) return false;
        if (!p.again) mark(i, !marks.get(shown.row(i)));
        else if (shown.row(i) != anchor) mark(i, anchorOn);
        if (i + 1 < count()) list.row(i + 1);
        return true;
    }

    @Override
    public String bubble(int i) {
        FileTable t = search.table;
        int row = shown.row(i);
        Query q = shown.query;
        if (q.by() == Query.By.SIZE) return Texts.size(t.size(row));
        if (q.by() == Query.By.NAME) return t.name(row).substring(0, t.name(row).offsetByCodePoints(0, 1));
        return q.by() == Query.By.TIME || q.name().trim().isEmpty() ? Texts.when(t.time(row)) : null;
    }
}
