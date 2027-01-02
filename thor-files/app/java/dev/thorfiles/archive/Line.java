package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Work on several threads whose results are taken one after the other, in the order in which it was handed in. The
 * thread that hands in also takes, and it waits when more is on its way than fits into memory.
 */
final class Line implements Closeable {
    /** Runs on any thread. */
    interface Task {
        Finish run() throws IOException;
    }

    /** Runs on the thread that hands in, when it is its turn. */
    interface Finish {
        void run() throws IOException;
    }

    private static final class Place {
        final Future<Finish> result;
        final long weight;

        Place(Future<Finish> result, long weight) {
            this.result = result;
            this.weight = weight;
        }
    }

    private final ArrayDeque<Place> waiting = new ArrayDeque<>();
    private final ExecutorService threads;
    private final int places;
    private final long most;
    private final Stop stop;
    private long weight;

    /** Most is how many bytes may be on their way. */
    Line(int threads, long most, Stop stop) {
        this.threads = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "thorfiles-pack");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        });
        places = threads * 4;
        this.most = most;
        this.stop = stop;
    }

    void add(long weight, Task t) throws IOException {
        while (!waiting.isEmpty() && (this.weight + weight > most || waiting.size() >= places || waiting.peek().result.isDone())) take();
        waiting.add(new Place(threads.submit(t::run), weight));
        this.weight += weight;
    }

    /** Takes what is left. */
    void end() throws IOException {
        while (!waiting.isEmpty()) take();
    }

    private void take() throws IOException {
        Place p = waiting.remove();
        weight -= p.weight;
        result(p.result).run();
    }

    private Finish result(Future<Finish> f) throws IOException {
        while (true) {
            stop.check();
            try {
                return f.get(100, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // Another look at the stop.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new StoppedException();
            } catch (ExecutionException e) {
                Throwable t = e.getCause();
                if (t instanceof IOException) throw (IOException) t;
                if (t instanceof RuntimeException) throw (RuntimeException) t;
                if (t instanceof Error) throw (Error) t;
                throw new IOException(t);
            }
        }
    }

    @Override
    public void close() {
        threads.shutdownNow();
        waiting.clear();
    }
}
