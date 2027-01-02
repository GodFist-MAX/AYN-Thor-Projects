package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class WatchesTest {
    /** As Android does it: a folder has one watcher, and the next one takes its place. */
    private static final class OneEach implements Watches.Real {
        final List<Runnable> changed = new ArrayList<>(), gone = new ArrayList<>();
        int running;

        @Override
        public Closeable watch(File folder, Runnable c, Runnable g) {
            changed.add(c);
            gone.add(g);
            running++;
            return () -> running--;
        }
    }

    private final OneEach real = new OneEach();
    private final Watches watches = new Watches(real);
    private final File folder = new File("/storage/a");
    private int first, second;

    @Test
    public void twoPanesInOneFolderBothHear() throws IOException {
        Closeable a = watches.watch(folder, () -> first++);
        Closeable b = watches.watch(folder, () -> second++);
        Check.same(1, real.running);
        real.changed.get(0).run();
        Check.same("1 1", first + " " + second);
        a.close();
        a.close();
        real.changed.get(0).run();
        Check.same("1 2", first + " " + second);
        b.close();
        Check.same(0, real.running);
    }

    @Test
    public void aFolderThatComesBackIsWatchedAgain() throws IOException {
        Closeable a = watches.watch(folder, () -> first++);
        real.gone.get(0).run();
        Check.same(1, first);
        Closeable b = watches.watch(folder, () -> second++);
        Check.same(2, real.changed.size());
        a.close();
        real.changed.get(1).run();
        Check.same("1 1", first + " " + second);
        b.close();
        Check.same(0, real.running);
    }
}
