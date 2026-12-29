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
 * never asks the GPU for more frames than the 30 or 60 FPS preset.
 */
final class LkdDirector {
    private static LkdLayer top, bottom;
    private static DisplayManager.DisplayListener displays;
    private static volatile LkdFile clip;
    private static volatile String loadedId = "";
    private static volatile float speed = 1f;
    private static volatile float dim = 1f;
    private static volatile boolean span;
    private static volatile boolean hold = true;
    private static volatile int fpsCap = 60;
    private static int generation;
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
        float sp = speed < 0.25f ? 0.25f : (speed > 4f ? 4f : speed);
        long step = (long) (LkdFile.FRAME_MS * 1_000_000d / sp);
        if (step < 1) step = 1;
        long index = elapsed / step;
        return (int) (index % c.count);
    }

    static void apply(App app) {
        if (app == null || app.store == null) return;
        fpsCap = app.menuFps() <= 30 ? 30 : 60;
        speed = (float) app.store.num("pioneerSpeed", 1);
        dim = (float) app.store.num("pioneerDim", 1);
        span = app.store.bool("pioneerSpan");
        String id = app.store.str("pioneerAnim");
        if (id == null || id.isEmpty()) id = "off";
        if ("off".equals(id)) {
            generation++;
            clip = null;
            loadedId = "";
            publish(app);
            return;
        }
        if (id.equals(loadedId) && clip != null) {
            publish(app);
            return;
        }
        final String want = id;
        final int gen = ++generation;
        File file = LkdLibrary.find(app, want);
        if (file == null) {
            clip = null;
            loadedId = "";
            publish(app);
            return;
        }
        app.io.execute(() -> {
            LkdFile decoded = null;
            try {
                decoded = LkdFile.decode(read(file));
            } catch (IOException e) {
                Log.w(App.TAG, "lkd: " + e.getMessage());
            }
            LkdFile got = decoded;
            app.main.post(() -> {
                if (gen != generation) return;
                clip = got;
                loadedId = got == null ? "" : want;
                if (got != null && !hold) baseNs = System.nanoTime();
                publish(app);
            });
        });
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
        if (top != null) top.show(clip, span ? LkdLayer.Crop.SPAN_TOP : LkdLayer.Crop.COVER, dim);
        if (bottom != null) bottom.show(span ? clip : null, LkdLayer.Crop.SPAN_BOTTOM, dim);
        boolean on = clip != null;
        MainActivity m = app.top;
        if (m != null) m.pioneer(on);
        BottomActivity b = app.bottom;
        if (b != null) b.pioneer(on && span);
        sync();
    }

    private static void sync() {
        App app = App.I;
        boolean screen = app != null && screenOn(app);
        boolean covered = app == null || !app.topVisible || app.gameTop || app.appTop || app.topAway;
        boolean run = clip != null && topStarted && screen && !covered;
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
        ticking = true;
        int fps = fpsCap <= 30 ? 30 : 60;
        app.main.postDelayed(tick, 1000L / fps);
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
