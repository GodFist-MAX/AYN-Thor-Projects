package dev.crosswave.launcher;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;
import android.widget.FrameLayout;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/**
 * Plays one .lkd clip behind the menu and, when Span both screens is on, the matching lower band
 * on the bottom screen. Drawing stops when another app is in front or the screen is off, and it
 * never asks the GPU for more frames than the 30 or 60 FPS preset. While the clip can't be read,
 * both screens show the theme's own background, and the clip starts once its file is there.
 */
final class LkdDirector {
    /** How often a clip that couldn't be read is looked for again, while the menu is on the screen. */
    private static final long RETRY_MS = 2000;

    private static LkdLayer top, bottom;
    private static DisplayManager.DisplayListener displays;
    private static volatile LkdFile clip;
    private static volatile String loadedId = "";
    /** The clip that is being read right now, or null. */
    private static String loading;
    /** The clip the settings name while it can't be read, or null, and the stamp its file had at the last try. */
    private static String missing, tried;
    private static boolean looking;
    private static volatile float speed = 1f;
    private static volatile float dim = 1f;
    private static volatile boolean span;
    private static boolean crop;
    private static volatile boolean hold = true;
    private static volatile int fpsCap = 60;
    private static boolean topStarted, bottomStarted;
    private static long baseNs, frozenNs;
    private static boolean ticking;

    private static final Runnable tick = new Runnable() {
        @Override
        public void run() {
            ticking = false;
            if (hold || clip == null) return;
            if (top != null) top.present();
            if (span && bottom != null) bottom.present();
            schedule();
        }
    };

    private static final Runnable look = new Runnable() {
        @Override
        public void run() {
            looking = false;
            App app = App.I;
            String id = missing, was = tried;
            if (app == null || id == null) return;
            app.io.execute(() -> {
                boolean changed = !stamp(LkdLibrary.find(app, id)).equals(was);
                app.main.post(() -> {
                    if (changed && id.equals(missing)) apply(app);
                    else sync();
                });
            });
        }
    };

    private LkdDirector() {
    }

    static void bindTop(MainActivity activity, FrameLayout root) {
        if (top != null) top.destroy();
        top = new LkdLayer(activity, root);
        listen(activity);
        apply(App.I);
    }

    static void bindBottom(BottomActivity activity, FrameLayout root) {
        if (bottom != null) bottom.destroy();
        bottom = new LkdLayer(activity, root);
        apply(App.I);
    }

    static void unbindTop() {
        if (top != null) top.destroy();
        top = null;
    }

    static void unbindBottom() {
        if (bottom != null) bottom.destroy();
        bottom = null;
    }

    /** Which frame the shared clock is on. Both screens read this so they stay in step. */
    static int frameNow(LkdFile c) {
        if (c == null || c.count <= 0) return 0;
        long elapsed = hold ? frozenNs : System.nanoTime() - baseNs;
        if (elapsed < 0) elapsed = 0;
        return LkdPace.frameAt(elapsed, c.count, speed);
    }

    static void apply(App app) {
        if (app == null || app.store == null) return;
        fpsCap = app.menuFps() <= 30 ? 30 : 60;
        speed = (float) app.store.num("pioneerSpeed", 1);
        dim = (float) app.store.num("pioneerDim", 1);
        span = app.store.bool("pioneerSpan");
        crop = LkdFit.CROP.equals(app.store.str("pioneerScale"));
        String id = app.store.str("pioneerAnim");
        String want = id == null || "off".equals(id) ? "" : id;
        if (want.isEmpty()) {
            clip = null;
            loadedId = "";
            missing = null;
        }
        if (want.isEmpty() || playing(want) || want.equals(loading)) {
            if (!want.equals(loading)) loading = null;
            publish(app);
            return;
        }
        loading = want;
        if (!want.equals(missing)) missing = null;
        app.io.execute(() -> {
            File file = LkdLibrary.find(app, want);
            // From before the reading: a file that is still being copied has another one the next time.
            String stamp = stamp(file);
            LkdFile decoded = null;
            String error = "not in the lkd folder";
            if (file != null) {
                try {
                    decoded = LkdFile.decode(read(file));
                    LkdGlow.add(decoded);
                } catch (IOException e) {
                    error = e.getMessage();
                }
            }
            if (decoded == null) Log.w(App.TAG, "lkd: can't play " + want + ": " + error);
            LkdFile got = decoded;
            app.main.post(() -> {
                // Off, or another clip, was picked meanwhile.
                if (!want.equals(loading)) return;
                loading = null;
                clip = got;
                loadedId = got == null ? "" : want;
                missing = got == null ? want : null;
                tried = stamp;
                if (got != null && !hold) baseNs = System.nanoTime();
                publish(app);
            });
        });
    }

    /** Whether that clip is the one on the screen. Safe from any thread. */
    static boolean playing(String id) {
        return clip != null && loadedId.equals(id);
    }

    /** What a clip's file looks like from outside, or "" without one. A new or changed file is worth another try. */
    private static String stamp(File f) {
        return f == null ? "" : f.getPath() + '|' + f.length() + '|' + f.lastModified();
    }

    static void topRunning(boolean on) {
        topStarted = on;
        sync();
    }

    static void bottomRunning(boolean on) {
        bottomStarted = on;
        sync();
    }

    /** Activity pause: release the GL thread. Resume draws again only while the menu is in front. */
    static void glPause(boolean topScreen, boolean pause) {
        LkdLayer layer = topScreen ? top : bottom;
        if (layer == null) return;
        if (pause) layer.sleep();
        else sync();
    }

    /** Something covered the menu, or it came back. Safe from any thread. */
    static void note() {
        App app = App.I;
        if (app != null) app.main.post(LkdDirector::sync);
    }

    private static void publish(App app) {
        if (top != null) top.show(clip, span ? LkdFit.Part.UPPER : LkdFit.Part.ALL, crop, dim);
        if (bottom != null) bottom.show(span ? clip : null, LkdFit.Part.LOWER, crop, dim);
        boolean on = clip != null;
        MainActivity m = app.top;
        if (m != null) m.pioneer(on, missing);
        BottomActivity b = app.bottom;
        if (b != null) b.pioneer(on && span);
        sync();
    }

    private static void sync() {
        App app = App.I;
        boolean screen = app != null && screenOn(app);
        boolean covered = app == null || !app.topVisible || app.gameTop || app.appTop || app.topAway;
        boolean seen = topStarted && screen && !covered;
        boolean run = clip != null && seen;
        setHold(!run);
        if (top != null) {
            if (run) top.wake();
            else top.sleep();
        }
        if (bottom != null) {
            if (run && span && bottomStarted) bottom.wake();
            else bottom.sleep();
        }
        if (run) schedule();
        boolean wait = missing != null && seen;
        if (app == null || wait == looking) return;
        looking = wait;
        if (wait) app.main.postDelayed(look, RETRY_MS);
        else app.main.removeCallbacks(look);
    }

    private static void setHold(boolean on) {
        if (on == hold) return;
        long now = System.nanoTime();
        if (on) {
            frozenNs = now - baseNs;
            hold = true;
        } else {
            baseNs = now - frozenNs;
            hold = false;
        }
    }

    private static void schedule() {
        App app = App.I;
        if (ticking || hold || clip == null || app == null) return;
        long delay = LkdPace.redrawDelayMs(clip.count, speed, fpsCap);
        if (delay < 0) return;
        ticking = true;
        app.main.postDelayed(tick, delay);
    }

    private static boolean screenOn(Context c) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        if (pm != null && !pm.isInteractive()) return false;
        return Screens.topOn(c);
    }

    private static void listen(Context c) {
        if (displays != null) return;
        DisplayManager dm = c.getSystemService(DisplayManager.class);
        if (dm == null) return;
        displays = new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int displayId) {
            }

            @Override
            public void onDisplayRemoved(int displayId) {
            }

            @Override
            public void onDisplayChanged(int displayId) {
                if (displayId == Display.DEFAULT_DISPLAY && App.I != null) App.I.main.post(LkdDirector::sync);
            }
        };
        dm.registerDisplayListener(displays, App.I.main);
    }

    private static byte[] read(File f) throws IOException {
        long len = f.length();
        if (len <= 0 || len > 48L * 1024 * 1024) throw new IOException("animation file is the wrong size");
        byte[] data = new byte[(int) len];
        try (FileInputStream in = new FileInputStream(f)) {
            int got = 0;
            while (got < data.length) {
                int n = in.read(data, got, data.length - got);
                if (n < 0) break;
                got += n;
            }
            if (got != data.length) throw new IOException("short read");
        }
        return data;
    }
}
