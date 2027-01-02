package dev.thorfiles.nav;

import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;

import java.util.ArrayList;
import java.util.List;

/** One of the two panes. It lives as long as the app's process; its {@link PaneView} comes and goes. */
final class PaneModel implements Pane {
    final Home home;
    final boolean first;
    final List<Tab> tabs = new ArrayList<>();
    private int at;
    private PaneView view;
    FileItem current;

    PaneModel(Home home, boolean first) {
        this.home = home;
        this.first = first;
    }

    void view(PaneView v) {
        view = v;
    }

    PaneView view() {
        return view;
    }

    Tab tab() {
        return tabs.get(at);
    }

    int at() {
        return at;
    }

    Tab add() {
        Tab[] made = new Tab[1];
        made[0] = new Tab(() -> changed(made[0]));
        tabs.add(made[0]);
        return made[0];
    }

    void front(int i) {
        if (i < 0 || i >= tabs.size()) return;
        keepPlace();
        at = i;
        current = null;
        tab().wake();
        changed(tab());
    }

    void keepPlace() {
        if (view != null) tab().place = view.place();
    }

    private void changed(Tab t) {
        if (tabs.isEmpty() || t != tab()) return;
        t.tidy();
        if (view != null) view.update();
        home.changed(this);
    }

    boolean up() {
        keepPlace();
        current = null;
        return tab().up();
    }

    boolean back() {
        keepPlace();
        current = null;
        return tab().back();
    }

    boolean forward() {
        keepPlace();
        current = null;
        return tab().forward();
    }

    void places() {
        keepPlace();
        current = null;
        tab().places();
    }

    /** What an action would be about now, or null while the places show. */
    Pick pick() {
        return pick(current);
    }

    Pick pick(FileItem item) {
        return tab().spot() == null ? null : tab().pick(this, item, home.opposite(this).spot());
    }

    /** The folder itself. */
    Pick pickFolder() {
        Tab t = tab();
        return t.spot() == null ? null : new Pick(this, t.listing().source(), t.spot().path, new ArrayList<>(), home.opposite(this).spot());
    }

    @Override
    public boolean isFirst() {
        return first;
    }

    @Override
    public Spot spot() {
        return tab().spot();
    }

    @Override
    public List<FileItem> items() {
        return tab().items();
    }

    @Override
    public List<FileItem> marked() {
        return tab().marked();
    }

    @Override
    public FileItem current() {
        return current;
    }

    @Override
    public void go(Spot folder) {
        go(folder, null);
    }

    @Override
    public void go(Spot folder, String item) {
        keepPlace();
        current = null;
        tab().go(folder, item);
    }

    @Override
    public void newTab(Spot folder) {
        add();
        front(tabs.size() - 1);
        if (folder != null) tab().go(folder, null);
    }

    @Override
    public void unmark() {
        tab().marked.clear();
        changed(tab());
    }

    @Override
    public void refresh() {
        if (tab().listing() != null) tab().listing().refresh();
    }
}
