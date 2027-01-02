package dev.thorfiles.nav;

import android.graphics.Rect;
import android.view.View;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Tool;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The places with the folders in them, as a tree, and the tools below. It belongs to one pane: what is chosen opens there,
 * and it opens by itself as far as the folder that the pane shows.
 */
final class Tree extends Lines.Adapter {
    interface Taps {
        void open(Spot folder);

        /** Something else was done, such as opening a tool. */
        void left();
    }

    /** From LINE on, the kinds are the shapes of {@link TreeRow}. */
    private static final int HEAD = 0, LINE = 1;
    private static final int MOST_WATCHED = 40;

    private static final class Node {
        final Node in;
        final int depth;
        final String id, name;
        final Icon icon;
        boolean head;
        Place place;
        Runnable run;
        /** The folder, as {@link Spot#save} writes it, or null if it is none. */
        String saved;
        Spot spot;
        /** The folders in it. Null until they were read. */
        List<Node> inside;
        boolean open, reading;
        /** It was opened to show where the pane is, so it closes again when the pane goes elsewhere. */
        boolean byItself;
        Closeable watch;

        Node(Node in, String id, String name, Icon icon) {
            this.in = in;
            this.id = id;
            this.name = name;
            this.icon = icon;
            depth = in == null ? 0 : in.depth + 1;
        }
    }

    private final Kit k;
    private final PaneModel pane;
    private final Taps taps;
    private final List<Node> roots = new ArrayList<>(), shown = new ArrayList<>();
    private final Lines list;
    /** Only measures. */
    private final TreeRow ruler;
    private final Closeable heard;
    private int watched;
    private Node here;
    private Spot followed;
    /** The folders that still have to be opened on the way to the pane's folder. */
    private List<String> way = new ArrayList<>();
    /** The last one on that way that is known. */
    private Node at;
    private boolean closed;

    Tree(Kit k, PaneModel pane, Taps taps) {
        this.k = k;
        this.pane = pane;
        this.taps = taps;
        list = new Lines(k, this);
        ruler = new TreeRow(k);
        fill();
        heard = Events.listen(new Events.Listener() {
            @Override
            public void changed(String source, String folder) {
                String saved = Spot.save(source, folder);
                Work.main(() -> again(roots, saved));
            }

            @Override
            public void locked(String source) {
                Work.main(() -> lock(source));
            }
        });
        follow();
    }

    Lines list() {
        return list;
    }

    void close() {
        closed = true;
        shut(heard);
        for (Node n : roots) forget(n);
    }

    private static void shut(Closeable c) {
        try {
            if (c != null) c.close();
        } catch (IOException ignored) {
            // It only stops telling.
        }
    }

    // What is in it.

    /** The places may be others. What was open stays open. */
    void fill() {
        Map<String, Node> before = new HashMap<>();
        for (Node n : roots) before.put(n.id, n);
        roots.clear();
        for (PlaceGroup g : pane.home.groups()) {
            List<Place> places = g.places();
            if (places.isEmpty() && g.addLabel() == null) continue;
            head(g.id, g.name);
            for (Place p : places) {
                Node n = new Node(null, g.id + " " + p.id, p.name, p.icon), old = before.remove(n.id);
                n.place = p;
                n.saved = p.saved();
                n.run = p.run();
                if (old != null && n.saved != null && n.saved.equals(old.saved)) take(n, old);
                roots.add(n);
            }
            if (g.addLabel() != null) line("add " + g.id, g.addLabel(), Icons.PLUS, g::add);
        }
        List<Tool> tools = pane.home.tools();
        head("tools", "Tools");
        for (Tool t : tools) line("tool " + t.id, t.name, t.icon, () -> Deck.openTool(t.id));
        line("settings", "Settings", Icons.SETTINGS, () -> Deck.settings(null));
        for (Node n : before.values()) forget(n);
        show();
    }

    private void head(String id, String name) {
        Node n = new Node(null, "head " + id, name, null);
        n.head = true;
        roots.add(n);
    }

    private void line(String id, String name, Icon icon, Runnable run) {
        Node n = new Node(null, id, name, icon);
        n.run = run;
        roots.add(n);
    }

    private void take(Node n, Node old) {
        n.spot = old.spot;
        n.open = old.open;
        n.byItself = old.byItself;
        n.watch = old.watch;
        old.watch = null;
        if (old.inside != null) {
            n.inside = new ArrayList<>();
            for (Node c : old.inside) {
                Node m = new Node(n, c.id, c.name, c.icon);
                m.saved = c.saved;
                take(m, c);
                n.inside.add(m);
            }
        }
        if (here == old) here = n;
    }

    private void forget(Node n) {
        if (n.watch != null) {
            shut(n.watch);
            n.watch = null;
            watched--;
        }
        if (n.inside != null) for (Node c : n.inside) forget(c);
        n.inside = null;
    }

    private void show() {
        shown.clear();
        for (Node n : roots) show(n);
        list.changed();
    }

    private void show(Node n) {
        shown.add(n);
        if (n.open && n.inside != null) for (Node c : n.inside) show(c);
    }

    private void lock(String source) {
        for (Node n : roots) {
            if (n.spot == null || !n.spot.isIn(source)) continue;
            forget(n);
            n.open = false;
        }
        show();
    }

    // Opening and closing.

    private void toggle(Node n) {
        if (n.saved == null) return;
        n.byItself = false;
        n.open = !n.open;
        if (n.open && n.inside == null) read(n, true);
        show();
    }

    /** The folder has changed. Only what is known already is read again. */
    private void again(List<Node> in, String saved) {
        if (closed) return;
        for (Node n : in) {
            if (n.inside == null) continue;
            if (saved.equals(n.saved)) read(n, false);
            else again(n.inside, saved);
        }
    }

    private void read(Node n, boolean asked) {
        if (n.reading) return;
        n.reading = true;
        Work.run(stop -> {
            Spot s = n.spot != null ? n.spot : Spot.parse(n.saved), held = s.hold();
            try {
                List<FileItem> all = new ArrayList<>();
                Deck.ask(held.source, () -> {
                    all.clear();
                    held.source.list(held.path, i -> {
                        if (i.folder && !FileSink.isPart(i.name)) all.add(i);
                    }, stop);
                    return null;
                }, stop);
                return new Object[] {s, Order.NORMAL.sort(all)};
            } finally {
                held.release();
            }
        }, found -> {
            n.reading = false;
            if (closed) return;
            n.spot = (Spot) found[0];
            @SuppressWarnings("unchecked")
            List<FileItem> folders = (List<FileItem>) found[1];
            fill(n, folders);
            watch(n);
            show();
            if (!way.isEmpty()) step();
        }, e -> {
            n.reading = false;
            n.open = false;
            way.clear();
            if (asked) Say.failed(e);
            show();
        });
    }

    private void fill(Node n, List<FileItem> folders) {
        Map<String, Node> before = new HashMap<>();
        if (n.inside != null) for (Node c : n.inside) before.put(c.saved, c);
        boolean hidden = Views.usual().hidden;
        List<Node> now = new ArrayList<>();
        for (FileItem f : folders) {
            Spot spot = Closed.reach(new Spot(n.spot.source, f.path));
            String saved = spot.save();
            Node old = before.remove(saved);
            // The pane may be in a hidden folder.
            if (f.hidden() && !hidden && old == null && !way.contains(saved)) continue;
            if (old == null) {
                old = new Node(n, n.id + "/" + f.name, f.name, Icons.FOLDER);
                old.saved = saved;
                old.spot = spot;
            }
            now.add(old);
        }
        for (Node gone : before.values()) forget(gone);
        n.inside = now;
    }

    private void watch(Node n) {
        if (n.watch != null || watched >= MOST_WATCHED) return;
        watched++;
        String saved = n.saved;
        Spot s = n.spot;
        Work.run(stop -> s.source.watch(s.path, () -> Work.main(() -> Work.later(300, () -> again(roots, saved)))), w -> {
            if (w == null || closed || n.watch != null || n.inside == null) {
                shut(w);
                watched--;
            } else {
                n.watch = w;
            }
        }, e -> watched--);
    }

    // Where the pane is.

    /** Shows the folder that the pane shows, and opens what lies above it. */
    void follow() {
        Spot now = pane.spot();
        if (now == null ? followed == null : now.equals(followed)) return;
        followed = now;
        List<String> up = new ArrayList<>();
        for (Spot s = now; s != null; s = Closed.up(s)) up.add(s.save());
        way.clear();
        if (up.isEmpty()) {
            here(null);
            return;
        }
        // Where the user has already gone down to it himself, it stays there.
        for (Node n : shown) {
            if (!up.get(0).equals(n.saved)) continue;
            here(n);
            return;
        }
        Node from = null;
        int least = Integer.MAX_VALUE;
        for (Node n : roots) {
            int i = n.saved == null ? -1 : up.indexOf(n.saved);
            if (i < 0 || i >= least) continue;
            least = i;
            from = n;
        }
        if (from == null) {
            here(null);
            return;
        }
        for (int i = least - 1; i >= 0; i--) way.add(up.get(i));
        at = from;
        step();
    }

    private void step() {
        while (true) {
            if (way.isEmpty()) {
                here(at);
                return;
            }
            if (at.inside == null) {
                read(at, false);
                return;
            }
            if (!at.open) at.open = at.byItself = true;
            Node next = null;
            for (Node c : at.inside) if (way.get(0).equals(c.saved)) next = c;
            if (next == null) {
                way.clear();
                here(at);
                return;
            }
            way.remove(0);
            at = next;
        }
    }

    private void here(Node n) {
        here = n;
        for (Node r : roots) closeBehind(r);
        show();
        int i = shown.indexOf(n);
        if (i >= 0) list.row(i);
    }

    private void closeBehind(Node n) {
        if (n.inside == null) return;
        for (Node c : n.inside) closeBehind(c);
        if (!n.open || !n.byItself) return;
        for (Node h = here; h != null; h = h.in) if (h == n) return;
        for (Node c : n.inside) if (c.open) return;
        n.open = n.byItself = false;
    }

    /** What files would go to if they were let go on this row, or null. */
    Drag.Target target(int i, Rect box) {
        Node n = i < 0 || i >= shown.size() ? null : shown.get(i);
        if (n == null || n.saved == null || n.spot != null && !n.spot.source.can().contains(Can.WRITE)) return null;
        return new Drag.Target(n.name, n.saved, box, n.open ? null : () -> {
            if (!n.open) toggle(n);
        });
    }

    // As a list.

    @Override
    public int count() {
        return shown.size();
    }

    @Override
    public int kind(int i) {
        Node n = shown.get(i);
        return n.head ? HEAD : LINE + ruler.shape(n.depth, n.name, n.place == null ? null : n.place.note(), list.getWidth());
    }

    @Override
    public boolean takesFocus(int i) {
        return !shown.get(i).head;
    }

    @Override
    public Object id(int i) {
        return shown.get(i).id;
    }

    @Override
    public int height(int kind, int width) {
        return kind == HEAD ? Math.round(Type.HEAD.size(k.context) * 1.35f) + k.dp(16) : TreeRow.height(k, kind - LINE);
    }

    @Override
    public View make(Kit kit, int kind) {
        if (kind != HEAD) return new TreeRow(k);
        TextView t = k.head("");
        t.setPadding(k.dp(14), k.dp(10), k.dp(8), 0);
        return t;
    }

    @Override
    public void bind(View v, int i) {
        Node n = shown.get(i);
        if (n.head) {
            ((TextView) v).setText(n.name);
            return;
        }
        Place p = n.place;
        Boolean open = n.saved == null || n.inside != null && n.inside.isEmpty() ? null : n.open;
        ((TreeRow) v).set(n.depth, n.icon, n.saved == null && p == null ? k.look.dim : k.accent, n.name, p == null ? null : p.note(),
                p != null && p.isWarning() ? k.look.warn : 0, p == null ? -1 : p.used(), open, n == here, () -> toggle(n));
    }

    @Override
    public void click(int i) {
        Node n = shown.get(i);
        if (n.run != null) {
            n.run.run();
            taps.left();
            return;
        }
        // A tap on the folder that shows opens and closes it, because there is nowhere to go.
        if (n == here) {
            toggle(n);
            return;
        }
        if (n.spot != null) go(n, n.spot);
        else Work.run(stop -> Spot.parse(n.saved), s -> go(n, s), Say::failed);
    }

    private void go(Node n, Spot s) {
        n.spot = s;
        taps.open(s);
    }

    @Override
    public void hold(int i) {
        menu(i);
    }

    private void menu(int i) {
        Node n = shown.get(i);
        if (n.saved == null && (n.place == null || !n.place.hasMenu())) return;
        Menu m = new Menu(n.name).icon(n.icon, k.accent);
        if (n.place != null) m.note(n.place.note());
        if (n.saved != null) {
            m.add(Icons.PLUS, "Open in a new tab", () -> Work.run(stop -> Spot.parse(n.saved), s -> pane.newTab(s, true), Say::failed));
            m.add(Icons.SWAP, "Open in the other pane", () -> Work.run(stop -> Spot.parse(n.saved), s -> pane.home.opposite(pane).go(s), Say::failed));
        }
        if (n.place != null && n.place.hasMenu()) {
            m.line();
            n.place.fill(m);
        }
        m.show();
    }

    @Override
    public String hint(int i) {
        return "Open";
    }

    @Override
    public boolean press(Press p, int i) {
        Node n = shown.get(i);
        if (p.is(Press.Key.RIGHT) && n.saved != null && !n.open && (n.inside == null || !n.inside.isEmpty())) {
            toggle(n);
            return true;
        }
        if (p.is(Press.Key.LEFT)) {
            if (n.open && n.inside != null && !n.inside.isEmpty()) toggle(n);
            else if (n.in != null) list.row(shown.indexOf(n.in));
            else return p.again;
            return true;
        }
        if (p.is(Press.Key.Y) && !p.again) {
            menu(i);
            return true;
        }
        return false;
    }
}
