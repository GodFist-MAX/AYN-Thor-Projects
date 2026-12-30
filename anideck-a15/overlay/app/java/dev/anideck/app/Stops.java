package dev.anideck.app;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Crashes and the other times AniDeck ended without being asked to. Android remembers when and why; what it doesn't
 * keep, where in the code a crash happened, is written down here as it happens. Only the names of classes and lines are
 * kept, since an error's message can hold a show's name or an address.
 */
final class Stops {
    static final class Stop {
        final long at;
        final String text;

        Stop(long at, String text) {
            this.at = at;
            this.text = text;
        }
    }

    private static final int EXITS_READ = 16;
    /** ApplicationExitInfo.REASON_MEMORY_LIMITER, new in Android 17. Its first version says so in the description. */
    private static final int REASON_MEMORY_LIMITER = 17;
    private static final String[] KNOWN = {"dev.anideck.", "android.", "androidx.", "com.android.", "com.google.", "com.samsung.",
            "com.mediatek.", "java.", "javax.", "jdk.", "sun.", "libcore.", "dalvik.", "kotlin.", "kotlinx.", "okhttp3.", "okio.", "org.json.",
            "org.jsoup.", "org.chromium.", "WV.", "app.cash.quickjs.", "eu.kanade.tachiyomi.animesource.", "eu.kanade.tachiyomi.network."};

    private Stops() {
    }

    /** Writes down every crash before Android ends the app, as it would without this. */
    static void watch(Context c) {
        File dir = dir(c);
        Thread.UncaughtExceptionHandler android = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                dir.mkdirs();
                String where = Looper.getMainLooper().getThread() == t ? "On the main thread" : "On a background thread";
                Files.write(new File(dir, System.currentTimeMillis() + ".txt").toPath(), (where + "\n" + stack(e)).getBytes(StandardCharsets.UTF_8));
            } catch (Throwable x) {
                Log.w(App.TAG, "couldn't write the crash down: " + x);
            }
            if (android != null) android.uncaughtException(t, e);
        });
    }

    private static File dir(Context c) {
        return new File(c.getFilesDir(), "crashes");
    }

    private static String stack(Throwable e) {
        StringBuilder b = new StringBuilder();
        int depth = 0;
        for (Throwable t = e; t != null && depth < 4; t = t.getCause(), depth++) {
            b.append(depth == 0 ? "" : "caused by ").append(known(t.getClass().getName()) ? t.getClass().getName() : "an extension's error").append('\n');
            int lines = 0, max = depth == 0 ? 12 : 6;
            boolean hidden = false;
            for (StackTraceElement s : t.getStackTrace()) {
                if (lines == max) break;
                boolean own = known(s.getClassName());
                if (!own && hidden) continue;
                hidden = !own;
                b.append("  at ").append(own ? s.toString() : "an extension's code").append('\n');
                lines++;
            }
        }
        return b.toString().trim();
    }

    /** The app's, a library's or the system's own class. The rest is an installed extension's, whose name says which site it's for. */
    private static boolean known(String cls) {
        for (String k : KNOWN) if (cls.startsWith(k)) return true;
        return false;
    }

    static boolean crashedSince(Context c, long since) {
        for (ApplicationExitInfo x : exits(c)) {
            int r = x.getReason();
            if (x.getTimestamp() > since && (r == ApplicationExitInfo.REASON_CRASH || r == ApplicationExitInfo.REASON_CRASH_NATIVE
                    || r == ApplicationExitInfo.REASON_ANR)) return true;
        }
        return false;
    }

    /** What went wrong since a moment, newest first: Android's record of how AniDeck ended, with the notes AniDeck took itself. */
    static List<Stop> list(Context c, long since, JSONArray notes) {
        List<Stop> out = new ArrayList<>();
        File[] files = files(c);
        List<ApplicationExitInfo> exits = exits(c);
        for (ApplicationExitInfo x : exits) {
            String why = x.getTimestamp() > since ? why(x) : null;
            ApplicationExitInfo twin = twin(exits, x);
            if (why == null || recordOnly(x) && twin != null) continue;
            boolean used = x.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
            StringBuilder b = new StringBuilder(why);
            if (!recordOnly(x)) b.append(used ? ", while in use" : ", in the background after you left it");
            if (x.getRss() > 0) b.append(". AniDeck held ").append(x.getRss() >> 10).append(" MB");
            String more = x.getReason() == ApplicationExitInfo.REASON_CRASH ? written(files, x.getTimestamp())
                    : x.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE ? nativeThread(twin == null ? x : twin)
                    : x.getReason() == ApplicationExitInfo.REASON_ANR ? mainThread(x) : "";
            if (!more.isEmpty()) b.append('\n').append(more);
            out.add(new Stop(x.getTimestamp(), b.toString()));
        }
        for (int i = 0; notes != null && i < notes.length(); i++) {
            JSONObject n = notes.optJSONObject(i);
            if (n != null) out.add(new Stop(n.optLong("at"), App.str(n, "text")));
        }
        out.sort((p, q) -> Long.compare(q.at, p.at));
        return out;
    }

    private static List<ApplicationExitInfo> exits(Context c) {
        List<ApplicationExitInfo> out = new ArrayList<>();
        for (ApplicationExitInfo x : c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, EXITS_READ)) {
            // Not the web pages' own processes: WebView says when one of those stops.
            if (c.getPackageName().equals(x.getProcessName())) out.add(x);
        }
        return out;
    }

    /** Android lists a crash in native code twice when writing its record took over 10 seconds: how it ended, and the record alone. */
    private static ApplicationExitInfo twin(List<ApplicationExitInfo> exits, ApplicationExitInfo x) {
        for (ApplicationExitInfo y : exits) {
            if (y.getPid() == x.getPid() && y.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE && x.getReason() == y.getReason()
                    && recordOnly(x) != recordOnly(y) && Math.abs(x.getTimestamp() - y.getTimestamp()) < 600_000) return y;
        }
        return null;
    }

    /** Without the signal, and without saying whether AniDeck was in use. */
    private static boolean recordOnly(ApplicationExitInfo x) {
        return x.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE && x.getStatus() == 0;
    }

    /** Null for an end that was asked for: swiped away, updated or stopped in Settings. */
    private static String why(ApplicationExitInfo x) {
        String said = x.getDescription() == null ? "" : x.getDescription();
        switch (x.getReason()) {
            case ApplicationExitInfo.REASON_CRASH: return "Crash";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "Crash in native code" + (recordOnly(x) ? "" : ", signal " + x.getStatus());
            case ApplicationExitInfo.REASON_ANR: return "Stopped answering";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "Closed by Android to free memory";
            case ApplicationExitInfo.REASON_FREEZER: return "Closed by Android while it was paused";
            case ApplicationExitInfo.REASON_SIGNALED: return "Ended by signal " + x.getStatus();
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "Closed by Android for using too much";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "Couldn't start";
            case REASON_MEMORY_LIMITER: return "Closed by Android's memory limit";
            case ApplicationExitInfo.REASON_OTHER:
                return said.contains("MemoryLimiter") ? "Closed by Android's memory limit" : "Closed by Android (" + said + ")";
            default: return null;
        }
    }

    // ---- where it happened ----

    private static File[] files(Context c) {
        File[] f = dir(c).listFiles((d, name) -> name.endsWith(".txt"));
        return f == null ? new File[0] : f;
    }

    private static long time(File f) {
        try {
            return Long.parseLong(f.getName().replace(".txt", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** What was written down as Android recorded this crash, a moment earlier. */
    private static String written(File[] files, long at) {
        for (File f : files) {
            if (time(f) > at + 1_000 || time(f) < at - 15_000) continue;
            try {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        }
        return "";
    }

    /** From the threads Android writes down when an app stops answering: what the main one was doing. */
    private static String mainThread(ApplicationExitInfo x) {
        StringBuilder b = new StringBuilder();
        try (InputStream in = x.getTraceInputStream()) {
            if (in == null) return "";
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            int lines = -1;
            for (String s; (s = r.readLine()) != null && lines < 10; ) {
                if (s.startsWith("\"main\"")) lines = 0;
                else if (lines >= 0 && s.isEmpty()) break;
                String at = s.trim();
                if (lines < 0 || !at.startsWith("at ")) continue;
                b.append(lines++ == 0 ? "On the main thread\n  " : "\n  ").append(known(at.substring(3)) ? at : "at an extension's code");
            }
        } catch (IOException e) {
            return "";
        }
        return b.toString();
    }

    /**
     * From Android's own record of a crash in native code: the libraries and functions it was in. That record is a
     * protocol buffer (tombstone.proto). It also holds messages, memory and open files, which stay out.
     */
    private static String nativeThread(ApplicationExitInfo x) {
        StringBuilder b = new StringBuilder();
        try (InputStream in = x.getTraceInputStream()) {
            if (in == null) return "";
            ByteBuffer all = ByteBuffer.wrap(in.readAllBytes());
            long crashed = number(all, 6);
            b.append(crashed == number(all, 5) ? "On the main thread" : "On a background thread");
            for (ByteBuffer entry : parts(all, 16)) {
                if (number(entry, 1) != crashed) continue;
                List<ByteBuffer> calls = parts(parts(entry, 2).get(0), 4);
                for (ByteBuffer c : calls.subList(0, Math.min(12, calls.size()))) b.append("\n  at ").append(call(words(c, 6), words(c, 4)));
            }
        } catch (IOException | RuntimeException e) {
            Log.w(App.TAG, "couldn't read the crash record: " + e);
        }
        return b.toString();
    }

    /** A library or the system with the function, or a class and method unless it's an extension's. */
    private static String call(String file, String function) {
        String name = file.replaceAll(".*[/!]", ""), f = function.replaceAll("\\(.*", "");
        if (name.endsWith(".so") || file.startsWith("/system") || file.startsWith("/apex/")) return f.isEmpty() ? name : name + ", " + f;
        return f.isEmpty() ? "code without a name" : known(f) || !f.contains(".") ? f : "an extension's code";
    }

    /** The parts of a protocol buffer message that have this field number. */
    private static List<ByteBuffer> parts(ByteBuffer message, int field) {
        List<ByteBuffer> out = new ArrayList<>();
        for (ByteBuffer m = message.duplicate(); m.hasRemaining(); ) {
            long key = varint(m);
            int type = (int) key & 7, size = type == 2 ? (int) varint(m) : type == 1 ? 8 : 4, from = m.position();
            if (type == 0) varint(m);
            else m.position(from + size);
            if (key >>> 3 == field) out.add(m.duplicate().flip().position(from));
        }
        return out;
    }

    private static long number(ByteBuffer message, int field) {
        List<ByteBuffer> p = parts(message, field);
        return p.isEmpty() ? 0 : varint(p.get(0));
    }

    private static String words(ByteBuffer message, int field) {
        List<ByteBuffer> p = parts(message, field);
        return p.isEmpty() ? "" : StandardCharsets.UTF_8.decode(p.get(0)).toString();
    }

    private static long varint(ByteBuffer b) {
        long v = 0;
        for (int shift = 0; ; shift += 7) {
            byte x = b.get();
            v |= (long) (x & 127) << shift;
            if (x >= 0) return v;
        }
    }

    /** Keeps the newest files, as many as are asked for. */
    static void trim(Context c, int keep) {
        File[] f = files(c);
        Arrays.sort(f, (p, q) -> Long.compare(time(q), time(p)));
        for (int i = keep; i < f.length; i++) f[i].delete();
    }
}
