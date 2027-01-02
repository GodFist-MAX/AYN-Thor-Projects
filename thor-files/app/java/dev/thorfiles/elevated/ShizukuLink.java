package dev.thorfiles.elevated;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.SystemClock;

import dev.thorfiles.app.Deck;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuProvider;

import java.util.function.Consumer;

/** The way through Shizuku, which gives an app the rights of Android's own shell, without root. */
final class ShizukuLink extends Link {
    static final String ID = "shizuku", APP = ShizukuProvider.MANAGER_APPLICATION_ID;
    private static final int REQUEST = 1;
    /** Shizuku says hello to an app within a moment after it has started. */
    private static final long HELLO = 4_000;

    private final Shizuku.UserServiceArgs worker;
    private boolean listening;
    private volatile boolean heard;

    ShizukuLink(ElevatedSource.Question question) {
        super(ID, "Shizuku", "Device (Shizuku)", 25_000, question);
        Context c = Deck.context();
        worker = new Shizuku.UserServiceArgs(new ComponentName(c, WorkerBinder.class)).tag("files").processNameSuffix("files").daemon(false).version(build(c));
    }

    /** A worker from before an update of the app is replaced. */
    private static int build(Context c) {
        try {
            return (int) (c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime / 1000);
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    State state() {
        if (!on()) return State.OFF;
        try {
            if (!Shizuku.pingBinder()) return installed() ? State.STOPPED : State.MISSING;
            if (Shizuku.isPreV11()) return State.OLD;
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED ? State.READY : State.FORBIDDEN;
        } catch (RuntimeException e) {
            return State.STOPPED; // It ended between two calls.
        }
    }

    private static boolean installed() {
        try {
            Deck.context().getPackageManager().getPackageInfo(APP, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    @Override
    String says(State s) {
        switch (s) {
            case OFF:
                return "Shizuku is turned off in the settings.";
            case MISSING:
                return "Shizuku isn't installed.";
            case OLD:
                return "This Shizuku is too old. Update it first.";
            case STOPPED:
                return "Shizuku isn't running. Start it in its app, then try again.";
            case FORBIDDEN:
                return canAsk() ? "Shizuku hasn't allowed this app yet." : "Shizuku refuses this app. Allow it in Shizuku's list of apps.";
            case READY:
                return root() ? "Shizuku is ready, with the rights of root." : "Shizuku is ready.";
            default:
                throw new AssertionError(s);
        }
    }

    private static boolean root() {
        try {
            return Shizuku.getUid() == 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    boolean reaches(String path) {
        return Free.shared(path) != null || path.startsWith("/data/local/tmp") || root();
    }

    @Override
    boolean early() {
        return on() && !heard && installed() && SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < HELLO;
    }

    @Override
    void begin() {
        if (!listening) {
            listening = true;
            Shizuku.addBinderReceivedListenerSticky(() -> {
                heard = true;
                changed();
            });
            Shizuku.addBinderDeadListener(this::changed);
            Shizuku.addRequestPermissionResultListener((code, result) -> changed());
        }
        ShizukuDoor.open();
    }

    @Override
    void bind() {
        Shizuku.bindUserService(worker, this);
    }

    @Override
    void unbind() {
        if (!Shizuku.pingBinder()) return;
        try {
            Shizuku.unbindUserService(worker, this, true);
        } catch (RuntimeException ignored) {
            // It has just ended by itself, and the worker with it.
        }
    }

    /** Not once the user has told Shizuku never to ask again. */
    @Override
    boolean canAsk() {
        try {
            return !Shizuku.shouldShowRequestPermissionRationale();
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    void ask(Consumer<Boolean> done) {
        Shizuku.OnRequestPermissionResultListener[] me = {null};
        me[0] = (code, result) -> {
            Shizuku.removeRequestPermissionResultListener(me[0]);
            done.accept(result == PackageManager.PERMISSION_GRANTED);
        };
        Shizuku.addRequestPermissionResultListener(me[0]);
        try {
            Shizuku.requestPermission(REQUEST);
        } catch (RuntimeException e) {
            Shizuku.removeRequestPermissionResultListener(me[0]);
            done.accept(false);
        }
    }
}
