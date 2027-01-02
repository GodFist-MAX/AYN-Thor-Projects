package dev.thorfiles.ui;

import android.view.View;

import dev.thorfiles.fs.Spot;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** The stages that show, and the one that is in use: the last one that was touched or got a button. */
public final class Stages {
    private static final Pad PAD = new Pad();
    private static final List<Stage> ALL = new ArrayList<>();
    private static final List<Overlay> WAITING = new ArrayList<>();
    private static Stage front, focused;
    private static Runnable onUse;
    private static Supplier<Spot> where = () -> null;
    private static boolean locked;

    private Stages() {
    }

    static Pad pad() {
        return PAD;
    }

    /** Who gets the presses. */
    public static void listen(Pad.Target target) {
        PAD.target(target);
    }

    /** Runs when the other stage is in use. */
    public static void onUse(Runnable r) {
        onUse = r;
    }

    /** Says in which folder or file the user is. Null if that is in no source. */
    public static void where(Supplier<Spot> s) {
        where = s;
    }

    static Spot where() {
        return where.get();
    }

    /** Closes the menus and boxes that were opened in this source or in an archive that lies in it. It is locked now. */
    public static void closeIn(String source) {
        List<Overlay> all = new ArrayList<>(WAITING);
        for (Stage s : ALL) all.addAll(s.overlays());
        for (Overlay o : all) if (o.where != null && o.where.isIn(source)) o.close();
    }

    /** The stage that is in use, or null while the app shows nothing. */
    public static Stage front() {
        return front;
    }

    /** The stage of the top or of the bottom display, or null. */
    public static Stage of(boolean top) {
        for (Stage s : ALL) {
            if (s.top == top) return s;
        }
        return null;
    }

    public static List<Stage> all() {
        return new ArrayList<>(ALL);
    }

    /** Brings a stage into use. To go to a view there, use {@link #use(View)}. */
    public static void use(Stage s) {
        if (front != s && ALL.contains(s)) bring(s, null);
    }

    /** Goes to this view, on whichever stage it is. What had the focus there before doesn't count any more. */
    public static void use(View v) {
        Stage s = Stage.of(v);
        if (!ALL.contains(s)) return;
        if (front == s) s.focus(v);
        else bring(s, v);
    }

    /** Everyone hears of it only when the focus and the ring are where they belong. Without a view, the focus stays. */
    private static void bring(Stage s, View focus) {
        boolean ring = front != null && front.ring(false);
        front = s;
        if (focus != null) s.take(focus, ring);
        else if (ring) s.ring(true);
        if (onUse != null) onUse.run();
    }

    /** A finger is down on this stage, and the stage tells about it. True if anything is another way than before. */
    static boolean touch(Stage s) {
        if (!ALL.contains(s)) return false;
        boolean ring = front != null && front.ring(false), news = ring || front != s;
        front = s;
        return news;
    }

    /** The activity of this stage shows from now on. */
    public static void in(Stage s) {
        if (ALL.contains(s)) return;
        ALL.add(s);
        if (front == null) front = s;
        showWaiting();
        if (onUse != null) onUse.run();
    }

    /** It doesn't show any more. Its overlays go over to the stage that is left, or wait for the next one. */
    public static void out(Stage s) {
        if (!ALL.remove(s)) return;
        if (focused == s) focused = null;
        if (front == s) front = ALL.isEmpty() ? null : ALL.get(0);
        for (Overlay o : s.takeOverlays(o -> true)) show(o);
        if (onUse != null) onUse.run();
    }

    /** While the app is locked, only overlays show that belong to the lock. The others wait. */
    public static void locked(boolean now) {
        locked = now;
        if (!now) {
            showWaiting();
            return;
        }
        for (Stage s : ALL) WAITING.addAll(s.takeOverlays(o -> !o.onLock()));
    }

    private static void showWaiting() {
        List<Overlay> all = new ArrayList<>(WAITING);
        WAITING.clear();
        for (Overlay o : all) show(o);
    }

    static void show(Overlay o) {
        if (front != null && (!locked || o.onLock())) front.add(o);
        else WAITING.add(o);
    }

    static void forget(Overlay o) {
        WAITING.remove(o);
    }

    static void windowFocus(Stage s, boolean has) {
        if (has) focused = s;
        else if (focused == s) focused = null;
        // Keys that are let go while another app is in front never arrive here.
        if (focused == null) PAD.reset();
    }
}
