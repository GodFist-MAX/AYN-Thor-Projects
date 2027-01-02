package dev.thorfiles.scan;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A few threads that work through a list in the background. What one job gives back is done next, before those that wait
 * already. A job that fails doesn't end the work, and a place that is gone only ends the work in there.
 */
abstract class Crew<T> implements Closeable {
    private final String name;
    private final int most;
    private final boolean quiet;
    private final ArrayDeque<T> waiting = new ArrayDeque<>();
    /** One for each place, so that the work in one of them can end at once. */
    private final Map<String, StopSwitch> stops = new HashMap<>();
    /** What is being done. Nobody begins with the same again meanwhile, because then the older answer could come last. */
    private final Set<T> open = new HashSet<>();
    /** Places that turned out to be gone or locked. Nobody has to try the other jobs there. */
    private final Set<String> gone = new HashSet<>();
    private Held held;
    private int threads, working;
    private boolean closed, resting;

    Crew(String name, int threads) {
        this(name, threads, false);
    }

    /** With "quiet", it leaves the device to whoever has something to do that the user waits for. */
    Crew(String name, int threads, boolean quiet) {
        this.name = name;
        this.quiet = quiet;
        most = threads;
    }

    /**
     * Where the job reads. All jobs with the same answer fail together once that is gone. For a job that reads in two
     * places, each of them has a line.
     */
    protected abstract String place(T job);

    /** Does the job, and gives back those that come next. It gets its sources from what is held, and ends soon after the stop. */
    protected abstract Collection<T> work(T job, Held held, Stop stop) throws IOException;

    /**
     * What to do when nothing waits any more, or null. So somebody with a long list can always give the job that matters
     * most by now. It is asked with the lock of the crew, and has to answer at once.
     */
    protected T next() {
        return null;
    }

    /** This job failed, and the work goes on. */
    protected void failed(T job, IOException why) {
    }

    /** The whole place can't be read any more. The work goes on in the other ones. Comes once for each place. */
    protected void lost(T job, IOException why) {
    }

    /** Nothing is left to do. A later {@link #go} begins again. */
    protected void over() {
    }

    /** Whether the whole place can't be read, and not only this file or folder. */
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

    /** Waits, but not longer than until the stop. */
    static void pause(long ms, Stop stop) throws IOException {
        CountDownLatch end = new CountDownLatch(1);
        Runnable stopped = end::countDown;
        stop.onStop(stopped);
        try {
            end.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            // Nobody interrupts these threads.
        } finally {
            stop.forget(stopped);
        }
        stop.check();
    }

    final void go(T job) {
        go(Collections.singletonList(job));
    }

    /** Does these as well, the first one first. */
    final synchronized void go(Collection<T> jobs) {
        if (closed) return;
        if (threads == 0) {
            held = new Held(true);
            gone.clear();
        }
        add(jobs);
    }

    /** There is something new for {@link #next}. */
    final synchronized void wake() {
        for (T job; !closed && !resting && threads < most && (job = next()) != null; ) go(job);
        notifyAll();
    }

    /** With "on", it stops at once, also in the middle of a job, and gives back its sources. Later it goes on with everything that is left. */
    final void rest(boolean on) {
        List<StopSwitch> all = new ArrayList<>();
        synchronized (this) {
            if (closed || resting == on) return;
            resting = on;
            if (on) {
                all.addAll(stops.values());
                stops.clear();
            } else if (!waiting.isEmpty()) {
                go(Collections.emptyList());
            }
            wake();
        }
        for (StopSwitch s : all) s.stop();
    }

    private void add(Collection<T> jobs) {
        List<T> all = new ArrayList<>(jobs);
        for (int i = all.size() - 1; i >= 0; i--) if (!isLost(place(all.get(i)))) waiting.push(all.get(i));
        Held mine = held;
        while (!resting && threads < most && threads < working + waiting.size()) {
            threads++;
            (quiet ? quiet(name, () -> run(mine)) : thread(name, () -> run(mine))).start();
        }
        notifyAll();
    }

    /** Whether something is being done or waits for it. */
    final synchronized boolean runs() {
        return threads > 0 || !waiting.isEmpty();
    }

    final synchronized boolean isClosed() {
        return closed;
    }

    /** Gives up everything in this place at once, for example because it is being taken out. */
    final void leave(String place) {
        List<StopSwitch> all = new ArrayList<>();
        synchronized (this) {
            gone.add(place);
            waiting.removeIf(t -> isLost(place(t)));
            stops.forEach((p, stop) -> {
                if (isLost(p)) all.add(stop);
            });
            stops.keySet().removeIf(this::isLost);
            notifyAll();
        }
        for (StopSwitch s : all) s.stop();
    }

    private boolean isLost(String place) {
        if (gone.isEmpty() || gone.contains(place)) return !gone.isEmpty();
        for (String one : place.split("\n")) if (gone.contains(one)) return true;
        return false;
    }

    /** Ends it for good, also in the middle of a job. Returns at once, and nothing more is handed over. */
    @Override
    public final void close() {
        List<StopSwitch> all;
        synchronized (this) {
            closed = true;
            waiting.clear();
            all = new ArrayList<>(stops.values());
            notifyAll();
        }
        for (StopSwitch s : all) s.stop();
    }

    private void run(Held mine) {
        boolean[] last = {false};
        StopSwitch[] stop = {null};
        for (T job; (job = take(stop, last)) != null; ) {
            Collection<T> next = Collections.emptyList();
            IOException bad = null;
            try {
                next = work(job, mine, stop[0]);
            } catch (IOException e) {
                bad = e;
            } catch (RuntimeException | OutOfMemoryError | StackOverflowError e) {
                bad = new IOException(e.toString(), e); // One file that confuses its source isn't the end of the app.
            }
            if (bad != null && stop[0].stopped()) {
                halted(job);
            } else if (bad == null || bad instanceof StoppedException) {
                done(job, next);
            } else if (!isGone(bad)) {
                failed(job, bad);
                done(job, next);
            } else if (lose(job)) {
                lost(job, bad);
            }
        }
        if (!last[0]) return;
        mine.close();
        if (!isClosed()) over();
    }

    /** The next job, or null if the thread isn't needed any more. */
    private synchronized T take(StopSwitch[] stop, boolean[] last) {
        T job = null;
        while (!closed && !resting && (job = first()) == null && working > 0) {
            try {
                wait();
            } catch (InterruptedException e) {
                // Nobody interrupts these threads. What ends them is the stop.
            }
        }
        if (job == null) {
            last[0] = --threads == 0;
            return null;
        }
        working++;
        open.add(job);
        stop[0] = stops.computeIfAbsent(place(job), p -> new StopSwitch());
        return job;
    }

    /** What to do next, without what is being done already. */
    private T first() {
        for (Iterator<T> i = waiting.iterator(); i.hasNext(); ) {
            T job = i.next();
            if (open.contains(job)) continue;
            i.remove();
            return job;
        }
        for (T job; (job = next()) != null; ) {
            if (isLost(place(job))) continue;
            if (!open.contains(job)) return job;
            waiting.add(job);
        }
        return null;
    }

    private synchronized void done(T job, Collection<T> next) {
        working--;
        open.remove(job);
        if (!closed) add(next);
        else notifyAll();
    }

    /** Somebody has stopped it in the middle. If that was only for a rest, it is done again. */
    private synchronized void halted(T job) {
        working--;
        open.remove(job);
        if (!closed && !isLost(place(job))) waiting.push(job);
        notifyAll();
    }

    /** The place of this job is gone. Returns whether nobody has said so yet. */
    private synchronized boolean lose(T job) {
        String lost = place(job);
        working--;
        open.remove(job);
        boolean first = gone.add(lost);
        if (first) waiting.removeIf(t -> place(t).equals(lost));
        notifyAll();
        return first;
    }
}
