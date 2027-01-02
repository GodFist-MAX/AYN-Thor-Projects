package dev.thorfiles.nav;

import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.FolderFile;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Tool;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The two panes. This screen lies below all others and never closes. */
public final class Home extends Screen {
    private final PaneModel first = new PaneModel(this, true), second = new PaneModel(this, false);
    private PaneModel front = first;
    private ToolBar tools;
    private boolean started;

    private void start() {
        if (started) return;
        started = true;
        first.add();
        second.add();
        first.go(new Spot(Volumes.all().get(0), "/"));
        for (PlaceGroup g : groups()) g.listen(this::placesChanged);
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> lock(source));
            }
        });
    }

    @Override
    protected String title() {
        return "Folders";
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        start();
        Kit k = Kit.of(top);
        PaneView a = new PaneView(k, first), b = new PaneView(k, second);
        tools = new ToolBar(k, this);
        if (bottom != null) {
            Kit.fill(top, a);
            LinearLayout l = k.column();
            l.addView(k.growDown(b));
            l.addView(tools);
            Kit.fill(bottom, l);
        } else {
            LinearLayout both = new LinearLayout(k.context);
            both.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            View line = new View(k.context);
            line.setBackgroundColor(k.look.line);
            both.addView(line, new LinearLayout.LayoutParams(k.dp(1), ViewGroup.LayoutParams.MATCH_PARENT));
            both.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            LinearLayout l = k.column();
            l.addView(k.growDown(both));
            l.addView(tools);
            Kit.fill(top, l);
        }
        tools.update();
    }

    @Override
    protected void detach() {
        first.keepPlace();
        second.keepPlace();
        first.view(null);
        second.view(null);
        tools = null;
    }

    // Panes.

    public Pane first() {
        start();
        return first;
    }

    public Pane second() {
        start();
        return second;
    }

    public Pane front() {
        start();
        return front;
    }

    public Pane other() {
        start();
        return opposite(front);
    }

    PaneModel opposite(PaneModel p) {
        return p == first ? second : first;
    }

    boolean ringShows() {
        Stage s = Stages.front();
        return s != null && s.ringShows();
    }

    /** What a pane shows has changed. */
    void changed(PaneModel p) {
        if (tools != null) tools.update();
        changed();
    }

    /** Android's permission for the files came or went. */
    public void access() {
        if (!started) return;
        first.refresh();
        second.refresh();
        placesChanged();
    }

    private void placesChanged() {
        for (PaneModel p : new PaneModel[] {first, second}) {
            if (p.view() != null) p.view().fillPlaces();
        }
    }

    private void lock(String source) {
        for (PaneModel p : new PaneModel[] {first, second}) {
            for (Tab t : p.tabs) {
                if (t.spot() != null && t.spot().source.id().equals(source)) t.forget();
            }
        }
    }

    List<PlaceGroup> groups() {
        return Registry.get().places();
    }

    List<Tool> tools() {
        return Registry.get().tools();
    }

    // The controller.

    @Override
    protected View first(boolean second) {
        PaneModel p = !Deck.onBoth() ? front : second ? this.second : first;
        return p.view() == null ? null : p.view().list();
    }

    @Override
    protected void focusMoved() {
        Stage s = Stages.front();
        View f = s == null ? null : s.focus();
        PaneModel now = front;
        if (f != null) {
            if (within(f, first.view())) now = first;
            else if (within(f, second.view())) now = second;
        }
        if (now != front) {
            front = now;
        }
        if (tools != null) tools.update();
    }

    private static boolean within(View v, View in) {
        for (Object at = v; at instanceof View; at = ((View) at).getParent()) if (at == in) return true;
        return false;
    }

    private boolean inList() {
        Stage s = Stages.front();
        return s != null && front.view() != null && s.focus() == front.view().list();
    }

    @Override
    protected boolean press(Press p) {
        if (front.view() == null) return false;
        Pick pick = front.pick();
        for (Action a : Registry.get().actions()) {
            if (!p.same(a.button()) || p.again) continue;
            Pick what = a.items ? pick : front.pickFolder();
            if (what == null || !a.fits(what)) continue;
            a.start(what);
            return true;
        }
        if (p.again || p.second) return false;
        switch (p.key) {
            case B:
                if (!inList()) focusList(front);
                else if (!front.marked().isEmpty()) front.unmark();
                else front.up();
                return true;
            case X:
                if (front.spot() != null && inList()) front.view().markCurrent();
                return true;
            case Y:
                if (front.spot() == null) front.view().placeMenu();
                else if (pick != null) menu(pick);
                return true;
            case R2:
                if (Deck.onBoth()) return false;
                focusList(opposite(front));
                return true;
            default:
                return false;
        }
    }

    @Override
    protected boolean key(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0 || front.view() == null || Field.typing()) return false;
        for (Action a : Registry.get().actions()) {
            if (!a.isKey(e)) continue;
            Pick what = a.items ? front.pick() : front.pickFolder();
            if (what == null || !a.fits(what)) continue;
            a.start(what);
            return true;
        }
        return false;
    }

    private void focusList(PaneModel p) {
        if (p.view() == null) return;
        for (Stage s : Stages.all()) {
            if (!within(p.view(), s)) continue;
            Stages.use(s);
            s.focus(p.view().list());
        }
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        List<Hints.Hint> all = new ArrayList<>();
        if (!second) {
            all.addAll(Hints.of("B", front.marked().isEmpty() ? "Up" : "Unmark", "X", "Mark", "Y", "Menu", "R2", "Other pane"));
            return all;
        }
        Pick pick = front.pick(), folder = front.pickFolder();
        for (Action a : Registry.get().actions()) {
            Pick what = a.items ? pick : folder;
            if (a.button() != null && a.button().second && what != null && a.fits(what)) all.add(new Hints.Hint(a.button(), a.name));
        }
        return all;
    }

    // Doing things.

    void open(PaneModel p, FileItem i) {
        Spot at = new Spot(p.tab().listing().source(), i.path);
        if (i.folder) {
            FolderFile more = Registry.get().folderFile(at.source, i);
            if (more != null && more.opensSo(i)) Deck.lookInside(more, at);
            else p.go(at);
            return;
        }
        List<FileItem> around = new ArrayList<>();
        for (FileItem f : p.items()) if (!f.folder) around.add(f);
        Deck.openFile(at, i, around);
    }

    public void menu(Pick p) {
        if (p != null) Menus.of(p).show();
    }

    public void choose(String title, Spot start, String name, Consumer<Spot> chosen) {
        new Chooser(title, start, name, chosen).show();
    }
}
