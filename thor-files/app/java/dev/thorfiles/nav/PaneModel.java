package dev.thorfiles.nav;

import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;

import java.util.ArrayList;
import java.util.List;

/** One of the two panes. It lives as long as the app's process; its {@link PaneView} comes and goes. */
final class PaneModel implements Pane, Tab.Owner {
    final Home home;
    final boolean first;
    final List<Tab> tabs = new ArrayList<>();
    private int at;
    private PaneView view;
    FileItem current;
    /** Whether the user can know which file that is. After a touch in the list nobody does until the ring shows again. */
    boolean pointed;
    /** Files were sent to the folder that it shows, and the first of them should be seen when they arrive. */
    boolean expects;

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

    // Tabs.

    Tab tab() {
        return tabs.get(at);
    }

    int at() {
        return at;
    }

    /** At the end, without going there. */
    Tab add() {
        Tab t = new Tab(this);
        tabs.add(t);
        return t;
    }

    /** Beside the one that is in front. Null shows the places. */
    void newTab(Spot folder, boolean toFront) {
        Tab t = new Tab(this);
        tabs.add(at + 1, t);
        if (folder != null) t.restore(folder.save(), folder.name(), true);
        if (toFront) front(at + 1);
        else changed(tab());
    }

    void front(int i) {
        if (i < 0 || i >= tabs.size()) return;
        keepPlace();
        expects = false;
        at = i;
        current = null;
        tab().wake();
        changed(tab());
    }

    /** The next or the one before, in a circle. */
    void turn(int by) {
        if (tabs.size() > 1) front(Math.floorMod(at + by, tabs.size()));
    }

    void close(int i) {
        if (i < 0 || i >= tabs.size()) return;
        if (tabs.size() == 1) {
            places();
            return;
        }
        keepPlace();
        Tab t = tabs.remove(i);
        if (i < at || at == tabs.size()) at--;
        current = null;
        tab().wake();
        changed(tab());
        t.close();
    }

    void closeOthers(int i) {
        Tab keep = tabs.get(i);
        keepPlace();
        List<Tab> gone = new ArrayList<>(tabs);
        gone.remove(keep);
        tabs.clear();
        tabs.add(keep);
        at = 0;
        current = null;
        keep.wake();
        changed(keep);
        for (Tab t : gone) t.close();
    }

    /** Each pane gets what the other one had. */
    void swap(PaneModel o) {
        keepPlace();
        o.keepPlace();
        List<Tab> mine = new ArrayList<>(tabs);
        int atMine = at;
        take(o.tabs, o.at);
        o.take(mine, atMine);
        changed();
        o.changed();
    }

    private void take(List<Tab> others, int front) {
        List<Tab> now = new ArrayList<>(others);
        tabs.clear();
        tabs.addAll(now);
        for (Tab t : tabs) t.owner = this;
        at = front;
        current = null;
    }

    void keepPlace() {
        if (view != null) tab().place = view.place();
    }

    @Override
    public void changed(Tab t) {
        if (tabs.isEmpty() || t != tab()) return;
        t.tidy();
        if (view != null) view.update();
        home.changed(this);
    }

    /** What shows is the same, but it looks different: another order, other marks. */
    void changed() {
        changed(tab());
    }

    // Going somewhere.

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

    /** To a folder above, with the focus on the way that led down from it. */
    void goUpTo(Spot folder) {
        String from = null;
        for (Spot s = spot(), up; s != null && from == null; s = up) {
            up = Closed.up(s);
            if (folder.equals(up)) from = Closed.pathIn(up, FilePath.parent(s.path) == null ? s.source.inside() : s);
        }
        go(folder, from);
    }

    void places() {
        keepPlace();
        current = null;
        tab().places();
    }

    /** What an action would be about now, or null while the places show. */
    Pick pick() {
        return pick(pointed ? current : null);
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
        expects = false;
        current = null;
        tab().go(folder, item);
        if (item != null) home.toItem(this);
    }

    @Override
    public void newTab(Spot folder) {
        newTab(folder, true);
    }

    @Override
    public void unmark() {
        tab().marked.clear();
        changed();
    }

    @Override
    public void refresh() {
        if (tab().listing() != null) tab().listing().refresh();
    }
}
