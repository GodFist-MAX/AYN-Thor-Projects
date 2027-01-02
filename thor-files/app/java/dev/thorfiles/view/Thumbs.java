package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.os.Process;
import android.util.LruCache;

import dev.thorfiles.app.Registry;
import dev.thorfiles.app.ThumbMaker;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Small pictures for the lists in the viewers. They are only in memory, so nothing of a private source stays behind. */
final class Thumbs {
    private static final int THREADS = 2, WAIT_MOST = 60;

    private static final class Wish {
        final String key;
        final FileSource source;
        final FileItem file;
        final int size;
        final StopSwitch stop = new StopSwitch();
        final List<Runnable> there = new ArrayList<>();

        Wish(String key, FileSource source, FileItem file, int size) {
            this.key = key;
            this.source = source;
            this.file = file;
            this.size = size;
        }
    }

    private static final LruCache<String, Bitmap> MADE = new LruCache<String, Bitmap>((int) Math.min(32 << 20, Runtime.getRuntime().maxMemory() / 12)) {
        @Override
        protected int sizeOf(String key, Bitmap b) {
            return b.getAllocationByteCount();
        }
    };
    /** Files without a picture, so that nobody tries again and again. */
    private static final Set<String> NONE = new HashSet<>();
    private static final Map<String, Wish> OPEN = new HashMap<>();
    /** The last wish comes first: what was scrolled past can wait. */
    private static final List<Wish> WAITING = new ArrayList<>();
    private static int running;

    private Thumbs() {
    }

    /** Once when the process starts. */
    static void start() {
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                drop(source);
            }

            @Override
            public void forget(String source, String path) {
                drop(source);
            }
        });
    }

    private static synchronized void drop(String source) {
        String start = source + "\n";
        for (String k : MADE.snapshot().keySet()) if (k.startsWith(start)) MADE.remove(k);
        NONE.removeIf(k -> k.startsWith(start));
        WAITING.removeIf(w -> w.key.startsWith(start));
        for (Iterator<Wish> i = OPEN.values().iterator(); i.hasNext(); ) {
            Wish w = i.next();
            if (!w.key.startsWith(start)) continue;
            w.stop.stop();
            i.remove();
        }
    }

    /** About this large, in pixels. Null if it isn't there yet; then there runs on the main thread as soon as it is. */
    static Bitmap get(FileSource source, FileItem file, int size, Runnable there) {
        String key = source.id() + "\n" + file.path + "\n" + file.size + "\n" + file.modified + "\n" + size;
        synchronized (Thumbs.class) {
            Bitmap b = MADE.get(key);
            if (b != null || NONE.contains(key)) return b;
            Wish w = OPEN.get(key);
            if (w != null) {
                if (!w.there.contains(there)) w.there.add(there);
                if (WAITING.remove(w)) WAITING.add(w);
                return null;
            }
            if (file.folder || Registry.get().thumbMaker(file) == null) return null;
            w = new Wish(key, source, file, size);
            w.there.add(there);
            OPEN.put(key, w);
            WAITING.add(w);
            if (WAITING.size() > WAIT_MOST) OPEN.remove(WAITING.remove(0).key);
            if (running < THREADS) {
                running++;
                Work.run(Thumbs::work);
            }
        }
        return null;
    }

    private static void work() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_LESS_FAVORABLE);
        while (true) {
            Wish w;
            synchronized (Thumbs.class) {
                if (WAITING.isEmpty()) {
                    running--;
                    break;
                }
                w = WAITING.remove(WAITING.size() - 1);
            }
            Bitmap b = make(w);
            synchronized (Thumbs.class) {
                if (OPEN.remove(w.key) != w) continue;
                if (b == null) {
                    if (NONE.size() > 5000) NONE.clear();
                    NONE.add(w.key);
                    continue;
                }
                MADE.put(w.key, b);
            }
            for (Runnable r : w.there) Work.main(r);
        }
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
    }

    private static Bitmap make(Wish w) {
        ThumbMaker m = Registry.get().thumbMaker(w.file);
        try {
            FileSource held = Sources.hold(w.source);
            try {
                return m.make(held, w.file, w.size, w.stop);
            } finally {
                Sources.release(held);
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }
}
