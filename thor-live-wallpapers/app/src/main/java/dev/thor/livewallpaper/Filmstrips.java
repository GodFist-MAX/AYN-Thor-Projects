package dev.thor.livewallpaper;

import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Decodes {@link Filmstrip}s on one background thread and keeps the recent ones.
 * Only what the gallery asked for last is decoded, so scrolling past a wallpaper skips it.
 */
public final class Filmstrips {
    private static final String TAG = "ThorWallpaper";
    private static final int MAX_BYTES = 96 * 1024 * 1024;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "thor-filmstrips");
        thread.setDaemon(true);
        return thread;
    });
    private final Runnable onReady;

    // Guarded by this.
    private final LinkedHashMap<String, Filmstrip> ready = new LinkedHashMap<>(16, 0.75f, true);
    private final Set<String> broken = new HashSet<>();
    private List<Library.Item> wanted = List.of();
    private boolean working;
    private boolean released;
    private int bytes;

    /** @param onReady runs on the main thread after a strip was decoded or found unreadable */
    public Filmstrips(Runnable onReady) {
        this.onReady = onReady;
    }

    /** The strip if it is decoded. Ask for it with {@link #want}. */
    public synchronized Filmstrip get(Library.Item item) {
        return item == null ? null : ready.get(item.id);
    }

    public synchronized boolean broken(Library.Item item) {
        return item != null && broken.contains(item.id);
    }

    /** Replaces the list of strips worth decoding. The first is decoded first, but videos go last. */
    public synchronized void want(List<Library.Item> items) {
        if (released) return;
        wanted = videosLast(items);
        if (working || next() == null) return;
        working = true;
        worker.execute(this::work);
    }

    public synchronized void release() {
        released = true;
        wanted = List.of();
        ready.clear();
        bytes = 0;
        worker.shutdownNow();
    }

    /** A video can take seconds, and the clips next to it should not have to wait. */
    static List<Library.Item> videosLast(List<Library.Item> items) {
        List<Library.Item> out = new ArrayList<>(items);
        out.sort(Comparator.comparing(item -> item.kind == Library.Kind.VIDEO));
        return out;
    }

    private void work() {
        while (true) {
            Library.Item item;
            synchronized (this) {
                item = released ? null : next();
                if (item == null) {
                    working = false;
                    return;
                }
            }
            Filmstrip strip = null;
            try {
                strip = Filmstrip.load(item);
            } catch (Exception | OutOfMemoryError e) {
                Log.w(TAG, "no preview for " + item.title + ": " + e.getMessage());
            }
            synchronized (this) {
                if (released) return;
                if (strip == null) broken.add(item.id);
                else keep(item.id, strip);
            }
            main.post(onReady);
        }
    }

    private Library.Item next() {
        for (Library.Item item : wanted) {
            if (!ready.containsKey(item.id) && !broken.contains(item.id)) return item;
        }
        return null;
    }

    private void keep(String id, Filmstrip strip) {
        ready.put(id, strip);
        bytes += strip.bytes;
        Set<String> needed = new HashSet<>();
        for (Library.Item item : wanted) needed.add(item.id);
        var old = ready.entrySet().iterator();
        while (bytes > MAX_BYTES && old.hasNext()) {
            Map.Entry<String, Filmstrip> entry = old.next();
            if (needed.contains(entry.getKey()) || entry.getKey().equals(id)) continue;
            bytes -= entry.getValue().bytes;
            old.remove();
        }
    }
}
