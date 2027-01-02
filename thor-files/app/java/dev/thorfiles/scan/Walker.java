package dev.thorfiles.scan;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads folders with a few threads in the background, hands over what is in each of them, and goes on with the folders
 * that it gets back. Links are only items, so it can't run in circles. A folder that can't be read doesn't end the walk.
 *
 * <p>The folder that was found last is read first. That way only few of them wait, however big the tree is.
 */
abstract class Walker<T> implements Closeable {
    /**
     * Threads for places on this device, and for those where each look goes over a network. On Android's shared storage,
     * three are the fastest. More of them only wait for each other there.
     */
    static final int HERE = 3, FAR = 2;

    private final String name;
    private final int most;
    private final ArrayDeque<T> waiting = new ArrayDeque<>();
    private final StopSwitch stop = new StopSwitch();
    private Held held;
    /** Places that turned out to be gone or locked, by their ids. Nobody has to try their other folders. */
    private final Set<String> gone = new HashSet<>();
    private int threads, working;

    Walker(String name, int threads) {
        this.name = name;
        most = threads;
    }

    static int threads(Iterable<Spot> places) {
        for (Spot s : places) if (s.source.can().contains(Can.FAR)) return FAR;
        return HERE;
    }

    protected abstract Spot spot(T folder);

    /** What is in the folder. Comes on several threads, for different folders at once. Gives back the folders to read next. */
    protected abstract List<T> found(T folder, List<FileItem> items);

    /** This folder can't be read, and the walk goes on. */
    protected void failed(T folder, IOException why) {
    }

    /** The whole place can't be read any more. The walk goes on in the other ones. Comes once for each place. */
    protected void lost(T folder, IOException why) {
    }

    /** Nothing is left to read. A later {@link #go} begins again. */
    protected void over() {
    }

    /** Whether unfinished files are handed over as well. */
    protected boolean parts() {
        return false;
    }

    /** What is in a folder. An item that came twice is in it once, the way it came last. */
    static List<FileItem> read(FileSource s, String folder, boolean parts, Stop stop) throws IOException {
        Map<String, FileItem> all = new LinkedHashMap<>();
        try {
            s.list(folder, i -> {
                if (parts || !FileSink.isPart(i.name)) all.put(i.name, i);
            }, stop);
        } catch (RuntimeException e) {
            throw new IOException(e.toString(), e); // One folder that confuses its source isn't the end of the app.
        }
        stop.check();
        return new ArrayList<>(all.values());
    }

    /** Whether the whole place can't be read, and not only this folder. */
    static boolean isGone(IOException why) {
        SourceException.Kind k = SourceException.kind(why);
        return k == SourceException.Kind.OFFLINE || k == SourceException.Kind.LOCKED || k == SourceException.Kind.SIGN_IN;
    }

    static Thread thread(String name, Runnable work) {
        Thread t = new Thread(work, name);
        t.setDaemon(true);
        return t;
    }

    /** For work that nobody waits for. On Android, this priority is the one of the background. */
    static Thread quiet(String name, Runnable work) {
        Thread t = thread(name, work);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    }

    final void go(T folder) {
        go(Collections.singletonList(folder));
    }

    /** Reads these folders as well, the first one first. */
    final synchronized void go(Collection<T> folders) {
        if (stop.stopped()) return;
        if (threads == 0) {
            held = new Held();
            gone.clear();
        }
        add(folders);
    }

    private void add(Collection<T> folders) {
        List<T> all = new ArrayList<>(folders);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (gone.isEmpty() || !gone.contains(spot(all.get(i)).source.id())) waiting.push(all.get(i));
        }
        Held mine = held;
        while (threads < most && threads < working + waiting.size()) {
            threads++;
            thread(name, () -> work(mine)).start();
        }
        notifyAll();
    }

    /** Whether something is being read or waits for it. */
    final synchronized boolean runs() {
        return threads > 0;
    }

    final Stop stop() {
        return stop;
    }

    /** Ends it for good, also in the middle of a folder. Returns at once, and nothing more is handed over. */
    @Override
    public final void close() {
        stop.stop();
        synchronized (this) {
            waiting.clear();
            notifyAll();
        }
    }

    private void work(Held mine) {
        boolean[] last = {false};
        for (T at; (at = take(last)) != null; ) {
            List<T> next = Collections.emptyList();
            IOException bad = null;
            try {
                Spot s = spot(at);
                List<FileItem> items = read(mine.get(s.source), s.path, parts(), stop);
                next = found(at, items);
            } catch (IOException x) {
                bad = x;
            }
            if (bad == null) done(next);
            else if (bad instanceof StoppedException || stop.stopped()) done(next);
            else if (!isGone(bad)) {
                failed(at, bad);
                done(next);
            } else if (done(spot(at).source.id())) {
                lost(at, bad);
            }
        }
        if (!last[0]) return;
        mine.close();
        if (!stop.stopped()) over();
    }

    /** The next folder, or null if the thread isn't needed any more. */
    private synchronized T take(boolean[] last) {
        while (waiting.isEmpty() && working > 0 && !stop.stopped()) {
            try {
                wait();
            } catch (InterruptedException e) {
                // Nobody interrupts these threads. What ends them is the stop.
            }
        }
        if (!waiting.isEmpty() && !stop.stopped()) {
            working++;
            return waiting.pop();
        }
        last[0] = --threads == 0;
        return null;
    }

    private synchronized void done(List<T> next) {
        working--;
        if (!stop.stopped()) add(next);
        else notifyAll();
    }

    private synchronized boolean done(String lost) {
        working--;
        boolean first = gone.add(lost);
        if (first) waiting.removeIf(t -> spot(t).source.id().equals(lost));
        notifyAll();
        return first;
    }
}
