package dev.thorfiles.nav;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Overlay;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** Asks for a folder in any place, and for a name as well if there is one to start with. */
final class Chooser extends Overlay {
    private final String title;
    private final Consumer<Spot> chosen;
    private String name;
    private final Tab tab = new Tab(t -> changed());
    private Lines list;
    private TextView path, none;
    private Btn ok, make;
    private Folders rows;
    private PlaceRows places;
    private Spot shown;
    private Kit kit;
    private final Closeable heard;

    Chooser(String title, Spot start, String name, Consumer<Spot> chosen) {
        this.title = title;
        this.name = name;
        this.chosen = chosen;
        if (start != null) tab.go(start, null);
        heard = Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> {
                    if (tab.spot() != null && tab.spot().isIn(source)) tab.places();
                });
            }
        });
    }

    /** Only the folders, because nothing else can be chosen. */
    private final class Folders extends Lines.Adapter {
        private List<FileItem> items = Collections.emptyList();

        @Override
        public int count() {
            return items.size();
        }

        int find(String path) {
            for (int i = 0; i < items.size(); i++) if (items.get(i).path.equals(path)) return i;
            return -1;
        }

        @Override
        public Object id(int i) {
            return items.get(i).path;
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(kit, true);
        }

        @Override
        public View make(Kit k, int kind) {
            return k.row(Icons.FOLDER, "", null).compact(true);
        }

        @Override
        public void bind(View v, int i) {
            FileItem f = items.get(i);
            if (f.folder) ((Row) v).solidIcon(Icons.FOLDER, kit.accent).title(f.name);
            else ((Row) v).icon(Icons.FILE, kit.look.dim).title(f.name);
        }

        @Override
        public void click(int i) {
            FileItem f = items.get(i);
            if (f.folder) tab.go(new Spot(tab.spot().source, f.path), null);
            else if (name != null) {
                name = f.name;
                again();
            }
        }
    }

    private void changed() {
        if (list == null) return;
        Spot s = tab.spot();
        path.setText(s == null ? "Places" : s.source.name() + (s.path.equals("/") ? "" : s.path.replace("/", "  ›  ")));
        boolean writes = s != null && s.source.can().contains(Can.WRITE);
        boolean moved = s != shown;
        shown = s;
        if (s == null) {
            if (moved || places == null) {
                places = new PlaceRows(kit, this::open);
                places.fill(Registry.get().places());
            }
            list.adapter(places);
            none.setVisibility(View.GONE);
        } else {
            rows.items = name == null ? folders() : tab.items();
            list.adapter(rows);
            if (moved) list.place(null);
            int i = tab.wanted == null ? -1 : rows.find(tab.wanted);
            if (i >= 0) list.row(i);
            boolean loaded = tab.listing().loaded();
            if (i >= 0 || loaded) tab.wanted = null;
            Exception e = tab.listing().problem();
            if (e != null) problem(e);
            none.setVisibility(loaded && e == null && rows.count() == 0 ? View.VISIBLE : View.GONE);
            none.setText(writes ? name == null ? "No folders in here. You can take this one." : "An empty folder" : "Nothing can be written here.");
        }
        ok.enabled(writes);
        make.enabled(writes);
    }

    private void makeFolder() {
        Spot in = tab.spot();
        if (in == null) return;
        String[] typed = {"New folder"};
        Field[] field = new Field[1];
        new Ask("New folder").view(k -> field[0] = k.field("Name", typed[0]).selectAll().onChange(s -> typed[0] = s)).mainIf("Make it", () -> {
            if (!FilePath.isName(typed[0])) {
                field[0].error("Please type a name without /.");
                return false;
            }
            Spot to = in.child(typed[0]);
            Work.run(stop -> {
                to.source.makeFolder(to.path, stop);
                Events.changed(to.source.id(), in.path);
                return to;
            }, s -> tab.go(s, null), Say::failed);
            return true;
        }).cancel("Cancel").show();
    }

    private List<FileItem> folders() {
        List<FileItem> all = new ArrayList<>();
        for (FileItem i : tab.items()) if (i.folder) all.add(i);
        return all;
    }

    private void problem(Exception e) {
        Spot s = tab.spot();
        if (e instanceof SourceException && Deck.canSolve(s.source, e)) {
            Deck.solve(s.source, (SourceException) e, done -> {
                if (done) tab.listing().refresh();
                else tab.places();
            });
        } else {
            Say.failed(e);
        }
    }

    private void open(Place p) {
        Work.run(stop -> Spot.parse(p.saved()), s -> tab.go(s, null), Say::failed);
    }

    private void choose() {
        Spot s = tab.spot();
        if (s == null) return;
        if (name != null) {
            if (!FilePath.isName(name)) {
                Say.it("Please type a name without /.");
                return;
            }
            s = s.child(name);
        }
        Spot end = s;
        close();
        chosen.accept(end);
    }

    /** Start does the same as the button below the list, because the list can be long. */
    @Override
    public boolean press(Press p) {
        if (Field.typing()) return false;
        if (p.is(Press.Key.START)) {
            if (ok.isEnabled()) choose();
        } else if (p.is(Press.Key.B)) {
            if (!tab.up()) close();
        } else {
            return false;
        }
        return true;
    }

    @Override
    public List<Hints.Hint> hints() {
        List<Hints.Hint> all = new ArrayList<>();
        if (tab.spot() != null) all.add(new Hints.Hint("B", "Up"));
        if (ok.isEnabled()) all.add(new Hints.Hint("Start", name == null ? "This folder" : "Save here"));
        return all;
    }

    @Override
    protected void closed() {
        tab.close();
        try {
            heard.close();
        } catch (IOException ignored) {
            // It only stops telling.
        }
    }

    @Override
    protected View first() {
        return list;
    }

    /** The buttons at the bottom. Where they have no room beside each other, the first one is only its icon. */
    private static final class End extends LinearLayout {
        private final Btn first;
        private final View between;
        private boolean small;

        End(Kit k, Btn first, Btn cancel, Btn main) {
            super(k.context);
            setGravity(Gravity.CENTER_VERTICAL);
            this.first = first;
            between = k.grow(k.gap(1));
            addView(first);
            addView(between);
            addView(cancel);
            addView(k.gap(8));
            addView(main);
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, h);
            if (small || between.getMeasuredWidth() > 0) return;
            small = true;
            first.iconOnly();
            super.onMeasure(w, h);
        }
    }

    @Override
    protected FrameLayout.LayoutParams place(Kit k, int width, int height) {
        FrameLayout.LayoutParams p = super.place(k, width, height);
        p.height = Math.min(k.dp(480), height - k.dp(28));
        return p;
    }

    @Override
    protected View make(Kit k) {
        kit = k;
        rows = new Folders();
        places = null;
        shown = null;
        LinearLayout l = k.column();
        l.setBackground(k.box(k.look.menu, 18));
        l.setClipToOutline(true);
        l.setElevation(k.dp(8));
        k.pad(l, 0, 14);
        TextView t = k.text(Type.TITLE, title);
        k.pad(t, 20, 0);
        l.addView(t);
        path = k.text(Type.NOTE, "", k.look.dim);
        l.addView(k.pad(k.line(k.iconButton(Icons.UP, "Up", tab::up), k.gap(4), k.grow(path)), 12, 4));
        list = new Lines(k, rows);
        none = k.text(Type.BODY, "", k.look.dim);
        none.setGravity(Gravity.CENTER);
        FrameLayout middle = new FrameLayout(k.context);
        middle.addView(list);
        middle.addView(none);
        l.addView(k.growDown(middle));
        if (name != null) {
            Field f = k.field("Name", name);
            f.onChange(s -> name = s);
            l.addView(k.pad(k.column(f), 20, 8));
        }
        ok = k.mainButton(Icons.CHECK, name == null ? "This folder" : "Save here", this::choose);
        make = k.button(Icons.NEW_FOLDER, "New folder", this::makeFolder);
        l.addView(k.pad(new End(k, make, k.button("Cancel", this::close), ok), 20, 8));
        changed();
        return l;
    }
}
