package dev.thorfiles.nav;

import android.view.View;
import android.widget.TextView;

import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Tool;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The places in their groups, then the tools. */
final class PlaceRows extends Lines.Adapter {
    private static final int HEAD = 0, LINE = 1;

    private static final class Entry {
        final String id, head;
        Place place;
        Icon icon;
        String name, note;
        Runnable run;

        Entry(String id, String head) {
            this.id = id;
            this.head = head;
        }
    }

    private final Kit k;
    private final Consumer<Place> open;
    private final List<Entry> entries = new ArrayList<>();

    PlaceRows(Kit k, Consumer<Place> open) {
        this.k = k;
        this.open = open;
    }

    void fill(List<PlaceGroup> groups, List<Tool> tools, Consumer<Tool> use) {
        entries.clear();
        for (PlaceGroup g : groups) {
            List<Place> places = g.places();
            if (places.isEmpty() && g.addLabel() == null) continue;
            add(g, places);
            if (g.addLabel() != null) add("add " + g.id, Icons.PLUS, g.addLabel(), null, g::add);
        }
        if (tools.isEmpty()) return;
        entries.add(new Entry("group tools", "Tools"));
        for (Tool t : tools) add("tool " + t.id, t.icon, t.name, t.note, () -> use.accept(t));
    }

    /** Only what leads to a folder. */
    void fill(List<PlaceGroup> groups) {
        entries.clear();
        for (PlaceGroup g : groups) {
            List<Place> places = new ArrayList<>(g.places());
            places.removeIf(p -> p.saved() == null);
            if (!places.isEmpty()) add(g, places);
        }
    }

    private void add(PlaceGroup g, List<Place> places) {
        entries.add(new Entry("group " + g.id, g.name));
        for (Place p : places) {
            Entry e = new Entry(g.id + " " + p.id, null);
            e.place = p;
            e.run = () -> open.accept(p);
            entries.add(e);
        }
    }

    private void add(String id, Icon icon, String name, String note, Runnable run) {
        Entry e = new Entry(id, null);
        e.icon = icon;
        e.name = name;
        e.note = note;
        e.run = run;
        entries.add(e);
    }

    @Override
    public int count() {
        return entries.size();
    }

    @Override
    public int kind(int i) {
        return entries.get(i).head != null ? HEAD : LINE;
    }

    @Override
    public boolean full(int kind) {
        return kind == HEAD;
    }

    @Override
    public boolean takesFocus(int i) {
        return entries.get(i).head == null;
    }

    @Override
    public Object id(int i) {
        return entries.get(i).id;
    }

    @Override
    public int height(int kind, int width) {
        return kind == HEAD ? Math.round(Type.HEAD.size(k.context) * 1.35f) + k.dp(22) : Row.height(k, false) + k.dp(4);
    }

    @Override
    public View make(Kit kit, int kind) {
        return kind == HEAD ? k.head("") : k.row(null, "", null);
    }

    @Override
    public void bind(View v, int i) {
        Entry e = entries.get(i);
        if (e.head != null) {
            ((TextView) v).setText(e.head);
            return;
        }
        Row r = (Row) v;
        Place p = e.place;
        if (p == null) {
            r.icon(e.icon, k.look.dim).title(e.name).note(e.note).noteInk(0).part(-1);
            return;
        }
        r.icon(p.icon, k.accent).title(p.name).note(p.note()).noteInk(p.isWarning() ? k.look.warn : 0).part(p.used());
    }

    @Override
    public void click(int i) {
        entries.get(i).run.run();
    }

    @Override
    public void hold(int i) {
        menu(i);
    }

    /** The place in this row, or null. */
    Place place(int i) {
        return i < 0 || i >= entries.size() ? null : entries.get(i).place;
    }

    boolean menu(int i) {
        Place p = place(i);
        if (p == null || !p.hasMenu()) return false;
        Menu m = new Menu(p.name).note(p.note()).icon(p.icon, 0);
        p.fill(m);
        m.show();
        return true;
    }
}
