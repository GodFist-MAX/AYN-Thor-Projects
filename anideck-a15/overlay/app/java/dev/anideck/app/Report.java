package dev.anideck.app;

import android.app.ActivityManager;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.view.Display;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The test report: what {@link Perf}, {@link PlayLog} and {@link Stops} noted, with the phone and its versions, as
 * titled groups of lines for the screen and as plain text to share. Nothing in it says who uses AniDeck or what they watch.
 */
final class Report {
    static final class Part {
        final String title, note;
        final List<String[]> lines = new ArrayList<>();

        Part(String title, String note) {
            this.title = title;
            this.note = note;
        }

        Part line(String label, String text) {
            if (text != null && !text.isEmpty()) lines.add(new String[] {label, text});
            return this;
        }
    }

    private static final String[] HEAT = {"none", "light", "moderate", "severe", "critical", "emergency", "shutdown"};
    private static final String[][] CODECS = {{"video/avc", "H.264"}, {"video/hevc", "HEVC"}, {"video/x-vnd.on2.vp9", "VP9"}, {"video/av01", "AV1"}};

    final List<Part> parts = new ArrayList<>();
    private final Context c;
    private final long made = System.currentTimeMillis();

    /** saved: Perf's file, with this run first. */
    Report(Context app, JSONObject saved) {
        c = app;
        JSONArray runs = saved.optJSONArray("runs"), plays = saved.optJSONArray("plays");
        parts.add(phone());
        if (runs != null) parts.add(run(runs.optJSONObject(0)));
        parts.add(episodes(plays));
        parts.add(stops(Stops.list(c, saved.optLong("since"), saved.optJSONArray("notes"))));
        if (runs != null && runs.length() > 1) parts.add(before(runs));
    }

    String text() {
        StringBuilder b = new StringBuilder("AniDeck A15 Test: test report\n").append(when(made)).append('\n');
        for (Part p : parts) {
            b.append('\n').append(p.title.toUpperCase(Locale.ROOT)).append('\n');
            for (String[] l : p.lines) b.append(l[0]).append(": ").append(l[1]).append('\n');
        }
        return b.toString();
    }

    // ---- the parts ----

    private Part phone() {
        PackageInfo web = WebView.getCurrentWebViewPackage();
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(m);
        return new Part("Phone and versions", null)
                .line("Model", Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.DEVICE + ")")
                .line("Android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")" + oneUi() + ", security patch " + Build.VERSION.SECURITY_PATCH)
                .line("System build", Build.DISPLAY)
                .line("WebView", web == null ? "none" : web.versionName + " (" + web.packageName + ")")
                .line("AniDeck", "A15 Test " + App.I.versionName() + " (" + versionCode() + ")")
                .line("Chip", chip() + ", " + Runtime.getRuntime().availableProcessors() + " cores")
                .line("System type", String.join(", ", Build.SUPPORTED_ABIS) + "; AniDeck runs in " + (Process.is64Bit() ? "64" : "32") + "-bit")
                .line("Memory", gb(m.totalMem >> 20) + " GB usable")
                .line("Screen", screen())
                .line("Video decoders", decoders())
                .line("Power", power());
    }

    private Part run(JSONObject r) {
        Part p = new Part("This run", "A frame is late when it misses the time Android gives it, and frozen from 700 ms. "
                + "Video frames are under Episodes. AniDeck's memory is the app itself; Android runs its web pages in a process of their own.");
        if (r == null) return p;
        long checks = r.optLong("checks"), low = r.optLong("low");
        return p.line("Started", when(r.optLong("at")) + ", " + span(r.optLong("front")) + " in front")
                .line("Start-up", start(r))
                .line("Frames, pages", frames(r.optJSONObject("pages")))
                .line("Frames, player", frames(r.optJSONObject("player")))
                .line("Pages busy", r.optInt("busy") == 0 ? "never over 50 ms" : times(r.optInt("busy")) + " over 50 ms, "
                        + secs(r.optLong("busyMs")) + " together, longest " + r.optLong("busyMax") + " ms")
                .line("AniDeck's memory", r.optLong("rss") + " MB, at most " + r.optLong("rssMax") + " MB. Java heap "
                        + r.optLong("heap") + " of " + r.optLong("heapMax") + " MB")
                .line("Phone's memory", gb(r.optLong("free")) + " GB free, at least " + gb(r.optLong("freeMin")) + " GB. "
                        + (low == 0 ? "Never short" : "Short in " + low + " of " + checks + " checks"))
                .line("Heat", heat(r));
    }

    private static Part episodes(JSONArray plays) {
        Part p = new Part("Episodes", null);
        for (int i = 0; plays != null && i < plays.length(); i++) p.line(when(plays.optJSONObject(i).optLong("at")), episode(plays.optJSONObject(i)));
        if (p.lines.isEmpty()) p.line("Played", "none yet");
        return p;
    }

    private static String episode(JSONObject e) {
        StringBuilder b = new StringBuilder(e.optBoolean("download") ? "A download" : "Streamed over " + App.str(e, "net"));
        String video = join(e.optJSONArray("formats"), ", then "), by = decoders(e.optJSONArray("decoders"));
        if (!video.isEmpty()) b.append("\nVideo: ").append(video);
        if (!by.isEmpty()) b.append("\nDecoder: ").append(by);
        if (e.has("picture")) {
            b.append("\nPicture after ").append(secs(e.optLong("picture"))).append(": ").append(secs(e.optLong("find")))
                    .append(" to find the video, ").append(secs(e.optLong("load"))).append(" to load it");
        } else {
            b.append("\nNo picture came");
        }
        long shown = e.optLong("shown"), dropped = e.optLong("dropped");
        b.append("\nPlayed ").append(span(e.optLong("played"))).append(", dropped ").append(dropped).append(" of ").append(count(shown + dropped))
                .append(" frames").append(share(dropped, shown + dropped));
        if (e.optInt("streak") > 1) b.append(", at most ").append(e.optInt("streak")).append(" in a row");
        int stalls = e.optInt("stalls");
        b.append("\nRebuffering: ").append(stalls == 0 ? "none" : times(stalls) + ", " + secs(e.optLong("stalled")) + " together, longest " + secs(e.optLong("stallMax")));
        if (e.optInt("gaps") > 0) b.append("\nSound gaps: ").append(e.optInt("gaps"));
        b.append("\nBattery: ").append(degrees(e.optDouble("temp0"))).append(" at the start, at most ").append(degrees(e.optDouble("temp")));
        if (e.has("errors")) b.append("\nErrors: ").append(join(e.optJSONArray("errors"), "; "));
        if (e.optBoolean("soft")) b.append("\nWent on with Android's own decoder after the phone's failed");
        return b.toString();
    }

    private static Part stops(List<Stops.Stop> stops) {
        Part p = new Part("Crashes and other stops", null);
        for (Stops.Stop s : stops.subList(0, Math.min(10, stops.size()))) p.line(when(s.at), s.text);
        if (p.lines.isEmpty()) p.line("So far", "none");
        return p;
    }

    private static Part before(JSONArray runs) {
        Part p = new Part("Earlier runs", null);
        for (int i = 1; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i), f = r.optJSONObject("pages");
            long n = f == null ? 0 : f.optLong("n");
            p.line(when(r.optLong("at")), span(r.optLong("front")) + " in front with " + App.str(r, "v") + ". Start-up: " + start(r)
                    + (n == 0 ? "" : ". Late frames: " + percent(f.optLong("late"), n) + " of " + count(n)) + ". Memory at most " + r.optLong("rssMax")
                    + " MB. Battery at most " + degrees(r.optDouble("tempMax")));
        }
        return p;
    }

    // ---- the phone ----

    private long versionCode() {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private static String chip() {
        String soc = Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL;
        return soc.contains(Build.UNKNOWN) ? Build.HARDWARE : soc;
    }

    /** Samsung's own version number, which only its phones have. */
    private static String oneUi() {
        try {
            int v = Build.VERSION.class.getField("SEM_PLATFORM_INT").getInt(null) - 90000;
            return v <= 0 ? "" : ", One UI " + v / 10000 + "." + v % 10000 / 100;
        } catch (ReflectiveOperationException e) {
            return "";
        }
    }

    private String screen() {
        Display d = c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Display.Mode m = d.getMode();
        return m.getPhysicalWidth() + " × " + m.getPhysicalHeight() + ", " + c.getResources().getConfiguration().densityDpi + " dpi, "
                + Math.round(m.getRefreshRate()) + " Hz, text at " + Math.round(c.getResources().getConfiguration().fontScale * 100) + " %";
    }

    private static String decoders() {
        StringBuilder b = new StringBuilder();
        MediaCodecInfo[] all = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        for (String[] k : CODECS) {
            boolean chip = false, any = false;
            for (MediaCodecInfo i : all) {
                if (i.isEncoder()) continue;
                for (String t : i.getSupportedTypes()) {
                    if (!t.equalsIgnoreCase(k[0])) continue;
                    any = true;
                    chip |= i.isHardwareAccelerated();
                }
            }
            b.append(b.length() == 0 ? "" : ", ").append(k[1]).append(chip ? " by the chip" : any ? " by software" : " missing");
        }
        return b.toString();
    }

    private String power() {
        PowerManager pm = c.getSystemService(PowerManager.class);
        Intent b = battery(c);
        int level = b == null ? -1 : b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        boolean plugged = b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        String limits = c.getSystemService(ActivityManager.class).isBackgroundRestricted() ? "restricted"
                : pm.isIgnoringBatteryOptimizations(c.getPackageName()) ? "unrestricted" : "optimized";
        return (level < 0 ? "" : "battery at " + level + " %, ") + (plugged ? "charging" : "not charging") + ", power saving " + (pm.isPowerSaveMode() ? "on" : "off")
                + ". Background use " + limits + ", " + standby();
    }

    /** How often Android thinks AniDeck is used, which decides how much it may do in the background. */
    private String standby() {
        int b = c.getSystemService(UsageStatsManager.class).getAppStandbyBucket();
        return "standby group " + (b <= UsageStatsManager.STANDBY_BUCKET_ACTIVE ? "active" : b <= UsageStatsManager.STANDBY_BUCKET_WORKING_SET ? "working set"
                : b <= UsageStatsManager.STANDBY_BUCKET_FREQUENT ? "frequent" : b <= UsageStatsManager.STANDBY_BUCKET_RARE ? "rare" : "restricted");
    }

    private static Intent battery(Context c) {
        return c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    /** The battery's temperature in °C, the one every phone lets an app read. */
    static float batteryTemp(Context c) {
        Intent b = battery(c);
        return b == null ? 0 : b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
    }

    // ---- words and numbers ----

    private static String start(JSONObject r) {
        if (!r.has("first")) return "not measured" + (r.has("unmeasured") ? ", " + App.str(r, "unmeasured") : "");
        return secs(r.optLong("first")) + " to the first frame" + (r.has("page") ? ", " + secs(r.optLong("page")) + " to the home page" : "");
    }

    private static String frames(JSONObject f) {
        long n = f == null ? 0 : f.optLong("n");
        if (n == 0) return "none yet";
        return count(n) + ": " + took(f.optInt("p50"), f.optInt("p95"), f.optInt("p99")) + ". "
                + count(f.optLong("late")) + " late" + share(f.optLong("late"), n) + ", " + f.optLong("frozen") + " frozen";
    }

    /** Frame times are only counted up to a second, so past that the share is known and the time isn't. */
    private static String took(int p50, int p95, int p99) {
        if (p50 > 1000) return "over half took more than 1 s";
        String half = "half within " + p50 + " ms, ";
        if (p95 > 1000) return half + "over 5 % took more than 1 s";
        return half + "95 % within " + p95 + " ms, " + (p99 > 1000 ? "over 1 % took more than 1 s" : "99 % within " + p99 + " ms");
    }

    private static String heat(JSONObject r) {
        int most = r.optInt("thermalMax");
        double head = r.optDouble("headroom", 0);
        return "battery " + degrees(r.optDouble("temp0")) + " at the start, " + degrees(r.optDouble("temp")) + " now, at most " + degrees(r.optDouble("tempMax"))
                + ". Android's heat level at most \"" + HEAT[Math.max(0, Math.min(most, HEAT.length - 1))] + "\""
                + (head > 0 ? String.format(Locale.ROOT, ", %.0f %% of the way to slowing down", head * 100) : "");
    }

    private static String decoders(JSONArray names) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; names != null && i < names.length(); i++) {
            String n = names.optString(i);
            b.append(i == 0 ? "" : ", then ").append(n).append(onChip(n) ? " (the phone's chip)" : " (software)");
        }
        return b.toString();
    }

    private static boolean onChip(String decoder) {
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) if (i.getName().equals(decoder)) return i.isHardwareAccelerated();
        return false;
    }

    private static String join(JSONArray a, String with) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; a != null && i < a.length(); i++) b.append(i == 0 ? "" : with).append(a.optString(i));
        return b.toString();
    }

    private static String when(long at) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(at));
    }

    private static String secs(long ms) {
        return String.format(Locale.ROOT, "%.1f s", ms / 1000.0);
    }

    private static String span(long ms) {
        long s = Math.round(ms / 1000.0);
        return s >= 3600 ? s / 3600 + " h " + s / 60 % 60 + " min" : s >= 60 ? s / 60 + " min " + s % 60 + " s" : s + " s";
    }

    private static String times(int n) {
        return n == 1 ? "once" : n + " times";
    }

    private static String count(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private static String share(long part, long all) {
        return all <= 0 ? "" : " (" + percent(part, all) + ")";
    }

    private static String percent(long part, long all) {
        return String.format(Locale.ROOT, "%.1f %%", 100.0 * part / all);
    }

    private static String degrees(double t) {
        return Double.isNaN(t) ? "?" : String.format(Locale.ROOT, "%.1f °C", t);
    }

    private static String gb(long mb) {
        return String.format(Locale.ROOT, "%.1f", mb / 1024.0);
    }
}
