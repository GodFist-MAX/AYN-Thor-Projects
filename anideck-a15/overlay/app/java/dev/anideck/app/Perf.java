package dev.anideck.app;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.FrameMetrics;
import android.view.Window;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

/**
 * Measures this run of AniDeck for the test report: start-up, frame times, memory and heat, with the episodes played
 * from {@link PlayLog}. It looks once a minute, only while AniDeck is in front, on a background thread, and keeps the
 * last runs in one small file in the app's own storage. {@link Report} turns that into text.
 */
final class Perf implements Application.ActivityLifecycleCallbacks, Window.OnFrameMetricsAvailableListener {
    private static final int RUNS_KEPT = 10, PLAYS_KEPT = 10, STOPS_KEPT = 10;
    private static final long EVERY_MS = 60_000, FIRST_LOOK_MS = 5_000;
    private static Perf instance;

    final PlayLog plays;
    /** An episode is on screen, so frames count for the player instead of the pages. */
    volatile boolean playing;

    private final App app;
    private final File file;
    private final Handler main = new Handler(Looper.getMainLooper()), bg;
    private final Runnable look = this::look;
    /** When Android was asked to start the app, and whether that was to open it (not a background check for episodes). */
    private final long asked = Process.getStartRequestedUptimeMillis();
    private boolean opened;
    private volatile String unmeasured;
    private volatile long first, page;
    private long frontSince;
    private boolean crashedLastTime;

    // The rest belongs to the bg thread.
    private JSONObject saved = new JSONObject();
    private final JSONObject run = App.obj("at", System.currentTimeMillis());
    private final Frames pageFrames = new Frames(), playerFrames = new Frames();
    private int busy;
    private long busyMs, busyMax, front;
    private int checks, low, thermalMax;
    private float headroomMax;

    /** Frame times in steps of 1 ms, so the percentiles don't need a list of every frame. */
    private static final class Frames {
        private final int[] ms = new int[1001];
        private int n, late, frozen;

        void add(long took, long allowed) {
            int t = (int) Math.min(ms.length - 1, took / 1_000_000);
            ms[t]++;
            n++;
            if (took > allowed) late++;
            if (t >= 700) frozen++;
        }

        private int within(double share) {
            long want = (long) Math.ceil(n * share), seen = 0;
            for (int i = 0; i < ms.length; i++) if ((seen += ms[i]) >= want) return i + 1;
            return ms.length;
        }

        JSONObject json() {
            return App.obj("n", n, "p50", within(.5), "p95", within(.95), "p99", within(.99), "late", late, "frozen", frozen);
        }
    }

    static void start(App app) {
        instance = new Perf(app);
        app.registerActivityLifecycleCallbacks(instance);
    }

    static Perf get() {
        return instance;
    }

    private Perf(App a) {
        app = a;
        file = new File(a.getFilesDir(), "test-report.json");
        plays = new PlayLog(a);
        HandlerThread t = new HandlerThread("test-report", Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        bg = new Handler(t.getLooper());
        ActivityManager.RunningAppProcessInfo me = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(me);
        opened = me.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        if (!opened) unmeasured = "AniDeck was already running in the background";
        bg.post(() -> {
            load();
            App.put(run, "v", app.versionName());
            App.put(run, "temp0", Report.batteryTemp(app));
            app.getSystemService(PowerManager.class).addThermalStatusListener(bg::post, s -> thermalMax = Math.max(thermalMax, s));
            Stops.trim(app, STOPS_KEPT);
            boolean crashed = Stops.crashedSince(app, saved.optLong("noted"));
            App.put(saved, "noted", System.currentTimeMillis());
            main.post(() -> crashedLastTime = crashed);
        });
    }

    // ---- start-up and frames ----

    @Override public void onActivityCreated(Activity a, Bundle b) {
        if (a instanceof MainActivity || !opened || first > 0) return;
        // The report's own shortcut started AniDeck, so the pages' start later on isn't the app's.
        opened = false;
        unmeasured = "the test report was opened first";
    }

    @Override public void onActivityPostCreated(Activity a, Bundle b) {
        if (!(a instanceof MainActivity)) return;
        a.getWindow().addOnFrameMetricsAvailableListener(this, bg);
        if (!opened || first > 0) return;
        a.getWindow().getDecorView().getViewTreeObserver().registerFrameCommitCallback(() -> {
            if (first == 0) first = SystemClock.uptimeMillis() - asked;
        });
    }

    /** The app's page has loaded; it counts as open once it's drawn. */
    void pageLoaded(MainActivity a, WebView web) {
        web.postVisualStateCallback(0, new WebView.VisualStateCallback() {
            @Override public void onComplete(long id) {
                if (opened && page == 0) page = SystemClock.uptimeMillis() - asked;
                if (crashedLastTime) a.showToast("It crashed last time. See Settings › Test report");
                crashedLastTime = false;
                look();
            }
        });
    }

    @Override public void onFrameMetricsAvailable(Window w, FrameMetrics m, int missed) {
        if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1) return;
        (playing ? playerFrames : pageFrames).add(m.getMetric(FrameMetrics.TOTAL_DURATION), m.getMetric(FrameMetrics.DEADLINE));
    }

    /** From the page: stretches over 50 ms in which its script or layout kept it from answering. */
    void pageBusy(int n, double ms, double longest) {
        bg.post(() -> {
            busy += n;
            busyMs += Math.round(ms);
            busyMax = Math.max(busyMax, Math.round(longest));
        });
    }

    // ---- once a minute in front ----

    @Override public void onActivityStarted(Activity a) {
        if (!(a instanceof MainActivity)) return;
        frontSince = SystemClock.uptimeMillis();
        main.removeCallbacks(look);
        main.postDelayed(look, FIRST_LOOK_MS);
    }

    @Override public void onActivityStopped(Activity a) {
        if (!(a instanceof MainActivity)) return;
        look();
        main.removeCallbacks(look);
        frontSince = 0;
    }

    private void look() {
        look(null);
    }

    private void look(Runnable then) {
        long now = SystemClock.uptimeMillis(), more = frontSince > 0 ? now - frontSince : 0;
        if (frontSince > 0) frontSince = now;
        JSONObject episode = plays.snapshot();
        bg.post(() -> {
            front += more;
            measure();
            if (episode != null) keep("plays", episode, PLAYS_KEPT);
            keep("runs", run, RUNS_KEPT);
            save();
            if (then != null) then.run();
        });
        main.removeCallbacks(look);
        if (frontSince > 0) main.postDelayed(look, EVERY_MS);
    }

    private void measure() {
        App.put(run, "front", front);
        if (first > 0) App.put(run, "first", first);
        else if (unmeasured != null) App.put(run, "unmeasured", unmeasured);
        if (page > 0) App.put(run, "page", page);
        App.put(run, "pages", pageFrames.json());
        App.put(run, "player", playerFrames.json());
        App.put(run, "busy", busy);
        App.put(run, "busyMs", busyMs);
        App.put(run, "busyMax", busyMax);

        Runtime r = Runtime.getRuntime();
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        app.getSystemService(ActivityManager.class).getMemoryInfo(m);
        checks++;
        if (m.lowMemory) low++;
        App.put(run, "rss", processMb("VmRSS:"));
        App.put(run, "rssMax", processMb("VmHWM:"));
        App.put(run, "heap", (r.totalMemory() - r.freeMemory()) >> 20);
        App.put(run, "heapMax", r.maxMemory() >> 20);
        App.put(run, "free", m.availMem >> 20);
        App.put(run, "freeMin", Math.min(run.optLong("freeMin", Long.MAX_VALUE), m.availMem >> 20));
        App.put(run, "checks", checks);
        App.put(run, "low", low);

        PowerManager pm = app.getSystemService(PowerManager.class);
        float temp = Report.batteryTemp(app), head = pm.getThermalHeadroom(0);
        thermalMax = Math.max(thermalMax, pm.getCurrentThermalStatus());
        if (!Float.isNaN(head)) headroomMax = Math.max(headroomMax, head);
        App.put(run, "temp", temp);
        App.put(run, "tempMax", Math.max(run.optDouble("tempMax", 0), temp));
        App.put(run, "thermalMax", thermalMax);
        App.put(run, "headroom", headroomMax);
    }

    /** A line of /proc/self/status, in MB: what this process holds in memory now (VmRSS) or held at most (VmHWM). */
    private static long processMb(String line) {
        try {
            for (String s : Files.readAllLines(new File("/proc/self/status").toPath())) {
                if (s.startsWith(line)) return Long.parseLong(s.replaceAll("\\D", "")) >> 10;
            }
        } catch (IOException | NumberFormatException ignored) {
        }
        return 0;
    }

    // ---- what else happened ----

    void played(JSONObject episode) {
        bg.post(() -> {
            keep("plays", episode, PLAYS_KEPT);
            save();
        });
    }

    /** A page's process stopped while AniDeck went on. */
    void pageGone(String what, boolean crashed) {
        note(what + (crashed ? " crashed and was loaded again" : " was closed by Android to free memory and loaded again"));
    }

    void note(String text) {
        JSONObject o = App.obj("at", System.currentTimeMillis(), "text", text);
        bg.post(() -> {
            keep("notes", o, STOPS_KEPT);
            save();
        });
    }

    // ---- the file ----

    private void load() {
        try {
            saved = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            saved = new JSONObject();
        }
    }

    private void save() {
        File part = new File(file.getPath() + ".part");
        try {
            Files.write(part.toPath(), saved.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.w(App.TAG, "couldn't save the test report: " + e);
        }
    }

    /** Puts o in a list, newest first, in place of the entry from the same moment. */
    private void keep(String list, JSONObject o, int max) {
        JSONArray old = saved.optJSONArray(list), now = new JSONArray().put(o);
        for (int i = 0; old != null && i < old.length() && now.length() < max; i++) {
            JSONObject x = old.optJSONObject(i);
            if (x != null && x.optLong("at") != o.optLong("at")) now.put(x);
        }
        App.put(saved, list, now);
    }

    // ---- for the report screen; the answer comes on the main thread ----

    void report(Consumer<Report> done) {
        look(() -> {
            Report r = new Report(app, saved);
            main.post(() -> done.accept(r));
        });
    }

    /** Forgets what was measured and hides the crashes so far. */
    void clear(Runnable done) {
        bg.post(() -> {
            saved = App.obj("since", System.currentTimeMillis(), "noted", System.currentTimeMillis());
            Stops.trim(app, 0);
            save();
            main.post(done);
        });
    }

    @Override public void onActivityResumed(Activity a) {
    }

    @Override public void onActivityPaused(Activity a) {
    }

    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {
    }

    @Override public void onActivityDestroyed(Activity a) {
    }
}
