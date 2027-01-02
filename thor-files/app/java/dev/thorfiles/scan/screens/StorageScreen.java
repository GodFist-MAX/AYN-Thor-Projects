package dev.thorfiles.scan.screens;

import android.content.Intent;
import android.graphics.Bitmap;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.app.Tool;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.Trash;
import dev.thorfiles.ops.screens.Hub;
import dev.thorfiles.scan.Analysis;
import dev.thorfiles.scan.Duplicates;
import dev.thorfiles.scan.FileTable;
import dev.thorfiles.scan.Group;
import dev.thorfiles.scan.Query;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Look;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * What takes up the room. On top is a chart of it, with the largest files and folders and what is there more than once,
 * and each of them leads to its full list. Below is the same as a list: by kind, or from folder to folder. What has the
 * focus in the list stands out in the chart.
 */
final class StorageScreen extends LowScreen {
    static final String ID = "scan.storage";

    private static final String KINDS = "kinds", FOLDERS = "folders";
    private static final String VAULTS = "vaults", TRASH = "trash", UNFINISHED = "unfinished", UNSEEN = "unseen", FREE = "free", OTHERS = "others", UP = "up";
    private static final String TRASH_TOOL = "ops.trash";
    /** So many folders have a color of their own in the chart. */
    private static final int COLORS = 9, LINES = 4;
    private static final long CALM = 200, HOUR = 3_600_000;
    private static final int SHARE = 0, BACK = 1;

    private static StorageScreen shown;
    private static List<Spot> wanted;
    private static boolean wantsFolders;

    private final Soon soon = new Soon(this::news);
    private final Items items = new Items();
    private final Runnable watch = this::watch;
    private List<Spot> places;
    private Analysis analysis;
    private Analysis.Results now;
    private boolean folders;
    private List<Part> parts = Collections.emptyList();
    private CopiesScreen twice;
    /** What a finger is on in the chart. */
    private Object touched;
    /** The folder that the user has just left, so that the focus is on it in the one around it. */
    private int left = FileTable.NONE;
    private Lines.Place scrolled;
    /** What the list is about. Another folder begins at its top. */
    private Object listed;

    private Kit k;
    private Ring ring;
    private Legend legend;
    private Glance files, heavy, copies;
    private TextView title, state, problem, path;
    private Bar progress;
    private Row where;
    private Chips sections;
    private Lines list;
    private FrameLayout middle;
    private View nothing;
    private String nothingSays;

    /** Comes back with what {@link #save} wrote down, or begins with the whole device. */
    StorageScreen(String saved) {
        places = wanted != null ? wanted : Places.device();
        folders = wanted != null && wantsFolders;
        wanted = null;
        if (saved != null) read(saved);
        shown = this;
        begin();
    }

    /** In a folder, its own folders say more than the kinds of its files. */
    static void open(List<Spot> in, boolean folders) {
        if (shown != null && shown.isOpen()) shown.close();
        wanted = in;
        wantsFolders = folders;
        Deck.openTool(ID);
    }

    private void read(String saved) {
        try {
            JSONArray a = new JSONArray(saved);
            List<String> spots = new ArrayList<>();
            for (int i = 1; i < a.length(); i++) spots.add(a.getString(i));
            folders = a.getString(0).equals(FOLDERS);
            List<Spot> there = Places.parse(spots);
            if (!there.isEmpty()) places = there;
        } catch (JSONException e) {
            // Written by another version. It begins anew.
        }
    }

    private void begin() {
        if (analysis != null) Running.end(analysis);
        analysis = Running.add(new Analysis(places, Hub.ops(), soon::poke));
        now = analysis.results();
        left = FileTable.NONE;
        scrolled = null;
        listed = null;
        analysis.start();
    }

    private void place(List<Spot> in) {
        if (in.equals(places)) return;
        places = in;
        begin();
        show();
        follow();
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        k = Kit.of(top);
        Kit b = bottom == null ? k : Kit.of(bottom);
        boolean both = bottom != null, wide = both || isWide(top, k);
        ring = new Ring(k, !wide, this::touch);
        legend = both ? new Legend(k) : null;
        files = new Glance(k, Icons.FILE, "Largest files", both, () -> list("Largest files", Query.ALL.what(Query.What.FILES)));
        heavy = both ? new Glance(k, Icons.FOLDER, "Largest folders", true, this::heaviest) : null;
        copies = new Glance(k, Icons.COPY, "Duplicates", both, this::copies);
        title = k.text(Type.TITLE, "");
        state = k.text(Type.NOTE, "", k.look.dim);
        problem = k.text(Type.NOTE, "", k.look.warn);
        progress = k.bar(-1);
        LinearLayout below = below(b);
        top.setBackgroundColor(k.look.ground);
        LinearLayout head = k.pad(k.column(state, problem, k.gap(6), progress), wide ? 18 : 16, wide ? 8 : 4);
        if (wide) {
            head.addView(title, 0);
            head.addView(k.gap(2), 1);
        }
        if (both) {
            bottom.setBackgroundColor(b.look.ground);
            LinearLayout chart = new LinearLayout(k.context), cards = new LinearLayout(k.context);
            chart.addView(ring, beside(9, 0));
            chart.addView(legend, beside(15, k.dp(14)));
            for (Glance g : new Glance[]{files, heavy, copies}) cards.addView(g, beside(1, g == files ? 0 : k.dp(10)));
            LinearLayout all = k.column(head, k.pad(k.growDown(chart), 18, 0), k.gap(10));
            k.pad(cards, 18, 0);
            all.addView(cards, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            all.addView(k.gap(12));
            Kit.fill(top, all);
            Kit.fill(bottom, below);
        } else if (wide) {
            LinearLayout all = new LinearLayout(k.context);
            View cards = k.pad(k.column(files, k.gap(8), copies, k.gap(10)), 16, 0);
            all.addView(k.column(head, k.pad(k.growDown(ring), 16, 0), k.gap(8), cards), beside(9, 0));
            all.addView(below, beside(11, 0));
            Kit.fill(top, all);
        } else {
            LinearLayout cards = new LinearLayout(k.context);
            cards.addView(files, beside(1, 0));
            cards.addView(copies, beside(1, k.dp(8)));
            head.addView(ring);
            head.addView(k.gap(8));
            head.addView(cards);
            below.addView(head, 1);
            Kit.fill(top, below);
        }
        show();
        if (scrolled != null) list.place(scrolled);
        follow();
        down(below);
    }

    private static LinearLayout.LayoutParams beside(int weight, int before) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        p.leftMargin = before;
        return p;
    }

    private LinearLayout below(Kit b) {
        where = b.row(Places.icon(places), "", "").endIcon(Icons.CHEVRON_DOWN);
        where.run(() -> Places.ask("What takes up space in", places, true, this::place));
        sections = b.chips(false, on -> section(on.contains(FOLDERS)));
        sections.add(KINDS, "Kinds", Icons.CHART, !folders).add(FOLDERS, "Folders", Icons.FOLDER_LINES, folders);
        path = b.text(Type.LABEL, "", b.look.dim);
        list = new Lines(b, items);
        list.onRow(i -> light());
        list.onScroll(this::scrolled);
        middle = new FrameLayout(b.context);
        middle.addView(list);
        nothing = null;
        nothingSays = null;
        View again = b.iconButton(Icons.REFRESH, "Look again", this::lookAgain);
        return b.column(where, b.pad(b.line(b.grow(sections), again), 16, 6), b.pad(path, 20, 2), b.gap(4), b.growDown(middle));
    }

    @Override
    protected void detach() {
        scrolled = list.place();
        Work.never(watch);
    }

    private void lookAgain() {
        analysis.again();
        follow();
    }

    private void section(boolean byFolder) {
        if (folders != byFolder) {
            folders = byFolder;
            touched = null;
            sections.set(Collections.singleton(folders ? FOLDERS : KINDS));
            follow();
        }
        Stage s = Stage.of(list);
        if (s != null && s.ringShows()) s.focus(list);
    }

    private void show() {
        where.title(Places.name(places)).note(Places.note(places)).icon(Places.icon(places), Kit.of(where).accent);
    }

    private void copies() {
        twice = new CopiesScreen(analysis);
        Deck.open(twice);
    }

    // What is known so far.

    private void news() {
        follow();
        if (twice != null && twice.isOpen()) twice.follow();
    }

    private void follow() {
        if (list == null) return;
        now = analysis.results();
        if (isOutside()) analysis.open(now.open.row(0));
        parts = folders ? byFolder(k.look) : byKind(k.look);
        boolean volume = !folders && now.space != null;
        String all = Texts.size(volume ? now.space.used() : sum(parts));
        String of = volume ? "used of " + Texts.size(now.space.total) : Texts.count(folders ? sumOfFiles(now.open) : now.all.files, "file", "files");
        ring.set(parts, volume ? now.space.total : 0, all, of);
        if (legend != null) legend.set(parts);
        title.setText(folders && isDeep() ? table().name(now.open.row) : Places.name(places));
        // A flat chart has no middle for these words.
        state.setText(!ring.isFlat() || folders && isDeep() ? state() : all + (volume ? " " + of : "") + ". " + state());
        progress.setVisibility(now.runs ? View.VISIBLE : View.INVISIBLE);
        problem.setText(trouble());
        problem.setVisibility(problem.length() == 0 ? View.GONE : View.VISIBLE);
        path.setText(folders && isDeep() ? path() : "");
        path.setVisibility(path.length() == 0 ? View.GONE : View.VISIBLE);
        glance();
        list.changed();
        Object about = folders ? (Object) now.open.row : KINDS;
        if (!about.equals(listed)) fromTop();
        listed = about;
        nothing();
        light();
        scrolled();
        changed();
    }

    private FileTable table() {
        return analysis.table;
    }

    /** With a single place, its own folder is where it begins, and not a list with nothing but that. */
    private boolean isOutside() {
        return places.size() == 1 && now.open.row == FileTable.NONE && now.open.size() == 1;
    }

    /** Whether there is a folder around the one that shows. */
    private boolean isDeep() {
        int row = now.open.row;
        return row != FileTable.NONE && (places.size() > 1 || table().parent(row) != FileTable.NONE);
    }

    private String state() {
        String many = Texts.count(now.all.files, "file", "files");
        if (now.runs) return "Counting, " + many + " so far";
        if (folders && isDeep()) return Texts.count(sumOfFiles(now.open), "file", "files") + ", " + Texts.size(sum(parts));
        int closed = now.closed().length;
        return many + " in " + Texts.count(now.folders, "folder", "folders") + (closed == 0 ? "" : ", and " + Texts.count(closed, "folder", "folders") + " that can't be read");
    }

    private String trouble() {
        List<String> all = new ArrayList<>();
        for (IOException e : analysis.lost().values()) all.add(Say.why(e));
        if (analysis.isFull()) all.add("There are more files here than it can take, so some are missing.");
        return String.join("\n", all);
    }

    private String path() {
        int row = now.open.row;
        if (row == FileTable.NONE) return "";
        StringBuilder s = new StringBuilder(table().source(row).name());
        for (String n : table().path(row).split("/")) if (!n.isEmpty()) s.append(" › ").append(n);
        return s.toString();
    }

    private static long sum(List<Part> parts) {
        long all = 0;
        for (Part p : parts) all += p.bytes;
        return all;
    }

    private static long sumOfFiles(Analysis.Folder f) {
        long all = 0;
        for (int i = 0; i < f.size(); i++) all += f.files(i);
        return all;
    }

    private List<Part> byKind(Look look) {
        List<Part> all = new ArrayList<>();
        for (Group g : Group.values()) {
            Analysis.Sum s = now.group(g);
            if (s.files > 0) all.add(new Part(g, g.label, many(s), SearchScreen.icon(g), look.chart(g.ordinal()), s.bytes, () -> list(g.label, Query.ALL.groups(Collections.singleton(g)))));
        }
        int next = Group.values().length;
        if (now.whole.files > 0) all.add(new Part(VAULTS, "Vaults", many(now.whole), Icons.SAFE, look.chart(next), now.whole.bytes, this::vaults));
        if (now.trash.files > 0) all.add(new Part(TRASH, "Trash", many(now.trash), Icons.TRASH, look.chart(next + 1), now.trash.bytes, hasTrash() ? () -> Deck.openTool(TRASH_TOOL) : null));
        if (now.unfinished.files > 0) {
            all.add(new Part(UNFINISHED, "Unfinished files", many(now.unfinished) + " that a copy has left behind", Icons.WARNING, look.warn, now.unfinished.bytes, this::unfinished));
        }
        if (now.space == null) return all;
        boolean device = false;
        for (Spot s : places) device |= s.source.id().equals(Volumes.INTERNAL);
        if (now.runs) all.add(new Part(UNSEEN, "Not counted yet", "", Icons.CLOCK, look.dim, now.unseen(), null));
        else if (device) all.add(new Part(UNSEEN, "Apps and system", "Android, the apps, and what they keep for themselves", Icons.APP, look.dim, now.unseen(), StorageScreen::settings));
        else if (now.unseen() > 0) all.add(new Part(UNSEEN, "Everything else", "What can't be read, and the room between files", Icons.UNKNOWN, look.dim, now.unseen(), null));
        all.add(new Part(FREE, "Free", "", Icons.STORAGE, 0, now.space.free, null));
        return all;
    }

    private static String many(Analysis.Sum s) {
        return Texts.count(s.files, "file", "files");
    }

    private static boolean hasTrash() {
        for (Tool t : Registry.get().tools()) if (t.id.equals(TRASH_TOOL)) return true;
        return false;
    }

    /** The largest ones in the folder that is open, and the rest of it together. */
    private List<Part> byFolder(Look look) {
        List<Part> all = new ArrayList<>();
        Analysis.Folder open = now.open;
        long rest = 0, files = 0;
        for (int i = 0; i < open.size(); i++) {
            int row = open.row(i);
            if (i < COLORS) all.add(new Part(row, name(row), "", icon(row), look.chart(i), open.bytes(i), () -> enter(row)));
            else rest += open.bytes(i);
            if (i >= COLORS) files += open.files(i);
        }
        if (files > 0) all.add(new Part(OTHERS, "Everything else", "", Icons.MORE, look.dim, rest, null));
        return all;
    }

    private String name(int row) {
        return table().parent(row) == FileTable.NONE ? table().spot(row).name() : table().name(row);
    }

    private Icon icon(int row) {
        if (table().parent(row) == FileTable.NONE) return Places.icon(table().spot(row));
        if (isTrash(row)) return Icons.TRASH;
        if (table().is(row, FileTable.WHOLE)) return Icons.SAFE;
        return table().is(row, FileTable.LINK) ? Icons.LINK : Icons.of(table().kind(row));
    }

    /** The cards with the first few of each list. */
    private void glance() {
        List<Glance.Line> lines = new ArrayList<>();
        int[] largest = now.largest();
        for (int i = 0; i < Math.min(LINES, largest.length); i++) {
            int row = largest[i];
            lines.add(new Glance.Line(Icons.of(table().kind(row)), k.look.kind(table().kind(row)), table().name(row), Texts.size(table().size(row))));
        }
        files.set(lines.isEmpty() && !now.runs ? "None" : "", lines, -1);
        if (heavy != null) {
            List<Glance.Line> in = new ArrayList<>();
            for (int i = 0; i < Math.min(LINES, now.heaviest.size()); i++) {
                int row = now.heaviest.row(i);
                in.add(new Glance.Line(table().is(row, FileTable.WHOLE) ? Icons.SAFE : Icons.FOLDER, k.accent, inPlace(row), Texts.size(now.heaviest.bytes(i))));
            }
            heavy.set(in.isEmpty() && !now.runs ? "None" : "", in, -1);
        }
        Duplicates twice = analysis.duplicates();
        Duplicates.Results r = twice.results();
        List<Glance.Line> same = new ArrayList<>();
        for (int g = 0; g < Math.min(LINES, r.groups()); g++) {
            int row = r.row(r.start(g));
            same.add(new Glance.Line(Icons.of(table().kind(row)), k.look.kind(table().kind(row)), table().name(row), r.start(g + 1) - r.start(g) + " × " + Texts.size(r.size(g))));
        }
        boolean runs = twice.isStarted() && r.runs;
        String says = !twice.isStarted() ? "Not looked for yet" : r.groups() > 0 ? Texts.size(r.gain) + " too much" : runs ? "Looking…" : "None";
        copies.set(says, same, runs && r.read + r.left > 0 ? r.read / (double) (r.read + r.left) : -1);
    }

    /** Where a folder is, without the part that is the same for all. */
    private String inPlace(int row) {
        String path = table().path(row);
        int top = row;
        while (table().parent(top) != FileTable.NONE) top = table().parent(top);
        String from = table().path(top);
        return path.substring(from.equals("/") ? 1 : Math.min(path.length(), from.length() + 1));
    }

    /** What stands in the place of the list when that is empty. */
    private void nothing() {
        String says = now.wrong != null ? now.wrong : now.runs || now.all.files > 0 ? null : "There are no files here.";
        if (Objects.equals(says, nothingSays)) return;
        nothingSays = says;
        if (nothing != null) middle.removeView(nothing);
        nothing = says == null ? null : Kit.of(middle).empty(now.wrong != null ? Icons.WARNING : Icons.FOLDER, "Nothing to show", says, null);
        if (nothing != null) middle.addView(nothing, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // What stands out.

    private void touch(Part p) {
        touched = p == null ? null : p.id;
        int i = p == null ? -1 : items.find(p.id);
        if (i >= 0) list.row(i);
        light();
    }

    /** What has the focus stands out in the chart, in the list as well as in the legend. */
    private void light() {
        if (ring == null) return;
        Object id = touched;
        Stage s = Stage.of(list), t = Stage.of(ring);
        if (s != null && s.ringShows() && s.focus() == list && list.row() >= 0 && list.row() < items.count()) id = items.part(list.row());
        if (legend != null && t != null && t.ringShows() && t.focus() != null && t.focus().getParent() == legend) id = legend.id(t.focus());
        ring.light(id);
        if (legend != null) legend.light(id);
    }

    @Override
    protected void focusMoved() {
        touched = null;
        light();
        changed();
    }

    // What leads where.

    /** The folders have a list of their own below, with the largest ones first. */
    private void heaviest() {
        analysis.open(FileTable.NONE);
        section(true);
        Stage s = Stage.of(list);
        Stages.use(s);
        s.focus(list);
    }

    /** All files that fit, the largest first. */
    private void list(String title, Query q) {
        Deck.open(new SearchScreen(analysis, q.hidden(true).by(Query.By.SIZE, false), title));
    }

    /** What the queue is writing right now isn't left over. Nobody has touched a leftover for a while. */
    private void unfinished() {
        list("Unfinished files", Query.ALL.unfinished(true).time(0, System.currentTimeMillis() - HOUR));
    }

    /** A vault only works as a whole. So there is nothing to choose in it, but its folder can be looked at. */
    private void vaults() {
        Menu m = new Menu("Vaults").icon(Icons.SAFE, 0).note("The files of a vault only work together, so they aren't listed here.");
        for (int i = 0; i < now.wholes.size(); i++) {
            int row = now.wholes.row(i);
            m.add(Icons.FOLDER_LINES, "Show " + Places.called(table().spot(row)) + ", " + Texts.size(now.wholes.bytes(i)), () -> Deck.showItem(table().spot(row)));
        }
        m.show();
    }

    private static void settings() {
        Deck.start(new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS), null);
    }

    private boolean isTrash(int row) {
        if (!table().is(row, FileTable.FOLDER)) return false;
        Spot s = table().spot(row);
        String home = Trash.home(s.source.volume(s.path));
        return s.path.equals(home) || s.path.equals(FilePath.parent(home)) || Trash.holds(s.path);
    }

    private void enter(int row) {
        if (row == FileTable.NONE || table().is(row, FileTable.GONE)) return;
        if (isTrash(row) && hasTrash()) {
            Deck.openTool(TRASH_TOOL);
        } else if (table().is(row, FileTable.WHOLE)) {
            Deck.showItem(table().spot(row));
        } else if (table().is(row, FileTable.FOLDER)) {
            analysis.open(row);
        } else {
            Deck.openFile(table().spot(row), table().item(row), Collections.singletonList(table().item(row)));
        }
    }

    private void up() {
        left = now.open.row;
        analysis.open(table().parent(left));
    }

    /** Another list. The focus is on the folder that the user has come out of, or on what comes first. */
    private void fromTop() {
        list.place(null);
        int i = left == FileTable.NONE ? -1 : items.find(left);
        left = FileTable.NONE;
        list.row(i >= 0 ? i : Math.min(items.before(), items.count() - 1));
    }

    private void menu(int row) {
        if (!isTrash(row) && !table().is(row, FileTable.WHOLE) && table().parent(row) != FileTable.NONE) {
            Picks.menu(Picks.of(table(), Collections.singletonList(row)));
            return;
        }
        Spot s = table().spot(row);
        new Menu(name(row)).icon(icon(row), 0).add(Icons.FOLDER_LINES, "Show it in the app", () -> Deck.show(s)).show();
    }

    // The list.

    private void scrolled() {
        Work.never(watch);
        Work.later(CALM, watch);
    }

    /** What the user sees has to be right, so it is looked at once more, and then watched. */
    private void watch() {
        if (!folders || !list.isAttachedToWindow()) return;
        List<Integer> rows = new ArrayList<>();
        for (int i = Math.max(0, list.firstShown()); i <= list.lastShown() && i < items.count(); i++) if (items.row(i) != FileTable.NONE) rows.add(items.row(i));
        analysis.watch(rows.stream().mapToInt(Integer::intValue).toArray());
    }

    private final class Items extends Lines.Adapter {
        /** In the folders, the first row leads back out. */
        private int before() {
            return folders && isDeep() ? 1 : 0;
        }

        @Override
        public int count() {
            if (now.wrong != null) return 0;
            return folders ? isOutside() ? 0 : before() + now.open.size() : parts.size();
        }

        /** The row of the table, or NONE. */
        int row(int i) {
            return folders && i >= before() && i < count() ? now.open.row(i - before()) : FileTable.NONE;
        }

        /** What stands for this line in the chart, or null. */
        Object part(int i) {
            if (!folders) return parts.get(i).id;
            int at = i - before();
            return at < 0 ? null : at < COLORS ? row(i) : OTHERS;
        }

        /** Where the line with this id is, or -1. */
        int find(Object id) {
            for (int i = 0; i < count(); i++) if (id(i).equals(id)) return i;
            return -1;
        }

        @Override
        public int kind(int i) {
            return i < before() ? BACK : SHARE;
        }

        @Override
        public int height(int kind, int width) {
            return kind == BACK ? Kit.of(list).dp(48) : PartRow.heightOf(Kit.of(list));
        }

        @Override
        public View make(Kit kit, int kind) {
            return new PartRow(kit);
        }

        @Override
        public boolean takesFocus(int i) {
            return folders || parts.get(i).open != null;
        }

        @Override
        public void bind(View v, int i) {
            PartRow r = (PartRow) v;
            Kit b = Kit.of(list);
            if (i < before()) {
                r.share(-1, 0).icon(Icons.BACK, b.look.text).title("Back to " + around(table().parent(now.open.row))).note("").end("");
                return;
            }
            if (!folders) {
                Part p = parts.get(i);
                r.icon(p.icon, p.color == 0 ? b.look.dim : p.color).title(p.name).note(p.note).end(Texts.size(p.bytes));
                double whole = now.space != null ? now.space.total : Math.max(1, now.all.bytes);
                r.share(p.bytes / whole, p.color == 0 ? b.look.edge : p.color);
                return;
            }
            bindFolder(r, b, i - before());
        }

        private String around(int row) {
            return row == FileTable.NONE ? "all places" : name(row);
        }

        private void bindFolder(PartRow r, Kit b, int at) {
            int row = now.open.row(at);
            boolean folder = table().is(row, FileTable.FOLDER);
            Icon icon = StorageScreen.this.icon(row);
            if (icon == Icons.FOLDER) r.solidIcon(icon, b.accent);
            else r.icon(icon, folder ? b.accent : b.look.kind(table().kind(row)));
            FileItem f = table().item(row);
            Bitmap picture = folder ? null : Thumbs.get(table().source(row), f, b.dp(40), () -> bindAgain(row));
            if (picture != null) r.picture(picture);
            long many = now.open.files(at);
            String note = isTrash(row) ? "Deleted files" : table().is(row, FileTable.WHOLE) ? "A vault, which only works as a whole" : table().is(row, FileTable.CLOSED) ? "Can't be read"
                    : folder ? Texts.count(many, "file", "files") : Texts.when(f.modified);
            long whole = 0;
            for (Part p : parts) whole += p.bytes;
            r.title(name(row)).note(note).end(Texts.size(now.open.bytes(at)));
            r.share(now.open.bytes(at) / (double) Math.max(1, whole), at < COLORS ? b.look.chart(at) : b.look.dim);
        }

        private void bindAgain(int row) {
            int i = find(row);
            if (i >= 0) list.changed(i);
        }

        @Override
        public Object id(int i) {
            return i < before() ? UP : folders ? row(i) : parts.get(i).id;
        }

        @Override
        public void click(int i) {
            if (i < before()) up();
            else if (folders) enter(row(i));
            else if (parts.get(i).open != null) parts.get(i).open.run();
        }

        @Override
        public void hold(int i) {
            if (row(i) != FileTable.NONE) menu(row(i));
            else click(i);
        }
    }

    // The buttons.

    /** The file or folder with the focus, or NONE. */
    private int chosen() {
        Stage s = list == null ? null : Stage.of(list);
        return s != null && s.ringShows() && s.focus() == list && list.row() >= 0 ? items.row(list.row()) : FileTable.NONE;
    }

    /** Whether it can be treated like any other file. */
    private boolean isOrdinary(int row) {
        return row != FileTable.NONE && table().parent(row) != FileTable.NONE && !table().is(row, FileTable.WHOLE) && !isTrash(row);
    }

    @Override
    protected boolean press(Press p) {
        if (p.is(Press.Key.L1) || p.is(Press.Key.R1)) {
            section(!folders);
            return true;
        }
        int row = chosen();
        if (row == FileTable.NONE) return false;
        if (p.is(Press.Key.Y)) {
            menu(row);
            return true;
        }
        if (!p.second || !isOrdinary(row)) return false;
        if (!p.same(Press.second(Press.Key.Y))) return Picks.start(p, Picks.of(table(), Collections.singletonList(row)));
        Picks.delete(Picks.of(table(), Collections.singletonList(row)));
        return true;
    }

    @Override
    protected boolean back() {
        if (!folders || !isDeep()) return true;
        up();
        return false;
    }

    @Override
    protected String title() {
        return "Storage";
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        List<Hints.Hint> all = new ArrayList<>();
        if (folders && isDeep()) all.addAll(Hints.of("B", "Up"));
        int row = chosen();
        if (row != FileTable.NONE) all.addAll(Hints.of("Y", "Menu"));
        if (isOrdinary(row)) all.addAll(Hints.of(Press.second(Press.Key.Y), "Delete"));
        all.addAll(Hints.of("L1 + R1", folders ? "Kinds" : "Folders"));
        return all;
    }

    @Override
    protected View first(boolean second) {
        return second || legend == null ? list : files;
    }

    @Override
    protected Spot spot() {
        return places.size() == 1 ? places.get(0) : null;
    }

    @Override
    protected boolean isPrivate() {
        return Places.isPrivate(places);
    }

    @Override
    protected String save() {
        List<String> all = new ArrayList<>(Places.save(places));
        all.add(0, folders ? FOLDERS : KINDS);
        return new JSONArray(all).toString();
    }

    @Override
    protected void closed() {
        super.closed();
        Work.never(watch);
        Running.end(analysis);
        if (shown == this) shown = null;
    }
}
