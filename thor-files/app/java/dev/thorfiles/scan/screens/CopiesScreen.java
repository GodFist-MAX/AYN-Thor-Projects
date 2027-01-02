package dev.thorfiles.scan.screens;

import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.screens.Hub;
import dev.thorfiles.scan.Analysis;
import dev.thorfiles.scan.Duplicates;
import dev.thorfiles.scan.FileTable;
import dev.thorfiles.scan.Marks;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Toggle;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Files that are there more than once. They were compared by what is in them, whatever they are called. One of each
 * always stays: the last one without a mark doesn't take one, and the queue looks again right before it deletes.
 */
final class CopiesScreen extends LowScreen {
    private static final long CALM = 200;
    private static final int HEAD = 0, FILE = 1, FOLDERS = 12;
    private static final int[] NO_MARKS = {};

    private final Analysis analysis;
    private final Duplicates twice;
    private final Marks marks;
    private final Groups groups = new Groups();
    private final Runnable watch = this::watch;
    private final boolean severalPlaces;
    private Duplicates.Results now;
    private Lines.Place scrolled;
    /** Whether the button that is still held gives marks or takes them away. The first file decides it. */
    private boolean heldOn;

    private Lines list;
    private FrameLayout middle;
    private View nothing;
    private String nothingSays;
    private TextView sum, state;
    private Bar progress;
    private Btn delete, none;
    private Toggle hidden;

    CopiesScreen(Analysis analysis) {
        this.analysis = analysis;
        twice = analysis.duplicates();
        now = twice.results();
        marks = new Marks(analysis.table, now);
        severalPlaces = analysis.places().size() > 1;
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), b = bottom == null ? k : Kit.of(bottom);
        boolean wide = bottom != null || isWide(top, k);
        list = new Lines(k, groups);
        list.onScroll(this::scrolled);
        middle = new FrameLayout(k.context);
        middle.addView(list);
        nothing = null;
        nothingSays = null;
        sum = b.text(Type.TITLE, "");
        state = b.text(Type.NOTE, "", b.look.dim);
        progress = b.bar(-1);
        delete = b.dangerButton(Icons.TRASH, "", this::ask);
        none = b.button(Icons.CLOSE, "None", this::unmark);
        hidden = b.toggle("Hidden files too", "And those in hidden folders, which often belong to an app", twice.hidden(), this::hidden);
        View head = b.pad(b.column(b.pad(b.head("Duplicates in " + Places.called(analysis.places())), 0, 0), b.gap(4), sum, b.gap(2), state, b.gap(8), progress), 18, 10);
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) bottom.setBackgroundColor(b.look.ground);
        if (wide) {
            LinearLayout ways = b.column(b.pad(b.head("Mark what can go"), 18, 4));
            for (Way w : Way.values()) ways.addView(b.link(w.icon, w.label, w.note, () -> mark(w)));
            ways.addView(hidden);
            View end = b.pad(b.column(b.text(Type.NOTE, "One of each always stays.", b.look.dim), b.gap(8), b.flow(delete)), 18, 10);
            View form = b.column(head, b.growDown(b.scroll(ways)), end);
            if (bottom != null) {
                Kit.fill(top, middle);
                Kit.fill(bottom, form);
            } else {
                LinearLayout both = new LinearLayout(k.context);
                both.addView(form, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 9));
                both.addView(middle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 12));
                Kit.fill(top, both);
            }
            down(form);
        } else {
            ViewGroup ends = k.pad(k.flow(k.button(Icons.CHECK_ALL, "Mark what can go…", this::ways), none, delete), 16, 8);
            ends.setBackgroundColor(k.look.bar);
            Kit.fill(top, k.column(head, k.growDown(middle), ends));
        }
        if (scrolled != null) list.place(scrolled);
        follow();
    }

    @Override
    protected void detach() {
        scrolled = list.place();
        Work.never(watch);
    }

    /** Shows what is known by now. */
    void follow() {
        if (list == null) return;
        Duplicates.Results r = twice.results();
        if (r != now) {
            now = r;
            marks.follow(r);
            list.changed();
        }
        boolean runs = twice.isStarted() && r.runs;
        sum.setText(!twice.isStarted() ? "Not looked for yet" : r.groups() == 0 ? runs ? "Looking for them" : "No file is there twice"
                : Texts.count(r.extra, "file", "files") + " too many, " + Texts.size(r.gain));
        String read = r.left > 0 ? "Compared " + Texts.size(r.read) + " of " + Texts.size(r.read + r.left) : "Looking through the files";
        String closed = r.unread == 0 ? "" : Texts.count(r.unread, "file", "files") + " of the same size can't be read";
        state.setText(runs ? read : closed.isEmpty() ? r.groups() == 0 ? " " : Texts.count(r.groups(), "file is", "files are") + " there more than once" : closed);
        progress.setVisibility(runs ? View.VISIBLE : View.INVISIBLE);
        progress.set(r.left > 0 ? r.read / (double) (r.read + r.left) : -1);
        nothing();
        marked();
        scrolled();
    }

    private void nothing() {
        String says = now.groups() > 0 ? null : !twice.isStarted() ? "far" : now.runs ? "runs" : "none";
        if (Objects.equals(says, nothingSays)) return;
        nothingSays = says;
        if (nothing != null) middle.removeView(nothing);
        nothing = says == null ? null : nothing(Kit.of(middle));
        if (nothing != null) middle.addView(nothing, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private View nothing(Kit k) {
        if (!twice.isStarted()) {
            return k.empty(Icons.CLOUD, "These files are far away", "To compare them, all files of the same size have to be read from there.", k.mainButton(Icons.SEARCH, "Compare them", this::start));
        }
        if (now.runs) return k.empty(Icons.COPY, "Looking for duplicates", "The largest files come first.", null);
        return k.empty(Icons.CHECK, "No duplicates", twice.hidden() ? null : "Hidden files weren't compared.", null);
    }

    private void start() {
        twice.start();
        follow();
    }

    private void hidden(boolean on) {
        twice.hidden(on);
        follow();
    }

    /** Something else is marked. */
    private void marked() {
        boolean any = marks.count() > 0;
        delete.label(any ? "Delete " + Texts.count(marks.count(), "file", "files") + ", " + Texts.size(marks.bytes()) : "Delete").enabled(any);
        none.setVisibility(any ? View.VISIBLE : View.GONE);
        changed();
    }

    // What can go.

    private enum Way {
        NEWEST("All but the newest", "Keeps the file that was changed last", Icons.CLOCK),
        OLDEST("All but the oldest", "Keeps the one that was there first", Icons.CLOCK),
        FOLDER("All but those in one folder…", "Keeps what is in there, and marks the same files elsewhere", Icons.FOLDER_LINES),
        NONE("None", "Takes all marks away", Icons.CLOSE);

        final String label, note;
        final Icon icon;

        Way(String label, String note, Icon icon) {
            this.label = label;
            this.note = note;
            this.icon = icon;
        }
    }

    private void mark(Way w) {
        switch (w) {
            case NEWEST:
                marks.keepNewest();
                break;
            case OLDEST:
                marks.keepOldest();
                break;
            case FOLDER:
                askFolder();
                return;
            case NONE:
                marks.clear();
                break;
            default:
                throw new AssertionError(w);
        }
        list.bindAgain();
        marked();
    }

    private void unmark() {
        mark(Way.NONE);
    }

    private void ways() {
        Menu m = new Menu("Mark what can go").icon(Icons.COPY, 0);
        for (Way w : Way.values()) m.add(w.icon, w.label, () -> mark(w));
        m.line().check("Hidden files too", twice.hidden(), () -> hidden(!twice.hidden())).show();
    }

    private void askFolder() {
        Duplicates.Results in = now;
        Work.run(stop -> Marks.folders(analysis.table, in, FOLDERS), this::askFolder, Say::failed);
    }

    private void askFolder(Map<Integer, Integer> folders) {
        if (!isOpen()) return;
        Menu m = new Menu("Keep what is in").icon(Icons.FOLDER_LINES, 0).note(folders.isEmpty() ? "No folder has files that are in another one too." : "The same files elsewhere get a mark.");
        folders.forEach((row, many) -> m.add(Icons.FOLDER, place(row) + ", " + Texts.count(many, "file", "files"), () -> {
            marks.keepIn(row);
            list.bindAgain();
            marked();
        }));
        m.show();
    }

    /** A folder with the way to it, because many have the same name. */
    private String place(int row) {
        FileTable t = analysis.table;
        String path = t.path(row);
        if (path.equals("/")) return t.source(row).name();
        return severalPlaces ? t.source(row).name() + path : path.substring(1);
    }

    private void ask() {
        if (marks.count() == 0) return;
        String many = Texts.count(marks.count(), "file", "files");
        new Ask("Delete " + many + "?").icon(Icons.TRASH)
                .text("One of each stays. The others go to the trash where there is one, so their " + Texts.size(marks.bytes()) + " are free once you have emptied it.")
                .danger("Delete " + many, this::delete).cancel("Cancel").show();
    }

    private void delete() {
        Hub.ops().dropCopies(marks.same());
        unmark();
    }

    // The list.

    private void scrolled() {
        Work.never(watch);
        Work.later(CALM, watch);
    }

    private void watch() {
        if (!list.isAttachedToWindow()) return;
        List<Integer> rows = new ArrayList<>();
        for (int i = Math.max(0, list.firstShown()); i <= list.lastShown() && i < groups.count(); i++) if (groups.kind(i) == FILE) rows.add(now.row(groups.file(i)));
        analysis.watch(rows.stream().mapToInt(Integer::intValue).toArray());
    }

    private final class Groups extends Lines.Adapter {
        /** The group that a line belongs to. Each one has a heading. */
        private int group(int i) {
            int low = 0, high = now.groups() - 1;
            while (low < high) {
                int mid = (low + high + 1) >>> 1;
                if (now.start(mid) + mid <= i) low = mid;
                else high = mid - 1;
            }
            return low;
        }

        /** The line of a group's heading. */
        private int head(int group) {
            return now.start(group) + group;
        }

        int file(int i) {
            return i - group(i) - 1;
        }

        @Override
        public int count() {
            return now.files() + now.groups();
        }

        @Override
        public int kind(int i) {
            return head(group(i)) == i ? HEAD : FILE;
        }

        @Override
        public int height(int kind, int width) {
            Kit k = Kit.of(list);
            return kind == HEAD ? k.dp(40) : HitRow.heightOf(k, false);
        }

        @Override
        public boolean takesFocus(int i) {
            return kind(i) == FILE;
        }

        @Override
        public View make(Kit k, int kind) {
            if (kind == FILE) return new HitRow(k);
            TextView t = k.head("");
            t.setGravity(Gravity.BOTTOM);
            return k.pad(t, 16, 6);
        }

        @Override
        public void bind(View v, int i) {
            int g = group(i);
            int files = now.start(g + 1) - now.start(g);
            if (v instanceof TextView) {
                ((TextView) v).setText(files + " × " + Texts.size(now.size(g)) + ", " + Texts.size(now.size(g) * (files - 1)) + " too much");
                return;
            }
            HitRow r = (HitRow) v;
            Kit k = Kit.of(list);
            FileTable t = analysis.table;
            int file = file(i), row = now.row(file);
            FileItem f = t.item(row);
            Kind kind = t.kind(row);
            r.icon(Icons.of(kind), k.look.kind(kind));
            Bitmap b = Thumbs.get(t.source(row), f, k.dp(34), () -> bindAgain(row));
            if (b != null) r.picture(b);
            boolean marked = marks.is(file), stays = !marked && isPicked(g);
            String in = FilePath.parent(f.path);
            String folder = in == null || in.equals("/") ? t.source(row).name() : severalPlaces ? t.source(row).name() + in : in.substring(1);
            r.set(f.name, NO_MARKS, null, folder, marked ? "Goes" : stays ? "Stays" : "", Texts.when(now.time(file)));
            r.sizeInk(marked ? k.look.bad : k.look.good);
            r.marked(marked);
            r.onIcon(() -> { });
        }

        /** Whether the user has chosen something in this group. */
        private boolean isPicked(int group) {
            for (int f = now.start(group); f < now.start(group + 1); f++) if (marks.is(f)) return true;
            return false;
        }

        private void bindAgain(int row) {
            for (int i = Math.max(0, list.firstShown()); i <= list.lastShown() && i < count(); i++) if (kind(i) == FILE && now.row(file(i)) == row) list.changed(i);
        }

        @Override
        public Object id(int i) {
            int g = group(i);
            return head(g) == i ? "group " + now.row(now.start(g)) : (Object) now.row(file(i));
        }

        void mark(int i, boolean on) {
            int file = file(i);
            if (!on) marks.unmark(file);
            else if (!marks.mark(file)) Say.it("One of them has to stay.");
            // The others of the group may say something else now.
            int g = group(i);
            for (int n = head(g); n <= head(g) + now.start(g + 1) - now.start(g); n++) list.changed(n);
            marked();
        }

        @Override
        public void click(int i) {
            Stage s = Stage.of(list);
            if (s != null && s.ringShows()) open(file(i));
            else mark(i, !marks.is(file(i)));
        }

        @Override
        public void icon(int i) {
            mark(i, !marks.is(file(i)));
        }

        @Override
        public void hold(int i) {
            menu(file(i));
        }

        /** Marks the file and goes on to the next one. */
        @Override
        public boolean press(Press p, int i) {
            if (!p.is(Press.Key.X)) return false;
            if (!p.again) heldOn = !marks.is(file(i));
            // While the button is held, it goes past the one that has to stay without a word.
            if (!p.again || !heldOn || isFree(file(i))) mark(i, heldOn);
            int next = i + 1;
            while (next < count() && kind(next) == HEAD) next++;
            if (next < count()) list.row(next);
            return true;
        }

        /** Whether another one of the group would stay. */
        private boolean isFree(int file) {
            int g = now.group(file), left = 0;
            for (int f = now.start(g); f < now.start(g + 1); f++) if (!marks.is(f)) left++;
            return left > 1;
        }

        @Override
        public String bubble(int i) {
            return Texts.size(now.size(group(i)));
        }
    }

    private void open(int file) {
        FileTable t = analysis.table;
        int row = now.row(file), g = now.group(file);
        List<FileItem> around = new ArrayList<>();
        for (int f = now.start(g); f < now.start(g + 1); f++) if (t.source(now.row(f)) == t.source(row)) around.add(t.item(now.row(f)));
        Deck.openFile(t.spot(row), t.item(row), around);
    }

    /** Without the usual ways to delete a file, because they don't know of the others. */
    private void menu(int file) {
        FileTable t = analysis.table;
        int row = now.row(file);
        boolean marked = marks.is(file);
        new Menu(t.name(row)).icon(Icons.of(t.kind(row)), Kit.of(list).look.kind(t.kind(row)))
                .add(Icons.OPEN_WITH, "Open", Press.of(Press.Key.A), () -> open(file))
                .add(Icons.FOLDER_LINES, "Show in its folder", () -> Deck.showItem(t.spot(row)))
                .line()
                .add(Icons.CHECK, "Keep only this one", () -> keep(row))
                .add(marked ? Icons.CLOSE : Icons.TRASH, marked ? "Take the mark away" : "Mark it, so that it can go", Press.of(Press.Key.X), () -> mark(row, !marked))
                .show();
    }

    /** A menu can stay open while the groups change, so it knows the file by its row. */
    private void keep(int row) {
        int file = find(row);
        if (file < 0) return;
        marks.keep(file);
        list.bindAgain();
        marked();
    }

    private void mark(int row, boolean on) {
        int file = find(row);
        if (file >= 0) groups.mark(file + now.group(file) + 1, on);
    }

    private int find(int row) {
        for (int f = 0; f < now.files(); f++) if (now.row(f) == row) return f;
        return -1;
    }

    // The buttons.

    private boolean isInUse() {
        Stage s = list == null ? null : Stage.of(list);
        return s != null && s.ringShows() && s.focus() == list && list.row() >= 0 && list.row() < groups.count() && groups.kind(list.row()) == FILE;
    }

    /** To the next group or the one before. */
    private void turn(int way) {
        if (now.groups() == 0) return;
        int at = list.row() < 0 ? 0 : groups.group(list.row()), to = Math.max(0, Math.min(now.groups() - 1, at + way));
        list.row(groups.head(to) + 1);
    }

    @Override
    protected boolean press(Press p) {
        if (p.is(Press.Key.L1) || p.is(Press.Key.R1)) {
            turn(p.key == Press.Key.L1 ? -1 : 1);
            return true;
        }
        if (p.same(Press.second(Press.Key.Y))) {
            ask();
            return true;
        }
        if (!p.is(Press.Key.Y) || !isInUse()) return false;
        menu(groups.file(list.row()));
        return true;
    }

    @Override
    protected boolean repeats(Press.Key key) {
        return key == Press.Key.X || key == Press.Key.L1 || key == Press.Key.R1;
    }

    @Override
    protected boolean back() {
        if (marks.count() == 0) return true;
        unmark();
        return false;
    }

    @Override
    protected String title() {
        return "Duplicates";
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        List<Hints.Hint> all = new ArrayList<>();
        if (isInUse() && !second) all.addAll(Hints.of("X", "Mark", "Y", "Menu"));
        if (marks.count() > 0) all.addAll(Hints.of(Press.second(Press.Key.Y), "Delete"));
        all.addAll(Hints.of("L1 + R1", "Group"));
        return all;
    }

    @Override
    protected void focusMoved() {
        changed();
    }

    @Override
    protected View first(boolean second) {
        return second ? null : list;
    }

    @Override
    protected Spot spot() {
        return analysis.places().size() == 1 ? analysis.places().get(0) : null;
    }

    @Override
    protected boolean isPrivate() {
        return Places.isPrivate(analysis.places());
    }

    @Override
    protected void closed() {
        super.closed();
        Work.never(watch);
    }
}
