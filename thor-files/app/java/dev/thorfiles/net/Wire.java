package dev.thorfiles.net;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.IDN;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Sockets with time limits that end at once when the user stops, and the words for what went wrong. */
public final class Wire {
    public static final int CONNECT = 10_000;
    /** How long a server may take for one answer. */
    public static final int ANSWER = 20_000;
    /** The same for answers that come only when a big file is safe on the server's disk. */
    public static final int SLOW = 90_000;
    /** For work on the server that takes as long as its disks need, such as the copy of a big file. */
    public static final int LONG = 60 * 60_000;

    private static final AtomicInteger COUNT = new AtomicInteger();
    /** Work that waits on a server. Its threads end after half a minute without any. */
    public static final ExecutorService WORK = new ThreadPoolExecutor(0, 64, 30, TimeUnit.SECONDS,
        new SynchronousQueue<>(), r -> {
            Thread t = new Thread(r, "net-" + COUNT.incrementAndGet());
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.CallerRunsPolicy());

    private Wire() {}

    /** Closes something as soon as the user stops. */
    public static final class Hold implements Runnable, AutoCloseable {
        private final Stop stop;
        private Closeable target;

        public Hold(Stop stop, Closeable target) {
            this.stop = stop;
            this.target = target;
            stop.onStop(this);
        }

        @Override
        public synchronized void run() {
            Closeable t = target;
            target = null;
            if (t != null) quiet(t);
        }

        @Override
        public void close() {
            synchronized (this) {
                target = null;
            }
            stop.forget(this);
        }
    }

    /**
     * Cuts a connection when one step on it takes too long. Java's sockets have a limit for reading, but a write to a
     * server that is gone can hang for a quarter of an hour.
     */
    public static final class Guard implements AutoCloseable {
        private static final long LIMIT = 30_000_000_000L;

        private final Closeable target;
        private final ScheduledFuture<?> tick;
        private volatile long since;

        public Guard(Closeable target) {
            this.target = target;
            tick = Pool.CLOCK.scheduleWithFixedDelay(this::look, 5, 5, TimeUnit.SECONDS);
        }

        public void begin() {
            since = System.nanoTime() | 1;
        }

        public void end() {
            since = 0;
        }

        private void look() {
            long s = since;
            if (s != 0 && System.nanoTime() - s > LIMIT) quiet(target);
        }

        @Override
        public void close() {
            tick.cancel(false);
        }
    }

    public static void quiet(AutoCloseable c) {
        try {
            if (c != null) c.close();
        } catch (Exception ignored) {
            // It is gone either way.
        }
    }

    /** Waits, but not after the user has stopped. */
    public static void pause(long millis, Stop stop) throws IOException {
        Object bell = new Object();
        Runnable ring = () -> {
            synchronized (bell) {
                bell.notifyAll();
            }
        };
        stop.onStop(ring);
        long end = System.nanoTime() + millis * 1_000_000;
        synchronized (bell) {
            while (!stop.stopped()) {
                long left = (end - System.nanoTime()) / 1_000_000;
                if (left <= 0) break;
                try {
                    bell.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new StoppedException();
                }
            }
        }
        stop.forget(ring);
        stop.check();
    }

    /** Runs a call that can't be ended from outside on another thread. After a stop, nobody waits for it any more. */
    public static <T> T away(Callable<T> call, Stop stop) throws IOException {
        stop.check();
        Future<T> f = WORK.submit(call);
        try (Hold h = new Hold(stop, () -> f.cancel(true))) {
            return f.get();
        } catch (ExecutionException e) {
            stop.check();
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
            throw new IOException(e.getCause());
        } catch (CancellationException e) {
            throw new StoppedException();
        } catch (InterruptedException e) {
            f.cancel(true);
            Thread.currentThread().interrupt();
            throw new StoppedException();
        }
    }

    public static Socket connect(Server server, Stop stop) throws IOException {
        return connect(server, server.host, server.realPort(), stop);
    }

    public static Socket connect(Server server, String host, int port, Stop stop) throws IOException {
        try {
            InetAddress[] all = away(() -> InetAddress.getAllByName(plain(host)), stop);
            IOException last = null;
            for (InetAddress address : all) {
                try {
                    return connect(address, port, stop);
                } catch (IOException e) {
                    stop.check();
                    if (last == null || !(e instanceof SocketException)) last = e;
                }
            }
            throw last == null ? new UnknownHostException(host) : last;
        } catch (IOException e) {
            throw explain(server, e, stop);
        }
    }

    static void connect(Socket socket, InetAddress address, int port) throws IOException {
        socket.setTcpNoDelay(true);
        socket.setKeepAlive(true);
        socket.connect(new InetSocketAddress(address, port), CONNECT);
        socket.setSoTimeout(ANSWER);
    }

    private static Socket connect(InetAddress address, int port, Stop stop) throws IOException {
        Socket socket = new Socket();
        try (Hold h = new Hold(stop, socket)) {
            connect(socket, address, port);
            return socket;
        } catch (IOException e) {
            quiet(socket);
            stop.check();
            throw e;
        }
    }

    /** The host as Java's lookup wants it: an IPv6 address without its brackets, and any language's name in ASCII. */
    static String plain(String host) throws UnknownHostException {
        String h = host.trim();
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        if (h.isEmpty()) throw new UnknownHostException(host);
        if (h.indexOf(':') >= 0) return h;
        try {
            return IDN.toASCII(h, IDN.ALLOW_UNASSIGNED);
        } catch (IllegalArgumentException e) {
            throw new UnknownHostException(host);
        }
    }

    /** Turns what Java says about a connection into a sentence for the user. */
    public static IOException explain(Server server, IOException e, Stop stop) {
        if (stop.stopped()) return new StoppedException();
        if (e instanceof SourceException || e instanceof StoppedException) return e;
        String who = server.name.isEmpty() ? server.host : server.name;
        String say;
        if (e instanceof UnknownHostException) say = "There is no server called " + server.host + " on this network.";
        else if (e instanceof NoRouteToHostException) say = who + " can't be reached from this network.";
        else if (e instanceof ConnectException && timedOut(e)) say = who + " didn't answer.";
        else if (e instanceof ConnectException) say = who + " takes no connection on port " + server.realPort() + ".";
        else if (e instanceof SocketTimeoutException) say = who + " didn't answer.";
        else if (e instanceof EOFException || e instanceof SocketException) say = "The connection to " + who + " was lost.";
        else say = "The connection to " + who + " failed.";
        return new SourceException(Kind.OFFLINE, say, e);
    }

    private static boolean timedOut(IOException e) {
        String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        return m.contains("timed out") || m.contains("timedout");
    }

    /** Whether trying once more on a new connection makes sense. */
    public static boolean lost(IOException e) {
        if (e instanceof SourceException) return ((SourceException) e).kind == Kind.OFFLINE;
        if (e instanceof StoppedException) return false;
        return !(e instanceof InterruptedIOException) || e instanceof SocketTimeoutException;
    }
}
