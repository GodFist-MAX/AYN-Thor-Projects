package dev.thor.livewallpaper;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.SurfaceHolder;

import dev.thor.lkd.Fit;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One engine per display. On the Thor the top panel is display 0 (1920×1080) and the bottom
 * panel is display 4 (1240×1080). Each engine pauses from {@code onVisibilityChanged(false)}
 * and when its surface is destroyed. It does not look at window focus.
 */
public class ThorWallpaperService extends WallpaperService {
    public static final String TAG = "ThorWallpaper";
    public static final String NO_DISPLAY_4 =
            "No wallpaper engine for display 4 (bottom screen, 1240x1080). "
                    + "Android did not create one, so the bottom screen will not show this wallpaper. "
                    + "Manual check: adb logcat -s ThorWallpaper ; adb shell dumpsys wallpaper ; adb shell dumpsys display";

    private static final Set<Integer> SEEN = ConcurrentHashMap.newKeySet();
    private static volatile boolean armed;
    /** Main thread only, like every engine callback. */
    private static final Set<PanelEngine> RUNNING = new HashSet<>();
    private static Runnable watcher;

    @Override
    public Engine onCreateEngine() {
        return new PanelEngine();
    }

    /**
     * The displays this app is the wallpaper on right now, without Android's own preview.
     * Android 13 does not tell ordinary apps what the wallpaper is, so the engines keep count.
     */
    static Set<Integer> displays() {
        Set<Integer> out = new HashSet<>();
        for (PanelEngine engine : RUNNING) out.add(engine.displayId);
        return out;
    }

    /** Runs {@code change} on the main thread after {@link #displays} changed. Null stops it. */
    static void watch(Runnable change) {
        watcher = change;
    }

    private static void noteDisplay(int displayId) {
        boolean added = SEEN.add(displayId);
        Log.i(TAG, "wallpaper engine created for display " + displayId);
        if (displayId == Assignments.DISPLAY_BOTTOM) {
            Log.i(TAG, "display 4 engine is up (bottom 1240x1080)");
        }
        if (!armed) {
            armed = true;
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (!SEEN.contains(Assignments.DISPLAY_BOTTOM)) Log.e(TAG, NO_DISPLAY_4);
            }, 15_000);
        }
        if (added && displayId != Assignments.DISPLAY_TOP && displayId != Assignments.DISPLAY_BOTTOM) {
            Log.w(TAG, "display " + displayId + " is not 0 or 4");
        }
    }

    private final class PanelEngine extends Engine {
        private final Playback playback = new Playback();
        private final Handler main = new Handler(Looper.getMainLooper());
        private final SharedPreferences prefs = getSharedPreferences(Assignments.PREFS, MODE_PRIVATE);
        private final SharedPreferences.OnSharedPreferenceChangeListener listener =
                (shared, key) -> main.post(this::reload);
        private int displayId = -1;
        private boolean visible;

        PanelEngine() {
            prefs.registerOnSharedPreferenceChangeListener(listener);
        }

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            setTouchEventsEnabled(false);
            setOffsetNotificationsEnabled(false);
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            ensureDisplay();
            Log.i(TAG, "display " + displayId + " surface " + width + "x" + height);
            playback.attach(holder.getSurface(), width, height);
            reload();
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            ensureDisplay();
            this.visible = visible;
            Log.i(TAG, "display " + displayId + " visible=" + visible);
            if (visible) playback.resume();
            else playback.pause();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            ensureDisplay();
            Log.i(TAG, "display " + displayId + " surface destroyed");
            playback.detach();
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onDestroy() {
            prefs.unregisterOnSharedPreferenceChangeListener(listener);
            playback.release();
            if (RUNNING.remove(this)) tellWatcher();
            super.onDestroy();
        }

        private void ensureDisplay() {
            if (displayId >= 0) return;
            try {
                if (getDisplayContext() == null || getDisplayContext().getDisplay() == null) {
                    displayId = Assignments.DISPLAY_TOP;
                    Log.e(TAG, "wallpaper engine has no display context; assuming display 0. " + NO_DISPLAY_4);
                } else {
                    displayId = getDisplayContext().getDisplay().getDisplayId();
                }
            } catch (RuntimeException e) {
                displayId = Assignments.DISPLAY_TOP;
                Log.e(TAG, "wallpaper engine display id failed; assuming display 0. " + e.getMessage());
            }
            noteDisplay(displayId);
            if (!isPreview() && RUNNING.add(this)) tellWatcher();
        }

        private void tellWatcher() {
            if (watcher != null) main.post(watcher);
        }

        private void reload() {
            ensureDisplay();
            if (displayId != Assignments.DISPLAY_TOP && displayId != Assignments.DISPLAY_BOTTOM) {
                Log.w(TAG, "display " + displayId + " is not 0 or 4; mirroring display 0 unless span is on");
            }
            Assignments.State state = Assignments.read(prefs);
            boolean span = state.span();
            String id = span ? state.spanId : (displayId == Assignments.DISPLAY_BOTTOM ? state.bottomId : state.topId);
            if (id == null || id.isEmpty()) {
                playback.clear();
                return;
            }
            Library.Item item = Library.find(ThorWallpaperService.this, id);
            if (item == null) {
                Log.w(TAG, "missing wallpaper " + id + " for display " + displayId);
                playback.clear();
                return;
            }
            int fps = item.kind == Library.Kind.LKD ? state.lkdFps : state.otherFps;
            Fit.Crop crop = Fit.Crop.forDisplay(span, displayId);
            Log.i(TAG, "display " + displayId + " play " + item.title + " " + item.kind
                    + " " + item.width + "x" + item.height + " fps " + fps + " " + crop);
            playback.play(item, crop, fps);
        }
    }
}
