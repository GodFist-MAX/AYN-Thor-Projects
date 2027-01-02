package dev.thorfiles.net;

import com.hierynomus.protocol.commons.buffer.Buffer;
import com.hierynomus.protocol.transport.PacketHandlers;
import com.hierynomus.protocol.transport.TransportException;
import com.hierynomus.protocol.transport.TransportLayer;
import com.hierynomus.smb.SMBPacket;
import com.hierynomus.smb.SMBPacketData;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;

/**
 * Carries SMB's messages over a socket that is connected already. Whatever a broken or hostile server sends, the worst
 * that happens is the end of the connection: smbj's own transport would let such an error end the whole app.
 */
final class SmbWire implements TransportLayer<SMBPacket<?, ?>> {
    /** The biggest message that a server may send. It never gets a request for more than half of this. */
    private static final int MOST = 2 << 20;
    private static final int KEEP_ALIVE = 0x85;
    private static final byte[] SEALED = {(byte) 0xfd, 'S', 'M', 'B'};

    private final PacketHandlers<SMBPacketData<?>, SMBPacket<?, ?>> handlers;
    private final Socket socket;
    private final Runnable arrived;
    private final Object writing = new Object();
    private volatile InputStream in;
    private OutputStream out;
    /** When the last byte came from the server, or the last one went to it. */
    volatile long heard = System.nanoTime();
    private volatile boolean answered;
    /** Everything has to come encrypted from now on. */
    volatile boolean sealed;
    private volatile Throwable ended;

    /** @param arrived runs after every message, and once more at the end */
    SmbWire(Socket socket, PacketHandlers<SMBPacketData<?>, SMBPacket<?, ?>> handlers, Runnable arrived) {
        this.socket = socket;
        this.handlers = handlers;
        this.arrived = arrived;
    }

    @Override
    public void connect(InetSocketAddress address) throws IOException {
        socket.setSoTimeout(0);
        out = new BufferedOutputStream(socket.getOutputStream(), 32 << 10);
        in = new BufferedInputStream(socket.getInputStream(), 64 << 10);
        Thread t = new Thread(this::read, "smb");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void write(SMBPacket<?, ?> packet) throws TransportException {
        synchronized (writing) {
            if (ended != null) throw new TransportException(new EOFException());
            Buffer<?> b = handlers.getSerializer().write(packet);
            try {
                int n = b.available();
                out.write(new byte[] {0, (byte) (n >> 16), (byte) (n >> 8), (byte) n});
                for (int i = 0; i < n; i += 32 << 10) {
                    out.write(b.array(), b.rpos() + i, Math.min(32 << 10, n - i));
                    heard = System.nanoTime();
                }
                out.flush();
            } catch (IOException e) {
                end(e);
                throw new TransportException(e);
            }
        }
    }

    private void read() {
        byte[] head = new byte[4];
        try {
            while (true) {
                fill(head);
                answered = true;
                int length = (head[1] & 0xff) << 16 | (head[2] & 0xff) << 8 | head[3] & 0xff;
                if ((head[0] & 0xff) == KEEP_ALIVE && length == 0) continue;
                if (head[0] != 0 || length > MOST) throw new IOException("This isn't an answer.");
                byte[] packet = new byte[length];
                fill(packet);
                for (int i = 0; sealed && i < SEALED.length; i++) {
                    if (packet[i] != SEALED[i]) throw new IOException("This answer isn't encrypted.");
                }
                handlers.getReceiver().handle(handlers.getPacketFactory().read(packet));
                arrived.run();
            }
        } catch (Throwable e) {
            end(e);
        }
    }

    private void fill(byte[] to) throws IOException {
        for (int at = 0; at < to.length;) {
            int n = in.read(to, at, to.length - at);
            if (n < 0) throw new EOFException();
            heard = System.nanoTime();
            at += n;
        }
    }

    /** All who wait for an answer get the error. */
    void end(Throwable why) {
        synchronized (this) {
            if (ended != null) return;
            ended = why;
        }
        Wire.quiet(socket);
        handlers.getReceiver().handleError(why);
        arrived.run();
    }

    /** What to tell those who still want something after the end. */
    IOException lost() {
        return ended instanceof SocketTimeoutException ? new SocketTimeoutException() : new EOFException();
    }

    /** Whether the server has ended the connection without a single byte. */
    boolean refused() {
        return ended != null && !answered;
    }

    @Override
    public void disconnect() {
        end(new EOFException());
    }

    @Override
    public boolean isConnected() {
        return in != null && ended == null;
    }
}
