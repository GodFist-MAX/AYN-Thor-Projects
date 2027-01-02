package dev.thorfiles.cloud;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** A {@link Request} on its way out. What is written goes into its body, and then it has an {@link #answer}. */
final class Sending extends OutputStream {
    private static final int PIECE = 64 << 10;
    /** So long one piece may take. Android has no limit of its own for sending, only for waiting. */
    private static final long STUCK = TimeUnit.SECONDS.toNanos(60);

    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "cloud watchdog");
        t.setDaemon(true);
        return t;
    });

    private final HttpURLConnection c;
    private final OutputStream out;
    private final Stop stop;
    private final Runnable closer;
    private ScheduledFuture<?> watch;
    private volatile boolean writing;
    private volatile long since;
    private boolean answered;

    Sending(HttpURLConnection c, OutputStream out, Stop stop, Runnable closer) {
        this.c = c;
        this.out = out;
        this.stop = stop;
        this.closer = closer;
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        if (watch == null && len > PIECE) {
            watch = WATCHDOG.scheduleWithFixedDelay(() -> {
                if (writing && System.nanoTime() - since > STUCK) c.disconnect();
            }, 5, 5, TimeUnit.SECONDS);
        }
        try {
            for (int end = off + len; off < end; off += PIECE) {
                since = System.nanoTime();
                writing = true;
                out.write(b, off, Math.min(PIECE, end - off));
                writing = false;
            }
        } catch (IOException | RuntimeException e) {
            throw end(e);
        }
    }

    /** Waits for what the service says. */
    Reply answer() throws IOException {
        try {
            if (out != null) out.close();
            Reply r = new Reply(c, c.getResponseCode(), stop, closer);
            answered = true;
            if (watch != null) watch.cancel(false);
            return r;
        } catch (IOException | RuntimeException e) {
            throw end(e);
        }
    }

    private IOException end(Exception e) {
        close();
        if (stop.stopped()) return new StoppedException();
        return e instanceof IOException ? (IOException) e : new IOException(e);
    }

    /** Gives the request up if it has no answer yet. */
    @Override
    public void close() {
        if (answered) return;
        answered = true;
        if (watch != null) watch.cancel(false);
        stop.forget(closer);
        c.disconnect();
    }
}
