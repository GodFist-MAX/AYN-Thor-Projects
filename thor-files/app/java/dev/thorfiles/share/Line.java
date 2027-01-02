package dev.thorfiles.share;

import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.net.Wire;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;

/** A connection from outside. {@link Sharing} cuts it when nothing moves on it for too long. */
final class Line implements Closeable {
    private static final int BUFFER = 64 * 1024;
    /** The first byte of every connection with TLS. */
    private static final int TLS = 22;

    final InetAddress from;
    final Local at;
    /** Ends the work for this guest, such as a long search for everything in a folder. */
    final StopSwitch stop = new StopSwitch();
    private final Socket raw;
    private volatile long until;
    private volatile boolean closed;
    private boolean peeked;
    private Socket socket;
    InputStream in;
    OutputStream out;
    /** Who is on it, once that is known. */
    volatile Guest guest;

    Line(Socket raw, Local at, int seconds) throws IOException {
        this.raw = raw;
        this.at = at;
        this.from = raw.getInetAddress();
        raw.setTcpNoDelay(true);
        allow(seconds);
        use(raw);
    }

    private void use(Socket s) throws IOException {
        socket = s;
        in = new BufferedInputStream(s.getInputStream(), BUFFER);
        out = new BufferedOutputStream(s.getOutputStream(), BUFFER);
    }

    /** Whether the other side begins without TLS. Everything that it says stays to be read. */
    boolean plain() throws IOException {
        peeked = true;
        in.mark(1);
        int first = in.read();
        if (first < 0) throw new EOFException();
        in.reset();
        return first != TLS;
    }

    /** Encrypts everything from here on. */
    void secure(OwnCertificate certificate) throws IOException {
        use(certificate.wrap(peeked ? new Peeked(raw, in) : raw));
    }

    int port() {
        return raw.getLocalPort();
    }

    /** The next step may take this long. */
    void allow(int seconds) {
        until = System.nanoTime() + seconds * 1_000_000_000L;
    }

    boolean late() {
        return System.nanoTime() - until > 0;
    }

    boolean closed() {
        return closed;
    }

    /** Ends it in an orderly way: what is still on its way out arrives. Only for the thread that works on it. */
    void finish() {
        Wire.quiet(socket);
        close();
    }

    /** From any thread. Closes the socket below, because TLS would wait for a write that hangs. */
    @Override
    public void close() {
        closed = true;
        stop.stop();
        Wire.quiet(raw);
    }
}
