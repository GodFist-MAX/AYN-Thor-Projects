package dev.thorfiles.nav;

import android.content.res.Configuration;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.FolderFile;
import dev.thorfiles.app.Jobs;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Tool;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** The two panes. This screen lies below all others and never closes. */
public final class Home extends Screen implements Tree.Taps {
    private static final String TABS = "tabs ", AT = "at ";
    /** From these widths on, in dp, there is room for both panes, for the tree beside one, and for the hints beside the tools. */
    private static final int BOTH = 520, TREE = 800, HINTS = 720;
    private static final long LEAVE = 3000, TYPING = 1000;

    private final PaneModel first = new PaneModel(this, true), second = new PaneModel(this, false);
    private final Runnable keep = this::keep;
    private PaneModel front = first;
    private ToolBar tools;
    private Tree tree;
    private ViewGroup hintsPlace;
    /** With one pane at a time, the two buttons that switch between them. */
    private Btn[] switches;
    /** Whether the displays of the two panes show them, and not another screen that lies over them. */
    private boolean firstSeen = true, secondSeen = true;
    /** What lies around each pane. Null where a quick look finds no room. */
    private final FrameLayout[] lookPlace = new FrameLayout[2];
    private boolean started;
    private long leaving, typedAt;
    private String typed = "";
    /** Where the next flight starts, if the finger has carried the files there. */
    private QuickLook look;
    private Stage flightStage;
    private PointF flightStart;

    private void start() {
        if (started) return;
        started = true;
        load(first);
        load(second);
        for (PlaceGroup g : groups()) g.listen(this::placesChanged);
        Volumes.onChange(this::volumesChanged);
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> lock(source));
            }
        });
    }

    // The tabs of the last time.

    private static Prefs prefs() {
        return Prefs.of("deck");
    }

    private void load(PaneModel p) {
        String s = prefs().text(TABS + p.first, null);
        try {
            JSONArray all = s == null || !PanesPage.goesOn() ? new JSONArray() : new JSONArray(s);
            for (int i = 0; i + 1 < all.length(); i += 2) p.add().restore(all.getString(i), all.getString(i + 1), false);
        } catch (JSONException e) {
            // Then it starts like the first time.
        }
        if (p.tabs.isEmpty()) {
            p.add();
            if (p.first && s == null) p.tab().restore(new Spot(Volumes.all().get(0), "/").save(), Volumes.all().get(0).name(), false);
        }
        p.front((int) Math.max(0, Math.min(p.tabs.size() - 1, prefs().number(AT + p.first, 0))));
    }

    private void keep() {
        for (PaneModel p : panes()) {
            JSONArray all = new JSONArray();
            for (Tab t : p.tabs) all.put(t.save()).put(t.save().isEmpty() ? "" : t.title());
            prefs().put(TABS + p.first, all.toString()).put(AT + p.first, p.at());
        }
    }

    private PaneModel[] panes() {
        return new PaneModel[] {first, second};
    }

    // Views.

    @Override
    protected String title() {
        return "Folders";
    }

    /** Builds the views again. */
    public void rebuild() {
        again();
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        start();
        firstSeen = secondSeen = true;
        Kit k = Kit.of(top), low = bottom == null ? k : Kit.of(bottom);
        PaneView a = new PaneView(k, first), b = new PaneView(low, second);
        int width = width(top);
        // Side by side, very large text would leave nothing of most names.
        boolean beside = width >= BOTH * Math.max(1, Type.BODY.size(k.context) / k.dp(15) / 1.3);
        tools = new ToolBar(low, this, bottom != null || beside);
        if (bottom != null) {
            lookPlace[0] = frame(k, width >= TREE && PanesPage.tree() ? withTree(k, a) : a);
            lookPlace[1] = frame(low, b);
            Kit.fill(top, lookPlace[0]);
            LinearLayout l = low.column();
            l.addView(low.growDown(lookPlace[1]));
            l.addView(tools.edge());
            l.addView(tools);
            Kit.fill(bottom, l);
        } else {
            LinearLayout l = k.column();
            if (!beside) l.addView(switches(k));
            l.addView(k.growDown(beside ? beside(k, a, b) : oneOf(k, a, b)));
            l.addView(tools.edge());
            l.addView(width < HINTS ? tools : toolsAndHints(k));
            Kit.fill(top, l);
        }
        Stage.of(tools).messagesAbove(tools);
        // The display of the pane in use, unless the user is busy with a screen above the panes.
        if (isFront()) Stages.use(Stage.of(front.view()));
        show();
    }

    /** Holds a pane, so that a quick look can lie over it. */
    private static FrameLayout frame(Kit k, View pane) {
        FrameLayout f = new FrameLayout(k.context);
        Kit.fill(f, pane);
        return f;
    }

    private static int width(View v) {
        Configuration c = v.getResources().getConfiguration();
        return c.screenWidthDp;
    }

    private static View upright(Kit k) {
        View line = new View(k.context);
        line.setBackgroundColor(k.look.line);
        line.setLayoutParams(new LinearLayout.LayoutParams(k.dp(1), ViewGroup.LayoutParams.MATCH_PARENT));
        return line;
    }

    private static LinearLayout.LayoutParams part(float weight) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
    }

    private View withTree(Kit k, PaneView a) {
        tree = new Tree(k.pane(false), first, this);
        tree.list().setBackgroundColor(k.look.bar);
        LinearLayout l = new LinearLayout(k.context) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) use(first);
                return super.dispatchTouchEvent(e);
            }
        };
        l.addView(tree.list(), new LinearLayout.LayoutParams(k.dp(244), ViewGroup.LayoutParams.MATCH_PARENT));
        l.addView(upright(k));
        l.addView(a, part(1));
        return l;
    }

    private View beside(Kit k, PaneView a, PaneView b) {
        LinearLayout l = new LinearLayout(k.context);
        l.addView(lookPlace[0] = frame(k, a), part(1));
        l.addView(upright(k));
        l.addView(lookPlace[1] = frame(k, b), part(1));
        return l;
    }

    private View oneOf(Kit k, PaneView a, PaneView b) {
        FrameLayout f = new FrameLayout(k.context);
        f.addView(a);
        f.addView(b);
        lookPlace[0] = lookPlace[1] = null;
        return f;
    }

    private View switches(Kit k) {
        switches = new Btn[2];
        LinearLayout l = k.line();
        l.setBackgroundColor(k.look.ground);
        for (PaneModel p : panes()) {
            Btn b = k.pane(!p.first).flatButton(Icons.FOLDER, "", () -> focusList(p));
            switches[p.first ? 0 : 1] = b;
            l.addView(k.grow(b));
        }
        return l;
    }

    private View toolsAndHints(Kit k) {
        hintsPlace = new FrameLayout(k.context);
        LinearLayout l = new LinearLayout(k.context);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setBackgroundColor(k.look.bar);
        l.addView(tools, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 56));
        l.addView(hintsPlace, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 44));
        return l;
    }

    @Override
    protected ViewGroup hintsPlace() {
        return hintsPlace;
    }

    @Override
    protected void detach() {
        endLook();
        for (PaneModel p : panes()) {
            p.keepPlace();
            if (p.view() != null) p.view().end();
            p.view(null);
        }
        if (tree != null) tree.close();
        tree = null;
        Stage at = tools == null ? null : Stage.of(tools);
        if (at != null) at.messagesAbove(null);
        tools = null;
        hintsPlace = null;
        switches = null;
    }

    /** Brings everything around the panes in line with them. */
    private void show() {
        if (tools == null) return;
        for (PaneModel p : panes()) {
            p.view().active();
            if (switches == null) continue;
            p.view().setVisibility(p == front ? View.VISIBLE : View.GONE);
            switches[p.first ? 0 : 1].label(p.tab().title()).on(p == front);
        }
        tools.update();
    }

    // Panes.

    PaneModel pane() {
        start();
        return front;
    }

    public Pane first() {
        start();
        return first;
    }

    public Pane second() {
        start();
        return second;
    }

    public Pane front() {
        return pane();
    }

    public Pane other() {
        start();
        return opposite(front);
    }

    /**
     * The pane that the tools are for. That is the one in use, unless another screen lies over it. Nobody can see then what
     * is marked there.
     */
    PaneModel forTools() {
        PaneModel p = pane();
        return !seen(p) && seen(opposite(p)) ? opposite(p) : p;
    }

    private boolean seen(PaneModel p) {
        return p.first || !Deck.onBoth() ? firstSeen : secondSeen;
    }

    @Override
    protected void seen(boolean first, boolean second) {
        firstSeen = first;
        secondSeen = second;
        show();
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
        Work.never(keep);
        Work.later(700, keep);
        if (p == first && tree != null) tree.follow();
        if (look != null && look.from == p) follow();
        if (p == front || switches != null) show();
        changed();
    }

    /** Shows a folder differently, from now on. */
    void view(Spot folder, ViewMode m) {
        Views.folder(folder, m);
        viewsChanged();
    }

    void viewsChanged() {
        for (PaneModel p : panes()) {
            for (Tab t : p.tabs) if (t.lookAgain() && t == p.tab()) p.changed();
        }
    }

    /** Android's permission for the files came or went. */
    public void access() {
        if (!started) return;
        first.refresh();
        second.refresh();
        placesChanged();
    }

    private void placesChanged() {
        for (PaneModel p : panes()) {
            p.tab().tryClosed();
            if (p.view() != null) p.view().fillPlaces();
        }
        if (tree != null) tree.fill();
    }

    /** What was open on a card or a drive says that it is gone now, or shows its files again. */
    private void volumesChanged() {
        for (PaneModel p : panes()) {
            for (Tab t : p.tabs) {
                if (t.listing() != null && t.spot().source instanceof DeviceSource && !t.spot().source.id().equals(Volumes.INTERNAL)) t.listing().soon();
            }
        }
    }

    /** Also the names of the other tabs can come from a private place. */
    @Override
    protected boolean isPrivate() {
        for (PaneModel p : panes()) {
            for (Tab t : p.tabs) if (t.spot() != null && t.spot().isPrivate()) return true;
        }
        return false;
    }

    private void lock(String source) {
        if (look != null && look.shows(source)) endLook();
        for (PaneModel p : panes()) {
            for (Tab t : p.tabs) t.lock(source);
        }
    }

    List<PlaceGroup> groups() {
        return Registry.get().places();
    }

    List<Tool> tools() {
        return Registry.get().tools();
    }

    // The tree.

    /** The tree of this pane: beside it if it stands there, or else over it. */
    void side(PaneModel p) {
        if (tree != null && p == first) Stages.use(tree.list());
        else new Side(p).show();
    }

    /** The button above the files puts the tree away and brings it back. */
    void sideButton(PaneModel p) {
        if (p != first || !Deck.onBoth() || width(p.view()) < TREE) {
            new Side(p).show();
            return;
        }
        PanesPage.tree(tree == null);
        rebuild();
    }

    @Override
    public void open(Spot folder) {
        first.go(folder);
    }

    @Override
    public void left() {
    }

    // The focus.

    @Override
    protected View first(boolean second) {
        // While the user works in the upper pane, the ring on the other display starts in the tool bar. In the list, it
        // would take the lower pane into use.
        if (second && forTools() == first && tools != null) return tools.first();
        PaneModel p = !Deck.onBoth() ? front : second ? this.second : first;
        return p.view() == null ? null : p.view().target();
    }

    @Override
    protected void focusMoved() {
        Stage s = Stages.front();
        View f = s == null ? null : s.focus();
        // Behind another screen, a message with a button may have taken the place of the list that had the focus.
        for (PaneModel p : panes()) {
            if (p.view() != null && f != null && p.view().isCovered(f)) {
                s.focus(p.view().target());
                return;
            }
        }
        PaneModel in = paneOf(f), now = InUse.after(forTools(), in, ringShows());
        if (in != null && in != now) {
            // A touch beside the panes has brought this display into use.
            focusList(now);
            return;
        }
        if (in != null && ringShows() && f == in.view().target()) in.pointed = true;
        if (now != front) {
            front = now;
            show();
        } else if (tools != null) {
            tools.update();
        }
        if (look != null && look.from == front) follow();
    }

    /** The pane around this view, or null. The tree belongs to the one that it stands beside. */
    private PaneModel paneOf(View v) {
        return v == null ? null : within(v, first.view()) || tree != null && v == tree.list() ? first : within(v, second.view()) ? second : null;
    }

    /** Another row of this pane has the focus, or gets it once the user comes back to the files. */
    void rowMoved(PaneModel p) {
        if (p != front) return;
        if (tools != null) tools.update();
        if (look != null && look.from == p) follow();
    }

    private static boolean within(View v, View in) {
        for (Object at = v; at instanceof View; at = ((View) at).getParent()) if (at == in) return true;
        return false;
    }

    private boolean inList() {
        Stage s = Stages.front();
        return s != null && front.view() != null && (s.focus() == null || s.focus() == front.view().target());
    }

    void focusList(PaneModel p) {
        if (p.view() == null) return;
        if (!seen(p)) {
            // Another screen lies over it, and that is what the user gets to there.
            Stages.use(Stage.of(p.view()));
            return;
        }
        inUse(p);
        Stages.use(p.view().target());
    }

    void otherPane() {
        focusList(opposite(forTools()));
    }

    /** Whoever has made or found an item with a button in one of the bars goes on with it in the files. */
    void toItem(PaneModel p) {
        View f = p == front && p.view() != null && Stages.front() != null ? Stages.front().focus() : null;
        if (f != null && f != p.view().target() && (within(f, tools) || within(f, p.view()))) focusList(p);
    }

    private void inUse(PaneModel p) {
        if (look != null && look.from != p) endLook();
        if (p == front) return;
        front = p;
        show();
    }

    /** The user touches something in this pane, or in the tree beside it. */
    void use(PaneModel p) {
        leaving = 0;
        if (p == front) return;
        // Where the touch hits nothing, the files get the focus.
        if (paneOf(Stage.of(p.view()).focus()) == p) inUse(p);
        else focusList(p);
    }

    /** The user touches the files of this pane. */
    void touched(PaneModel p) {
        if (!p.pointed) return;
        p.pointed = false;
        if (tools != null) tools.update();
    }

    // The controller.

    @Override
    protected boolean repeats(Press.Key k) {
        return k == Press.Key.X;
    }

    @Override
    protected boolean press(Press p) {
        PaneView v = front.view();
        if (v == null) return false;
        if (!p.is(Press.Key.B)) leaving = 0;
        boolean inList = inList();
        if (p.is(Press.Key.X) && inList && (front.spot() == null || front.pointed)) {
            if (front.spot() != null) v.markCurrent(p.again);
            return true;
        }
        if (p.again) return false;
        for (Action a : Registry.get().actions()) {
            if (!p.same(a.button())) continue;
            Pick what = a.items ? front.pick() : front.pickFolder();
            if (what == null || !a.fits(what)) continue;
            a.start(what);
            return true;
        }
        return p.second ? second(p.key) : plain(p.key, v, inList);
    }

    private boolean plain(Press.Key k, PaneView v, boolean inList) {
        switch (k) {
            case UP:
            case DOWN:
                // Straight from list to list, past the bars between them. Start and L3 lead to those.
                Lines at = inList ? v.list() : tree != null && Stages.front().focus() == tree.list() ? tree.list() : null;
                if (at == null || !ringShows() || !Deck.onBoth() || k != (front.first ? Press.Key.DOWN : Press.Key.UP) || !at.atEnd(k)) return false;
                focusList(opposite(front));
                return true;
            case B:
                if (look != null) {
                    endLook();
                    focusList(front);
                } else if (!inList) focusList(front);
                else if (!front.marked().isEmpty()) front.unmark();
                else if (!front.up()) leave();
                return true;
            case Y:
                if (!inList || front.spot() != null && !front.pointed && front.marked().isEmpty()) return false;
                if (front.spot() == null) v.placeMenu();
                else menuHere();
                return true;
            case L1:
            case R1:
                front.turn(k == Press.Key.L1 ? -1 : 1);
                return true;
            case R2:
                focusList(opposite(front));
                return true;
            case L3:
                if (inList) Stages.use(v.path());
                else if (within(Stages.front().focus(), v)) Stages.use(tools.first());
                else focusList(front);
                return true;
            case START:
                side(front);
                return true;
            default:
                return false;
        }
    }

    private boolean second(Press.Key k) {
        switch (k) {
            case LEFT:
                front.back();
                return true;
            case RIGHT:
                front.forward();
                return true;
            case L1:
                front.close(front.at());
                return true;
            case R1:
                front.newTab(null, true);
                return true;
            case R2:
                swap();
                return true;
            case START:
                Deck.settings(null);
                return true;
            default:
                return false;
        }
    }

    private void leave() {
        long now = SystemClock.uptimeMillis();
        if (now - leaving < LEAVE) {
            Deck.leave();
            return;
        }
        leaving = now;
        Say.it("Once more to leave " + Deck.name());
    }

    void swap() {
        first.swap(second);
        for (PaneModel p : panes()) {
            if (p.view() == null) continue;
            // Each comes from where the other one is.
            int way = p.first ? 1 : -1;
            if (Deck.onBoth()) p.view().arrive(0, way * 0.4f);
            else if (switches == null) p.view().arrive(way * 0.5f, 0);
            else p.view().arrive(way * 0.15f, 0);
        }
    }

    // The quick look.

    /** Shows what has the focus in this pane where the other one is, or ends that. */
    void look(PaneModel p) {
        if (look != null) {
            endLook();
            focusList(p);
            return;
        }
        FrameLayout place = lookPlace[p.first ? 1 : 0];
        if (place == null) {
            Say.it("There is no room for that while the window is so narrow.");
            return;
        }
        look = new QuickLook(Kit.of(place).pane(!p.first), p, () -> look(p));
        // What lies under it can't be seen, so the controller must not find it either.
        place.getChildAt(0).setVisibility(View.INVISIBLE);
        float way = p.first ? -1 : 1;
        look.in(place, Deck.onBoth() ? 0 : way, Deck.onBoth() ? way : 0);
        follow();
        changed();
    }

    private void follow() {
        if (look.from.spot() == null) {
            endLook();
            return;
        }
        FileItem i = look.from.current;
        if (i != null) look.show(new Spot(look.from.tab().listing().source(), i.path), i);
    }

    private void endLook() {
        if (look == null) return;
        QuickLook old = look;
        look = null;
        old.end();
        ViewGroup place = (ViewGroup) old.getParent();
        place.removeView(old);
        place.getChildAt(0).setVisibility(View.VISIBLE);
        changed();
    }

    @Override
    protected boolean stick(float dx, float dy) {
        if (look == null || !look.scrolls()) return false;
        look.scroll(dx, dy);
        return true;
    }

    // Files on their way.

    /** The list under this place of the stage, or null. */
    Lines listAt(Stage s, float x, float y) {
        List<Lines> all = new ArrayList<>();
        if (tree != null) all.add(tree.list());
        for (PaneModel p : panes()) if (p.view() != null && p.view().isShown()) all.add(p.view().list());
        for (Lines l : all) if (Stage.of(l) == s && Drag.on(s, l).contains((int) x, (int) y)) return l;
        return null;
    }

    /** What files would go to if they were let go there, or null. */
    Drag.Target target(Stage s, float x, float y, Pick what) {
        if (tree != null && Stage.of(tree.list()) == s) {
            Rect r = Drag.on(s, tree.list());
            int i = r.contains((int) x, (int) y) ? tree.list().rowAt(x - r.left, y - r.top) : -1;
            View row = i < 0 ? null : tree.list().view(i);
            if (row != null) return tree.target(i, Drag.on(s, row));
        }
        for (PaneModel p : panes()) {
            if (switches != null && p != front) {
                // The other pane can't be seen, but the button that shows it can.
                Rect r = Drag.on(s, switches[p.first ? 0 : 1]);
                if (r.contains((int) x, (int) y) && p.spot() != null) return new Drag.Target(p.spot().name(), p.spot().save(), r, () -> focusList(p));
                continue;
            }
            Drag.Target t = p.view() == null || Stage.of(p.view()) != s ? null : p.view().target(s, x, y, what);
            if (t != null) return t;
        }
        return null;
    }

    Rect landing(PaneModel p) {
        return Drag.on(Stage.of(p.view()), p.view().list());
    }

    /** Copies or moves what was dragged there, or asks which of them. */
    void send(Pick what, Drag.Target to, Stage stage, Rect from) {
        PointF at = new PointF(from.exactCenterX(), from.exactCenterY());
        String how = to.move != null ? to.move ? "move" : "copy" : PanesPage.drop();
        if (!how.equals("ask")) {
            carry(what, to, how.equals("move"), stage, at);
            return;
        }
        boolean[] always = {false};
        Consumer<Boolean> answer = move -> {
            if (always[0]) PanesPage.drop(move ? "move" : "copy");
            carry(what, to, move, null, null);
        };
        FileItem one = what.one();
        new Ask(one != null ? one.name : Texts.count(what.items.size(), "item", "items")).icon(one != null ? Icons.of(Kind.of(one)) : Icons.COPY).text("Copy or move to “" + to.name + "”?")
                .toggle("The same from now on, without asking", false, b -> always[0] = b)
                .main("Copy", () -> answer.accept(false)).button("Move", () -> answer.accept(true)).cancel("Cancel").show();
    }

    private void carry(Pick what, Drag.Target to, boolean move, Stage stage, PointF from) {
        Work.run(stop -> Spot.parse(to.saved), s -> {
            flightStage = stage;
            flightStart = from;
            Jobs jobs = Registry.get().jobs();
            if (move) jobs.move(what.source, what.paths(), s.source, s.path);
            else jobs.copy(what.source, what.paths(), s.source, s.path);
            flightStage = null;
            if (what.pane != null) what.pane.unmark();
        }, Say::failed);
    }

    /** A copy or a move begins: shows where the files go, if that can be seen. */
    public void fly(FileSource from, List<String> paths, FileSource to, String folder) {
        Spot goal = new Spot(to, folder);
        PaneModel a = null, b = null;
        for (PaneModel p : panes()) {
            if (p.view() == null || p.spot() == null) continue;
            if (p.spot().equals(goal)) {
                b = p;
                p.expects = true;
            }
            boolean here = p.spot().source.id().equals(from.id()) && !paths.isEmpty() && p.spot().path.equals(FilePath.parent(paths.get(0)));
            if (here && (a == null || p == front)) a = p;
        }
        if (a == null || b == null || a == b || !a.view().isShown() || !b.view().isShown()) return;
        Set<String> those = new HashSet<>(paths);
        List<FileItem> items = new ArrayList<>();
        for (FileItem i : a.items()) if (those.contains(i.path)) items.add(i);
        if (items.isEmpty()) return;
        Stage sa = flightStage != null ? flightStage : Stage.of(a.view()), sb = Stage.of(b.view());
        PointF start = flightStage != null ? flightStart : a.view().place(sa, those);
        Flight.start(new Card(Kit.of(sa).pane(!b.first), new Pick(a, from, a.spot().path, items, null)), sa, start, sb, b.view().landing(sb), Kit.of(sb).pane(!b.first));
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
        if (e.isCtrlPressed()) {
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_T:
                    front.newTab(null, true);
                    return true;
                case KeyEvent.KEYCODE_W:
                    front.close(front.at());
                    return true;
                case KeyEvent.KEYCODE_L:
                    // The action for it needs a folder, and the places are none.
                    GoTo.show(front);
                    return true;
                default:
                    return false;
            }
        }
        return letter(e);
    }

    /** Typing the start of a name leads to it. */
    private boolean letter(KeyEvent e) {
        int c = e.getUnicodeChar();
        if (c <= ' ' || e.isAltPressed() || e.isMetaPressed() || front.spot() == null || !inList()) return false;
        long now = SystemClock.uptimeMillis();
        typed = (now - typedAt < TYPING ? typed : "") + new String(Character.toChars(c));
        typedAt = now;
        front.view().find(typed);
        Stages.front().showRing(true);
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        List<Hints.Hint> all = new ArrayList<>();
        Pick pick = front.pick(front.current), folder = front.pickFolder();
        for (Action a : Registry.get().actions()) {
            Pick what = a.items ? pick : folder;
            if (a.button() == null || a.button().second != second || what == null || !a.fits(what)) continue;
            // B says it already.
            if (look != null && a.id.equals(PaneActions.LOOK)) continue;
            all.add(new Hints.Hint(Press.of(a.button().key), a.brief()));
        }
        if (second) {
            all.addAll(Hints.of("R1", "New tab", "L1", "Close tab", "R2", "Swap", "Select", Deck.onBoth() ? "One screen" : "Both screens", "Start", "Settings"));
            return all;
        }
        List<Hints.Hint> own = new ArrayList<>();
        if (look != null) own.addAll(Hints.of("B", "End the look"));
        else if (!inList()) own.addAll(Hints.of("B", "To the files"));
        else if (front.spot() == null) own.addAll(Hints.of("B", "Leave", "R2", "Other pane"));
        else own.addAll(Hints.of("B", front.marked().isEmpty() ? "Up" : "Unmark"));
        if (front.spot() != null && inList()) {
            if (pick != null && !pick.items.isEmpty()) own.addAll(Hints.of("X", "Mark"));
            own.addAll(Hints.of("Y", "Menu", "R2", "Other pane"));
        }
        own.addAll(Hints.of("L2", "More"));
        own.addAll(all);
        return own;
    }

    // Doing things.

    /** Everything that can stand in the tool bar. */
    Map<String, Command> commands() {
        Map<String, Command> all = new LinkedHashMap<>();
        List<Command> own = new ArrayList<>();
        own.add(new Command("core.places", "Places and folders", () -> "Places", Icons.TREE, () -> true, () -> side(forTools())));
        own.add(new Command("core.up", "One folder up", () -> "Up", Icons.UP, () -> forTools().spot() != null, () -> forTools().up()));
        own.add(new Command("core.back", "Back to the last folder", () -> "Back", Icons.BACK, () -> forTools().tab().canGoBack(), () -> forTools().back()));
        own.add(new Command("core.forward", "Forward again", () -> "Forward", Icons.FORWARD, () -> forTools().tab().canGoForward(), () -> forTools().forward()));
        own.add(new Command("core.swap", "Swap the panes", () -> "Swap", Icons.SWAP, () -> true, this::swap));
        own.add(new Command("core.tab", "New tab", () -> "New tab", Icons.PLUS, () -> true, () -> forTools().newTab(null, true)));
        own.add(new Command("core.screens", "One screen or both", () -> Deck.onBoth() ? "One screen" : "Both", Deck.onBoth() ? Icons.DECK_ONE : Icons.DECK, () -> true,
                () -> Deck.screens(!Deck.onBoth())));
        own.add(new Command("core.settings", "Settings", () -> "Settings", Icons.SETTINGS, () -> true, () -> Deck.settings(null)));
        for (Command c : own) all.put(c.id, c);
        for (Action a : Registry.get().actions()) all.put(a.id, Command.of(a, this));
        return all;
    }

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

    /** The menu of what is marked or has the focus, or of the folder. */
    void menuHere() {
        Pick p = front.pick();
        if (p != null) menu(p);
        else if (!front.view().placeMenu()) Deck.settings(null);
    }

    public void menu(Pick p) {
        if (p != null) Menus.of(p).show();
    }

    public void choose(String title, Spot start, String name, Consumer<Spot> chosen) {
        new Chooser(title, start, name, chosen).show();
    }
}
