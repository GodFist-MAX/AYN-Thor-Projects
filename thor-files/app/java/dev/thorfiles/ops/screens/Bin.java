package dev.thorfiles.ops.screens;

import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ops.Trash;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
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
import dev.thorfiles.ui.Tile;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What was deleted and replaced, on all volumes: bring it back or delete it for good. */
final class Bin extends Screen {
    static final String ID = "ops.trash";

    /** The trash of one volume. */
    private static final class Place {
        final FileSource source;
        final String volume, name;
        List<Trash.Item> items = new ArrayList<>();
        String wrong;
        boolean loading = true;
        StopSwitch work;

        Place(FileSource source, String volume) {
            this.source = source;
            this.volume = volume;
            name = volume.equals("/") ? source.name() : Phrases.place(source.id(), volume);
        }

        long size(Map<String, Long> sizes) {
            long all = 0;
            for (Trash.Item i : items) all += Math.max(0, i.item.folder ? sizes.getOrDefault(key(i), 0L) : i.item.size);
            return all;
        }
    }

    private final Board board;
    private final List<Place> places = new ArrayList<>();
    /** Places and what is in them. */
    private final List<Object> lines = new ArrayList<>();
    private final Set<String> marked = new HashSet<>();
    /** What a folder holds, once it is counted. */
    private final Map<String, Long> sizes = new HashMap<>();
    /** The jobs that had ended when the lists were read. */
    private Set<Long> over;
    private Lines list;
    private LinearLayout detail;
    private Flow bar;
    private TextView sum;
    private boolean begun;
    private Closeable watching;
    private StopSwitch weighing;

    Bin(Board board) {
        this.board = board;
        for (Spot s : spots()) {
            try {
                Place p = new Place(Sources.hold(s.source), s.path);
                places.add(p);
                load(p);
            } catch (IOException e) {
                // It went away just now, and its trash with it.
            }
        }
    }

    /** The volumes of the device, and the places that the panes show, if the app keeps its own trash there. */
    private static List<Spot> spots() {
        Map<String, Spot> all = new LinkedHashMap<>();
        for (FileSource s : Volumes.all()) all.put(s.id() + "\n/", new Spot(s, "/"));
        for (Pane p : Arrays.asList(Deck.front(), Deck.other())) {
            Spot s = p.spot();
            if (s == null || !s.source.can().contains(Can.MOVE) || s.source.can().contains(Can.TRASH)) continue;
            String volume = s.source.volume(s.path);
            all.putIfAbsent(s.source.id() + "\n" + volume, new Spot(s.source, volume));
        }
        return new ArrayList<>(all.values());
    }

    private static String key(Trash.Item i) {
        return i.source + "\n" + i.item.path;
    }

    @Override
    protected String title() {
        return "Trash";
    }

    @Override
    protected boolean isPrivate() {
        for (Place p : places) if (p.source.can().contains(Can.PRIVATE) && !p.items.isEmpty()) return true;
        return false;
    }

    @Override
    protected String save() {
        return "";
    }

    @Override
    protected void closed() {
        if (weighing != null) weighing.stop();
        for (Place p : places) {
            p.work.stop();
            Sources.release(p.source);
        }
    }

    // What is in it.

    private void load(Place p) {
        if (p.work != null) p.work.stop();
        p.work = Work.run(stop -> Trash.list(p.source, p.volume, stop), items -> {
            items.sort((a, b) -> Long.compare(b.deleted, a.deleted));
            p.items = items;
            p.wrong = null;
            p.loading = false;
            fill();
            weigh();
        }, e -> {
            p.items = new ArrayList<>();
            p.wrong = Say.why(e);
            p.loading = false;
            fill();
        });
    }

    /** Adds up what is in the folders, one after the other. */
    private void weigh() {
        if (weighing != null) weighing.stop();
        Map<Trash.Item, FileSource> todo = new LinkedHashMap<>();
        for (Place p : places) for (Trash.Item i : p.items) if (i.item.folder && !sizes.containsKey(key(i))) todo.put(i, p.source);
        if (todo.isEmpty()) return;
        weighing = Work.run(stop -> {
            for (Map.Entry<Trash.Item, FileSource> e : todo.entrySet()) {
                long size = weigh(e.getValue(), e.getKey().item.path, stop);
                Work.main(() -> {
                    sizes.put(key(e.getKey()), size);
                    if (list != null) list.bindAgain();
                    sum();
                });
            }
            return null;
        }, x -> detail(), e -> { });
    }

    private static long weigh(FileSource s, String folder, Stop stop) throws IOException {
        long[] all = {0};
        Deque<String> open = new ArrayDeque<>();
        open.add(folder);
        while (!open.isEmpty()) {
            stop.check();
            s.list(open.remove(), i -> {
                if (i.folder) open.add(i.path);
                else all[0] += Math.max(0, i.size);
            }, stop);
        }
        return all[0];
    }

    private void fill() {
        lines.clear();
        int full = 0;
        for (Place p : places) if (!p.items.isEmpty() || p.wrong != null) full++;
        for (Place p : places) {
            if (p.items.isEmpty() && p.wrong == null) continue;
            if (full > 1 || p.wrong != null) lines.add(p);
            lines.addAll(p.items);
        }
        Set<String> there = new HashSet<>();
        for (Place p : places) for (Trash.Item i : p.items) there.add(key(i));
        marked.retainAll(there);
        if (list == null) return;
        list.changed();
        show();
    }

    private boolean loading() {
        for (Place p : places) if (p.loading) return true;
        return false;
    }

    private List<Trash.Item> all() {
        List<Trash.Item> all = new ArrayList<>();
        for (Place p : places) all.addAll(p.items);
        return all;
    }

    /** What is marked, or else the one with the focus. */
    private List<Trash.Item> picked() {
        List<Trash.Item> some = new ArrayList<>();
        for (Trash.Item i : all()) if (marked.contains(key(i))) some.add(i);
        if (!some.isEmpty()) return some;
        Trash.Item i = current();
        return i == null ? some : new ArrayList<>(Collections.singletonList(i));
    }

    private Trash.Item current() {
        int i = list == null ? -1 : list.row();
        if (i >= 0 && i < lines.size() && lines.get(i) instanceof Trash.Item) return (Trash.Item) lines.get(i);
        for (Object o : lines) if (o instanceof Trash.Item) return (Trash.Item) o;
        return null;
    }

    private FileSource source(Trash.Item i) {
        for (Place p : places) if (p.source.id().equals(i.source)) return p.source;
        throw new IllegalStateException(i.source);
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), b = bottom == null ? k : Kit.of(bottom);
        list = new Lines(b, new Rows(b));
        list.onRow(i -> {
            detail();
            bar();
        });
        sum = b.text(Type.NOTE, "", b.look.dim);
        bar = b.flow();
        b.pad(bar, 12, 8);
        detail = k.column();
        LinearLayout below = b.column(b.pad(b.column(b.text(Type.TITLE, "Trash"), b.gap(2), sum), 18, 8), b.growDown(list), bar);
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) {
            bottom.setBackgroundColor(b.look.ground);
            Kit.fill(top, detail);
            Kit.fill(bottom, below);
        } else {
            LinearLayout l = new LinearLayout(k.context);
            l.addView(below, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 11));
            l.addView(detail, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 9));
            Kit.fill(top, l);
        }
        if (!begun) Stages.use(Stage.of(below)); // The other display has nothing to choose from.
        begun = true;
        watching = board.watch(this::jobs);
        fill();
    }

    @Override
    protected void detach() {
        list = null;
        try {
            watching.close();
        } catch (IOException e) {
            // It only stops listening.
        }
    }

    /** After a job the trash may have more or less in it than before. */
    private void jobs() {
        Set<Long> now = new HashSet<>();
        for (Job j : board.ops().jobs()) if (!j.state().active()) now.add(j.id);
        if (over != null && !over.containsAll(now)) for (Place p : places) load(p);
        over = now;
    }

    private void show() {
        sum();
        bar();
        detail();
        changed();
    }

    private void sum() {
        if (list == null) return;
        List<Trash.Item> all = all();
        long size = 0;
        for (Place p : places) size += p.size(sizes);
        sum.setText(all.isEmpty() ? loading() ? "Looking…" : "" : Texts.count(all.size(), "item", "items") + " · " + Texts.size(size));
    }

    private void bar() {
        if (list == null) return;
        Kit k = Kit.of(bar);
        bar.removeAllViews();
        List<Trash.Item> some = picked();
        bar.setVisibility(some.isEmpty() ? View.GONE : View.VISIBLE);
        if (some.isEmpty()) return;
        String n = marked.isEmpty() ? "" : " " + Texts.number(marked.size());
        bar.addView(k.mainButton(Icons.UNDO, "Bring back" + n, this::bringBack));
        bar.addView(k.dangerButton(Icons.TRASH, "Delete" + n + " for good", this::delete));
        int all = all().size();
        bar.addView(k.button(Icons.CHECK_ALL, marked.size() == all ? "Mark none" : "Mark all", this::markAll));
        bar.addView(k.button("Empty the trash", this::empty));
    }

    private void detail() {
        if (list == null) return;
        Kit k = Kit.of(detail);
        detail.removeAllViews();
        Trash.Item i = current();
        if (i == null) {
            detail.addView(k.empty(Icons.TRASH, loading() ? "Looking…" : "The trash is empty", loading() ? "" : "What you delete or replace comes here first, and stays until you empty it.", null),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return;
        }
        boolean wide = Deck.onBoth();
        int side = k.dp(wide ? 230 : 150);
        Tile t = k.tile();
        Kind kind = Kind.of(i.item);
        Icon icon = Icons.of(kind);
        if (kind == Kind.FOLDER) t.solidIcon(icon, k.look.kind(kind));
        else t.icon(icon, k.look.kind(kind));
        picture(t, source(i), i.item, side);
        long size = i.item.folder ? sizes.getOrDefault(key(i), -1L) : i.item.size;
        LinearLayout texts = k.column(k.text(Type.TITLE, i.item.name), k.gap(14),
                fact(k, "Was in", i.was == null ? "Not known any more" : Where.path(source(i), FilePath.parent(i.was))), k.gap(10),
                fact(k, "Deleted", i.deleted < 0 ? "Not known any more" : Texts.when(i.deleted)), k.gap(10),
                fact(k, "Size", size < 0 ? "Counting…" : Texts.exactSize(size)), k.gap(10),
                fact(k, "Last changed", i.item.modified < 0 ? "Not known" : Texts.when(i.item.modified)));
        LinearLayout l = new LinearLayout(k.context);
        l.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        l.setGravity(wide ? Gravity.CENTER_VERTICAL : Gravity.TOP);
        l.addView(t, new LinearLayout.LayoutParams(side, side));
        l.addView(k.gap(wide ? 30 : 12));
        l.addView(texts, wide ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        k.pad(l, wide ? 40 : 18, wide ? 30 : 14);
        detail.addView(wide ? l : k.scroll(l), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private static View fact(Kit k, String name, String value) {
        return k.column(k.text(Type.NOTE, name, k.look.dim), k.gap(1), k.text(Type.BODY, value));
    }

    private static void picture(Tile t, FileSource source, FileItem item, int pixels) {
        Bitmap b = Thumbs.get(source, item, pixels, () -> picture(t, source, item, pixels));
        if (b != null) t.picture(b);
    }

    // What can be done.

    private void bringBack() {
        List<Trash.Item> known = new ArrayList<>(), lost = new ArrayList<>();
        for (Trash.Item i : picked()) (i.was == null ? lost : known).add(i);
        marked.clear();
        if (!known.isEmpty()) Hub.ops().restore(known);
        if (lost.isEmpty()) return;
        FileSource from = source(lost.get(0));
        List<String> paths = new ArrayList<>();
        for (Trash.Item i : lost) if (i.source.equals(from.id())) paths.add(i.item.path);
        Deck.chooseFolder("Nobody knows any more where " + (paths.size() == 1 ? "“" + lost.get(0).item.name + "” was" : "these were") + ". Where should it go?", new Spot(from, "/"),
                to -> Registry.get().jobs().move(from, paths, to.source, to.path));
    }

    private void delete() {
        Map<String, List<String>> some = new LinkedHashMap<>();
        for (Trash.Item i : picked()) some.computeIfAbsent(i.source, x -> new ArrayList<>()).add(i.item.path);
        if (some.size() == 1) for (Map.Entry<String, List<String>> e : some.entrySet()) Hub.ops().delete(e.getKey(), e.getValue(), false);
        else if (!some.isEmpty()) ask("Delete for good?", "The marked items", some);
    }

    private void empty() {
        Map<String, List<String>> some = new LinkedHashMap<>();
        for (Trash.Item i : all()) some.computeIfAbsent(i.source, x -> new ArrayList<>()).add(i.item.path);
        ask("Empty the trash?", "All of it", some);
    }

    private void ask(String title, String what, Map<String, List<String>> some) {
        int n = 0;
        for (List<String> l : some.values()) n += l.size();
        new Ask(title).icon(Icons.TRASH).text(what + " (" + Texts.count(n, "item", "items") + ") will be gone for good, and nothing can bring it back.")
                .danger("Delete for good", () -> {
                    marked.clear();
                    for (Map.Entry<String, List<String>> e : some.entrySet()) Hub.ops().delete(e.getKey(), e.getValue(), true);
                }).cancel("Cancel").show();
    }

    private void mark(int i) {
        String key = key((Trash.Item) lines.get(i));
        if (!marked.remove(key)) marked.add(key);
        list.bindAgain();
        bar();
        changed();
    }

    private void markAll() {
        List<Trash.Item> all = all();
        boolean none = marked.size() == all.size();
        marked.clear();
        if (!none) for (Trash.Item i : all) marked.add(key(i));
        list.bindAgain();
        bar();
        changed();
    }

    private void menu() {
        List<Trash.Item> some = picked();
        if (some.isEmpty()) return;
        Trash.Item one = some.size() == 1 ? some.get(0) : null;
        Menu m = new Menu(one != null ? one.item.name : Texts.count(some.size(), "item", "items")).icon(one != null ? Icons.of(Kind.of(one.item)) : Icons.TRASH, 0);
        m.add(Icons.UNDO, one != null ? "Bring back" : "Bring back " + Texts.number(some.size()), this::bringBack);
        if (one != null && !one.item.folder) m.add(Icons.EYE, "Look at it", () -> Deck.openFile(new Spot(source(one), one.item.path), one.item, Collections.singletonList(one.item)));
        m.add(Icons.CHECK_ALL, "Mark all", this::markAll);
        m.danger(Icons.TRASH, "Delete for good", Press.second(Press.Key.Y), this::delete);
        m.show();
    }

    @Override
    protected boolean press(Press p) {
        if (p.same(Press.second(Press.Key.Y))) delete();
        else if (p.is(Press.Key.Y)) menu();
        else return false;
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (picked().isEmpty()) return second ? Collections.emptyList() : Hints.of("B", "Back");
        return second ? Hints.of("Y", "Delete for good") : Hints.of("B", "Back", "X", "Mark", "Y", "Menu");
    }

    private final class Rows extends Lines.Adapter {
        private final Kit k;

        Rows(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return lines.size();
        }

        @Override
        public int kind(int i) {
            return lines.get(i) instanceof Place ? 0 : 1;
        }

        @Override
        public int height(int kind, int width) {
            return kind == 0 ? k.dp(44) : Row.height(k, false);
        }

        @Override
        public boolean takesFocus(int i) {
            return kind(i) == 1;
        }

        @Override
        public Object id(int i) {
            return lines.get(i) instanceof Place ? lines.get(i) : key((Trash.Item) lines.get(i));
        }

        @Override
        public View make(Kit kit, int kind) {
            return kind == 0 ? k.head("") : k.row(Icons.FILE, "", null);
        }

        @Override
        public void bind(View v, int n) {
            if (kind(n) == 0) {
                Place p = (Place) lines.get(n);
                ((TextView) v).setText(p.wrong != null ? p.name + " · " + p.wrong : p.name + " · " + Texts.count(p.items.size(), "item", "items"));
                return;
            }
            Trash.Item i = (Trash.Item) lines.get(n);
            Row r = (Row) v;
            Kind kind = Kind.of(i.item);
            if (kind == Kind.FOLDER) r.solidIcon(Icons.of(kind), k.look.kind(kind));
            else r.icon(Icons.of(kind), k.look.kind(kind));
            long size = i.item.folder ? sizes.getOrDefault(key(i), -1L) : i.item.size;
            r.title(i.item.name).end(size < 0 ? "…" : Texts.size(size)).marked(marked.contains(key(i)));
            r.note((i.deleted < 0 ? "" : Texts.when(i.deleted) + " · ") + (i.was == null ? "from somewhere" : "from " + Phrases.place(i.source, FilePath.parent(i.was))));
            r.onIcon(() -> { });
        }

        @Override
        public void click(int i) {
            if (marked.isEmpty()) menu();
            else mark(i);
        }

        @Override
        public void hold(int i) {
            mark(i);
        }

        @Override
        public void icon(int i) {
            mark(i);
        }

        @Override
        public boolean press(Press p, int i) {
            if (!p.same(Press.of(Press.Key.X))) return false;
            mark(i);
            if (i + 1 < lines.size()) list.row(kind(i + 1) == 1 ? i + 1 : Math.min(i + 2, lines.size() - 1));
            return true;
        }

        @Override
        public String hint(int i) {
            return marked.isEmpty() ? "Menu" : "Mark";
        }
    }
}
