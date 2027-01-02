package dev.thorfiles.ui;

import java.util.ArrayList;
import java.util.List;

/** The stages that show, and the one that is in use: the last one that was touched or got a button. */
public final class Stages {
    private static final Pad PAD = new Pad();
    private static final List<Stage> ALL = new ArrayList<>();
    private static final List<Overlay> WAITING = new ArrayList<>();
    private static Stage front, focused;
    private static Runnable onUse;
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

    public static void use(Stage s) {
        if (front == s || s == null) return;
        Stage before = front;
        front = s;
        if (before != null && before.ringShows()) {
            before.showRing(false);
            s.showRing(true);
        }
        if (onUse != null) onUse.run();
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
