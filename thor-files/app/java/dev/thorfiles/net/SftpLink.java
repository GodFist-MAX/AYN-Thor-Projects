package dev.thorfiles.net;

import com.jcraft.jsch.ChannelSubsystem;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SSH's file transfer (version 3, with the additions of OpenSSH) on one connection. Any number of threads can use it, and
 * a request doesn't wait for the one before.
 */
final class SftpLink implements Closeable {
    static final int OPEN = 3, CLOSE = 4, READ = 5, WRITE = 6, LSTAT = 7, FSTAT = 8, SETSTAT = 9, FSETSTAT = 10,
        OPENDIR = 11, READDIR = 12, REMOVE = 13, MKDIR = 14, RMDIR = 15, REALPATH = 16, STAT = 17, RENAME = 18,
        READLINK = 19, EXTENDED = 200;
    private static final int INIT = 1, VERSION = 2, STATUS = 101, HANDLE = 102, DATA = 103, NAME = 104, ATTRS = 105,
        EXTENDED_REPLY = 201;

    static final int FOR_READING = 1, FOR_WRITING = 2, MAKE = 8, ONLY_NEW = 32;
    static final int SIZE = 1, OWNER = 2, MODE = 4, TIMES = 8;
    private static final long MORE = 0x80000000L;

    static final int END = 1, NO_FILE = 2, DENIED = 3, FAILED = 4, BAD_MESSAGE = 5, NO_CONNECTION = 6, LOST = 7, UNKNOWN = 8;

    /** The biggest message that a server may send. OpenSSH's have up to 256 KB. */
    private static final int MOST = (1 << 20) + 1024;
    /** After this time without a byte from the server, a small question checks whether it is still there. */
    private static final long ASK = 7_000;

    /** What the server had against a request. */
    static final class Refused extends IOException {
        final int code;

        Refused(int code, String text) {
            super(text);
            this.code = code;
        }
    }

    static final class Attributes {
        long size = -1;
        /** With the kind of file in its upper bits, or -1. */
        int mode = -1;
        /** In milliseconds, or -1. */
        long modified = -1;

        boolean is(int kind) {
            return mode >= 0 && (mode & 0170000) == kind;
        }

        boolean folder() {
            return is(0040000);
        }

        boolean link() {
            return is(0120000);
        }

        /** Something like a device or a pipe. Opening one can hang the server. */
        boolean special() {
            return mode >= 0 && (mode & 0170000) != 0 && !is(0100000) && !folder() && !link();
        }
    }

    /** One line of a list. */
    interface Taker {
        void item(String name, Attributes attributes) throws IOException;
    }

    /** A request on its way. */
    final class Call extends Piece {
        private final int type;
        private final long since = System.nanoTime();
        private byte[] answer;
        private IOException broken;
        private boolean unwanted;

        private Call(int type) {
            this.type = type;
        }

        @Override
        synchronized boolean there() {
            return answer != null || broken != null;
        }

        private void arrived(byte[] packet) {
            boolean late;
            synchronized (this) {
                answer = packet;
                late = unwanted;
                notifyAll();
            }
            if (late && packet[0] == HANDLE) shut(packet);
        }

        private void shut(byte[] packet) {
            try {
                close(new SshPacket(packet, 5, packet.length).get());
            } catch (IOException e) {
                // The server closes everything with the connection.
            }
        }

        private synchronized void failed(IOException e) {
            if (answer == null) broken = e;
            notifyAll();
        }

        private synchronized void ring() {
            notifyAll();
        }

        @Override
        void drop() {
            byte[] packet;
            synchronized (this) {
                unwanted = true;
                packet = answer;
            }
            if (packet != null && packet[0] == HANDLE) shut(packet);
        }

        private byte[] await(Stop stop, int limit) throws IOException {
            Runnable ring = this::ring;
            if (!there()) stop.onStop(ring);
            boolean done = false;
            try {
                while (!there()) {
                    stop.check();
                    long now = System.nanoTime();
                    long silent = (now - Math.max(since, heard)) / 1_000_000;
                    if (silent > Wire.ANSWER || (now - since) / 1_000_000 > limit) end(new SocketTimeoutException());
                    else if (silent > ASK) knock();
                    synchronized (this) {
                        if (!there() && !stop.stopped()) wait(500);
                    }
                }
                synchronized (this) {
                    if (answer != null) {
                        done = true;
                        return answer;
                    }
                    throw broken instanceof SocketTimeoutException ? new SocketTimeoutException() : new EOFException();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new StoppedException();
            } finally {
                stop.forget(ring);
                if (!done) drop();
            }
        }

        /** The answer behind its number. Throws {@link Refused} if the server didn't do it. */
        SshPacket of(int wanted, Stop stop, int limit) throws IOException {
            byte[] a = await(stop, limit);
            SshPacket p = new SshPacket(a, 5, a.length);
            int got = a[0] & 0xff;
            if (got == wanted && got != STATUS) return p;
            if (got != STATUS) throw new IOException("The server answered something else.");
            int code = (int) p.get32();
            if (code == NO_CONNECTION || code == LOST) throw new SocketException();
            if (code != 0) throw new Refused(code, p.more() ? p.text() : "");
            if (wanted != STATUS) throw new IOException("The server answered something else.");
            return p;
        }

        @Override
        void get(Stop stop) throws IOException {
            if (type != READ) {
                of(STATUS, stop, Wire.SLOW);
                return;
            }
            try {
                SshPacket p = of(DATA, stop, Wire.SLOW);
                long n = p.get32();
                if (n > p.end - p.at) throw new IOException("An answer of the server is broken.");
                bytes = p.bytes;
                from = p.at;
                length = (int) n;
            } catch (Refused e) {
                if (e.code != END) throw e;
                length = 0;
            }
        }
    }

    private final class Inbox extends OutputStream {
        private final byte[] head = new byte[4];
        private byte[] packet;
        private int have;

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int from, int n) throws IOException {
            while (n > 0) {
                byte[] to = packet == null ? head : packet;
                int k = Math.min(n, to.length - have);
                System.arraycopy(b, from, to, have, k);
                have += k;
                from += k;
                n -= k;
                if (have < to.length) return;
                have = 0;
                if (packet == null) {
                    long length = new SshPacket(head, 0, 4).get32();
                    if (length < 5 || length > MOST) {
                        end(new EOFException());
                        throw new IOException("This isn't an answer.");
                    }
                    packet = new byte[(int) length];
                } else {
                    byte[] whole = packet;
                    packet = null;
                    arrived(whole);
                }
            }
        }

        @Override
        public void close() {
            end(new EOFException());
        }
    }

    private final Session session;
    private final ChannelSubsystem channel;
    private final Closeable socket;
    private final OutputStream out;
    private final Map<Integer, Call> waiting = new ConcurrentHashMap<>();
    private final AtomicInteger number = new AtomicInteger();
    private final Deque<SshPacket> queue = new ArrayDeque<>();
    private boolean sending;
    private volatile long knocked;
    /** When the last byte came from the server, or the last one went to it. */
    private volatile long heard = System.nanoTime();
    private volatile boolean ended;
    private final Map<String, String> additions = new HashMap<>();
    private final Call hello = new Call(INIT);
    /** How much one request may read or write. */
    final int read;
    final int write;
    final String home;

    /** @param session signed in already */
    SftpLink(Session session, Closeable socket, Stop stop) throws IOException {
        this.session = session;
        this.socket = socket;
        boolean good = false;
        try {
            channel = (ChannelSubsystem) session.openChannel("subsystem");
            channel.setSubsystem("sftp");
            channel.setLocalWindowSizeMax(4 << 20);
            channel.setLocalPacketSize(128 << 10);
            channel.setOutputStream(new Inbox());
            out = channel.getOutputStream();
            try {
                channel.connect(Wire.ANSWER);
            } catch (JSchException e) {
                stop.check();
                if (!session.isConnected()) throw new EOFException();
                throw new SourceException(Kind.UNSUPPORTED, "This server takes SSH connections, but it has no file transfer (SFTP).", e);
            }
            send(new SshPacket(INIT, 8).put32(3));
            SshPacket p = version(hello.await(stop, Wire.ANSWER));
            while (p.more()) additions.put(p.text(), p.text());
            Call place = ask(new SshPacket(REALPATH, 8), ".");
            long[] limits = limits(stop);
            read = (int) Math.max(4096, Math.min(limits[1] > 0 ? limits[1] : 32 << 10, 256 << 10));
            write = (int) Math.max(4096, Math.min(limits[2] > 0 ? limits[2] : 32 << 10, 256 << 10));
            home = path(place, stop);
            good = true;
        } catch (JSchException e) {
            throw new EOFException();
        } finally {
            if (!good) close();
        }
    }

    private static SshPacket version(byte[] packet) throws IOException {
        SshPacket p = new SshPacket(packet, 0, packet.length);
        if (p.get8() != VERSION || p.get32() < 3) {
            throw new SourceException(Kind.UNSUPPORTED, "The server's file transfer (SFTP) is too old.");
        }
        return p;
    }

    private long[] limits(Stop stop) throws IOException {
        long[] all = new long[3];
        if (!has("limits@openssh.com")) return all;
        try {
            SshPacket p = ask(new SshPacket(EXTENDED, 32), b -> b.put("limits@openssh.com")).of(EXTENDED_REPLY, stop, Wire.ANSWER);
            for (int i = 0; i < all.length; i++) all[i] = p.get64();
        } catch (Refused e) {
            // Then the small pieces that every server takes.
        }
        return all;
    }

    /** Whether the server knows one of the additions, such as "fsync@openssh.com". */
    boolean has(String addition) {
        return additions.containsKey(addition);
    }

    interface Rest {
        void put(SshPacket p) throws IOException;
    }

    /** Sends a request whose first part is a path. */
    Call ask(SshPacket p, String path) throws IOException {
        byte[] b = Names.encode(path);
        return ask(p, to -> to.put(b));
    }

    /** Sends a request. Its number comes right behind its type, and the rest behind that. */
    Call ask(SshPacket p, Rest rest) throws IOException {
        Call c = new Call(p.bytes[4] & 0xff);
        int id = number.incrementAndGet();
        rest.put(p.put32(id));
        waiting.put(id, c);
        if (ended) {
            waiting.remove(id);
            throw new EOFException();
        }
        send(p);
        return c;
    }

    void run(Call c, Stop stop) throws IOException {
        run(c, stop, Wire.SLOW);
    }

    void run(Call c, Stop stop, int limit) throws IOException {
        c.of(STATUS, stop, limit);
    }

    byte[] handle(Call c, Stop stop) throws IOException {
        return c.of(HANDLE, stop, Wire.SLOW).get();
    }

    Attributes attributes(Call c, Stop stop) throws IOException {
        return attributes(c.of(ATTRS, stop, Wire.SLOW));
    }

    String path(Call c, Stop stop) throws IOException {
        SshPacket p = c.of(NAME, stop, Wire.SLOW);
        if (p.get32() < 1) throw new Refused(NO_FILE, "");
        return p.text();
    }

    SshPacket reply(Call c, Stop stop) throws IOException {
        return c.of(EXTENDED_REPLY, stop, Wire.SLOW);
    }

    private static Attributes attributes(SshPacket p) throws IOException {
        Attributes a = new Attributes();
        long flags = p.get32();
        if ((flags & SIZE) != 0) a.size = p.get64();
        if ((flags & OWNER) != 0) p.get64();
        if ((flags & MODE) != 0) a.mode = (int) p.get32() & 0x7fffffff;
        if ((flags & TIMES) != 0) {
            p.get32();
            a.modified = p.get32() * 1000;
        }
        if ((flags & MORE) != 0) {
            for (long n = p.get32(); n > 0; n--) {
                p.get();
                p.get();
            }
        }
        return a;
    }

    /** All names in a folder. Asks for several parts of the list at once. */
    void list(String folder, Taker taker, Stop stop) throws IOException {
        byte[] handle = handle(ask(new SshPacket(OPENDIR, folder.length() * 2), folder), stop);
        Deque<Call> calls = new ArrayDeque<>();
        try {
            for (int i = 0; i < 4; i++) calls.add(ask(new SshPacket(READDIR, 32), p -> p.put(handle)));
            while (true) {
                SshPacket p = calls.peek().of(NAME, stop, Wire.SLOW);
                calls.poll();
                calls.add(ask(new SshPacket(READDIR, 32), b -> b.put(handle)));
                for (long n = p.get32(); n > 0; n--) {
                    String name = p.text();
                    byte[] line = p.get();
                    Attributes a = attributes(p);
                    // A server that doesn't send the kind of file shows it at the start of the line for people.
                    if (a.mode < 0 && line.length > 9) a.mode = line[0] == 'd' ? 0040000 : line[0] == 'l' ? 0120000 : line[0] == '-' ? 0100000 : -1;
                    taker.item(name, a);
                }
            }
        } catch (Refused e) {
            if (e.code != END) throw e;
        } finally {
            for (Call c : calls) c.drop();
            close(handle);
        }
    }

    /** Closes an open file without waiting for the answer. */
    void close(byte[] handle) {
        try {
            ask(new SshPacket(CLOSE, 32), p -> p.put(handle)).drop();
        } catch (IOException e) {
            // It was closed with the connection.
        }
    }

    private void arrived(byte[] packet) throws IOException {
        if (packet[0] == VERSION) {
            hello.arrived(packet);
            return;
        }
        Call c = waiting.remove((int) new SshPacket(packet, 1, packet.length).get32());
        if (c != null) c.arrived(packet);
    }

    /** Something came from the server, or the network took something for it. */
    void alive() {
        heard = System.nanoTime();
    }

    /** Asks the server for a sign of life. Every SSH server has to answer this, also while it works on something big. */
    private void knock() {
        long now = System.nanoTime();
        if ((now - knocked) / 1_000_000 < ASK) return;
        knocked = now;
        Wire.WORK.execute(() -> {
            try {
                session.sendKeepAliveMsg();
            } catch (Exception e) {
                end(new EOFException());
            }
        });
    }

    private void send(SshPacket p) {
        synchronized (queue) {
            queue.add(p.done());
            if (sending) return;
            sending = true;
        }
        Wire.WORK.execute(this::drain);
    }

    private void drain() {
        List<SshPacket> some = new ArrayList<>();
        try {
            while (true) {
                synchronized (queue) {
                    if (queue.isEmpty()) {
                        sending = false;
                        return;
                    }
                    some.addAll(queue);
                    queue.clear();
                }
                for (SshPacket p : some) {
                    for (int i = 0; i < p.at; i += 32 << 10) {
                        out.write(p.bytes, i, Math.min(32 << 10, p.at - i));
                        alive();
                    }
                }
                out.flush();
                some.clear();
            }
        } catch (IOException | RuntimeException e) {
            // With "sending" still set, nothing is sent after this.
            end(new EOFException());
        }
    }

    boolean works() {
        return !ended && session.isConnected();
    }

    /** All who wait get the error, and nobody can ask for more. */
    private void end(IOException why) {
        ended = true;
        for (Integer id : waiting.keySet()) {
            Call c = waiting.remove(id);
            if (c != null) c.failed(why);
        }
        hello.failed(why);
        Wire.WORK.execute(this::hangUp);
    }

    private void hangUp() {
        Wire.quiet(socket);
        session.disconnect();
    }

    @Override
    public void close() {
        end(new EOFException());
    }
}
