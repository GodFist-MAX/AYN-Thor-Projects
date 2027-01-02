package dev.thorfiles.fs;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One watcher for each folder, however many want to hear of it. Android forgets the first of two watchers on the same
 * folder once the second one starts, and ends both when either of them stops.
 */
public final class Watches implements DeviceSource.Watcher {
    /** Watches a folder for real. Gone means that it was deleted or has another path now, and nothing more will come. */
    public interface Real {
        Closeable watch(File folder, Runnable changed, Runnable gone) throws IOException;
    }

    private final class Watch {
        final File folder;
        final List<Runnable> heard = new CopyOnWriteArrayList<>();
        Closeable running;

        Watch(File folder) {
            this.folder = folder;
        }

        void tell() {
            for (Runnable r : heard) r.run();
        }

        void gone() {
            synchronized (Watches.this) {
                all.remove(folder, this);
            }
            tell();
        }
    }

    private final Real real;
    private final Map<File, Watch> all = new HashMap<>();

    public Watches(Real real) {
        this.real = real;
    }

    @Override
    public synchronized Closeable watch(File folder, Runnable changed) throws IOException {
        Watch w = all.get(folder);
        if (w == null) {
            w = new Watch(folder);
            w.running = real.watch(folder, w::tell, w::gone);
            all.put(folder, w);
        }
        Watch mine = w;
        mine.heard.add(changed);
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) leave(mine, changed);
        };
    }

    private void leave(Watch w, Runnable changed) throws IOException {
        synchronized (this) {
            w.heard.remove(changed);
            if (!w.heard.isEmpty()) return;
            all.remove(w.folder, w);
            // Under the lock, or a new watcher on the same folder could start first and would be ended by this.
            if (w.running != null) w.running.close();
        }
    }
}
