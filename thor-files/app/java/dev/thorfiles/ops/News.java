package dev.thorfiles.ops;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Collects the folders that changed and passes them on a few times a second, so that a folder that gets ten thousand
 * files isn't read ten thousand times.
 */
final class News {
    private static final long EVERY = 250;

    private final BiConsumer<String, String> out;
    private final Map<String, String[]> waiting = new LinkedHashMap<>();
    private boolean running;

    News(BiConsumer<String, String> out) {
        this.out = out;
    }

    synchronized void changed(String source, String folder) {
        waiting.put(source + "\n" + folder, new String[] {source, folder});
        if (running) return;
        running = true;
        Thread t = new Thread(this::pass, "thorfiles-news");
        t.setDaemon(true);
        t.start();
    }

    private void pass() {
        while (true) {
            synchronized (this) {
                try {
                    wait(EVERY);
                } catch (InterruptedException e) {
                    // Then it passes them on right away.
                }
            }
            flush();
            synchronized (this) {
                if (!waiting.isEmpty()) continue;
                running = false;
                return;
            }
        }
    }

    void flush() {
        ArrayList<String[]> now;
        synchronized (this) {
            now = new ArrayList<>(waiting.values());
            waiting.clear();
        }
        for (String[] f : now) out.accept(f[0], f[1]);
    }
}
