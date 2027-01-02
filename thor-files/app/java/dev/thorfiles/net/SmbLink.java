package dev.thorfiles.net;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.msfscc.FileAttributes;
import com.hierynomus.msfscc.FileInformationClass;
import com.hierynomus.msfscc.FileSystemInformationClass;
import com.hierynomus.mssmb.SMB1NotSupportedException;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2CreateOptions;
import com.hierynomus.mssmb2.SMB2Dialect;
import com.hierynomus.mssmb2.SMB2FileId;
import com.hierynomus.mssmb2.SMB2ImpersonationLevel;
import com.hierynomus.mssmb2.SMB2Packet;
import com.hierynomus.mssmb2.SMB2ShareAccess;
import com.hierynomus.mssmb2.SMBApiException;
import com.hierynomus.mssmb2.messages.SMB2Close;
import com.hierynomus.mssmb2.messages.SMB2CreateRequest;
import com.hierynomus.mssmb2.messages.SMB2CreateResponse;
import com.hierynomus.mssmb2.messages.SMB2Echo;
import com.hierynomus.mssmb2.messages.SMB2Flush;
import com.hierynomus.mssmb2.messages.SMB2IoctlRequest;
import com.hierynomus.mssmb2.messages.SMB2IoctlResponse;
import com.hierynomus.mssmb2.messages.SMB2QueryDirectoryRequest;
import com.hierynomus.mssmb2.messages.SMB2QueryDirectoryRequest.SMB2QueryDirectoryFlags;
import com.hierynomus.mssmb2.messages.SMB2QueryDirectoryResponse;
import com.hierynomus.mssmb2.messages.SMB2QueryInfoRequest;
import com.hierynomus.mssmb2.messages.SMB2QueryInfoRequest.SMB2QueryInfoType;
import com.hierynomus.mssmb2.messages.SMB2QueryInfoResponse;
import com.hierynomus.mssmb2.messages.SMB2ReadRequest;
import com.hierynomus.mssmb2.messages.SMB2ReadResponse;
import com.hierynomus.mssmb2.messages.SMB2SetInfoRequest;
import com.hierynomus.mssmb2.messages.SMB2SetInfoRequest.SMB2InfoType;
import com.hierynomus.mssmb2.messages.SMB2TreeConnectRequest;
import com.hierynomus.mssmb2.messages.SMB2WriteRequest;
import com.hierynomus.mssmb2.messages.SMB2WriteResponse;
import com.hierynomus.protocol.transport.TransportException;
import com.hierynomus.smb.SMBBuffer;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.auth.NtlmAuthenticator;
import com.hierynomus.smbj.common.SmbPath;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.connection.NegotiatedProtocol;
import com.hierynomus.smbj.event.SMBEvent;
import com.hierynomus.smbj.event.SMBEventBus;
import com.hierynomus.smbj.io.ArrayByteChunkProvider;
import com.hierynomus.smbj.server.ServerList;
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException;
import com.hierynomus.smbj.session.Session;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.engio.mbassy.bus.BusRuntime;
import net.engio.mbassy.bus.IMessagePublication;
import net.engio.mbassy.bus.common.PubSubSupport;

/**
 * A connection to an SMB server (version 2 or 3), signed in. Any number of threads can use it, and a request doesn't
 * wait for the one before. smbj makes and reads the messages, and signs or encrypts them.
 */
final class SmbLink implements Closeable {
    static final long OVERFLOW = 0x80000005L, NO_MORE_FILES = 0x80000006L, STOPPED_ON_LINK = 0x8000002DL,
        BAD_VALUE = 0xC000000DL, NO_SUCH_FILE = 0xC000000FL, END = 0xC0000011L, DENIED = 0xC0000022L,
        BAD_NAME = 0xC0000033L, NO_FILE = 0xC0000034L, COLLISION = 0xC0000035L, NO_PATH = 0xC000003AL,
        BAD_PATH = 0xC000003BL, IN_USE = 0xC0000043L, QUOTA = 0xC0000044L, LOCKED = 0xC0000054L, GOING = 0xC0000056L,
        NO_RIGHT = 0xC0000061L, FULL = 0xC000007FL, READ_ONLY = 0xC00000A2L, IS_FOLDER = 0xC00000BAL,
        NO_SHARE = 0xC00000CCL, TOO_MANY = 0xC00000D0L, OTHER_DEVICE = 0xC00000D4L, NOT_EMPTY = 0xC0000101L,
        NO_FOLDER = 0xC0000103L, LONG_NAME = 0xC0000106L, CANT_DELETE = 0xC0000121L, ELSEWHERE = 0xC0000257L,
        TOO_LARGE = 0xC0000904L;

    /** The share, the session or the whole connection is gone. */
    private static final Set<Long> GONE = Set.of(0xC00000C9L, 0xC0000203L, 0xC000035CL, 0xC000020CL, 0xC0000128L);
    private static final Set<Long> WRONG = Set.of(0xC000006DL, 0xC0000064L, 0xC000006AL);

    /** After this time without a byte from the server, a small question checks whether it is still there. */
    private static final long ASK = 7_000;
    private static final int LIST = 256 << 10;

    /** What the server had against a request. */
    static final class Refused extends IOException {
        final long code;

        Refused(long code) {
            super("0x" + Long.toHexString(code));
            this.code = code;
        }
    }

    /** What a server says about a file or a folder. */
    static class Entry {
        private static final int FOLDER = 0x10, LINK = 0x400;
        private static final long BEFORE_1970 = 11_644_473_600_000L;

        final int attributes;
        final long size;
        /** In milliseconds, or -1. */
        final long modified;

        Entry(int attributes, long size, long time) {
            this.attributes = attributes;
            this.size = size;
            modified = time <= 0 ? -1 : time / 10_000 - BEFORE_1970;
        }

        boolean folder() {
            return (attributes & FOLDER) != 0;
        }

        /** Something that stands for something else. {@link #link(int)} says whether it is a link. */
        boolean special() {
            return (attributes & LINK) != 0;
        }

        /** Symlinks, junctions, and folders on other servers. Files that a cloud keeps, for example, are no links. */
        static boolean link(int tag) {
            return tag == 0xA000000C || tag == 0xA0000003 || tag == 0xA000000A;
        }

        static long time(long millis) {
            return (millis + BEFORE_1970) * 10_000;
        }
    }

    /** A file or a folder that is open on the server. */
    static final class Opened extends Entry {
        private final long tree;
        private final SMB2FileId id;

        private Opened(long tree, SMB2CreateResponse r, ByteBuffer b, int at) {
            super(b.getInt(at + 56), b.getLong(at + 48), b.getLong(at + 24));
            this.tree = tree;
            id = r.getFileId();
        }
    }

    /** One line of a list. */
    interface Taker {
        void item(String name, Entry entry, boolean link) throws IOException;
    }

    /** A request on its way. */
    private class Call extends Piece {
        private final SMB2Packet request;
        private final long since = System.nanoTime();
        final List<Future<SMB2Packet>> answers = new ArrayList<>(1);
        private volatile boolean sent;

        Call(SMB2Packet request) {
            this.request = request;
        }

        void send() throws TransportException {
            send(request);
        }

        void send(SMB2Packet p) throws TransportException {
            Future<SMB2Packet> f = session.send(p);
            synchronized (bell) {
                answers.add(f);
            }
        }

        @Override
        boolean there() {
            synchronized (bell) {
                boolean all = sent;
                for (Future<SMB2Packet> f : answers) all &= f.isDone();
                return all || !wire.isConnected();
            }
        }

        void await(Stop stop, int limit) throws IOException {
            Runnable ring = SmbLink.this::ring;
            if (!there()) stop.onStop(ring);
            boolean done = false;
            try {
                while (!done) {
                    stop.check();
                    long now = System.nanoTime();
                    long silent = (now - Math.max(since, wire.heard)) / 1_000_000;
                    if (silent > Wire.ANSWER || (now - since) / 1_000_000 > limit) wire.end(new SocketTimeoutException());
                    else if (silent > ASK) knock();
                    synchronized (bell) {
                        if (!there() && !stop.stopped()) bell.wait(500);
                        done = there();
                    }
                }
                if (!sent) throw wire.lost();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new StoppedException();
            } finally {
                stop.forget(ring);
                if (!done) drop();
            }
        }

        SMB2Packet of(Future<SMB2Packet> f) throws IOException {
            // For smbj, an answer that is an error isn't done.
            if (!f.isDone()) throw wire.lost();
            SMB2Packet p;
            try {
                p = f.get();
            } catch (ExecutionException e) {
                throw wire.lost();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new StoppedException();
            }
            long code = p.getHeader().getStatusCode();
            if (GONE.contains(code)) {
                close();
                throw wire.lost();
            }
            if (!p.isSuccess()) throw new Refused(code);
            return p;
        }

        /** Throws {@link Refused} if the server didn't do it. */
        SMB2Packet of(Stop stop, int limit) throws IOException {
            await(stop, limit);
            return of(answers.get(0));
        }

        @Override
        void get(Stop stop) throws IOException {
            of(stop, Wire.SLOW);
        }

        /** What the server opens for somebody who is gone has to be closed again. */
        @Override
        void drop() {
            if (!(request instanceof SMB2CreateRequest)) return;
            synchronized (bell) {
                if (!there()) {
                    orphans.add(this);
                    return;
                }
            }
            shut();
        }

        private void shut() {
            try {
                if (answers.isEmpty()) return;
                SMB2CreateResponse r = (SMB2CreateResponse) of(answers.get(0));
                ask(new Close(dialect, id, request.getHeader().getTreeId(), r.getFileId()));
            } catch (IOException e) {
                // Then nothing was opened, or the server closes it with the connection.
            }
        }
    }

    private final class Download extends Call {
        Download(SMB2Packet request) {
            super(request);
        }

        @Override
        void get(Stop stop) throws IOException {
            try {
                bytes = ((SMB2ReadResponse) of(stop, Wire.SLOW)).getData();
                length = bytes.length;
            } catch (Refused e) {
                if (e.code != END) throw e;
                length = 0;
            }
        }
    }

    /** Goes out in several requests when the server takes only little at once. */
    private final class Upload extends Call {
        private final Opened file;
        private final ArrayByteChunkProvider data;
        private final List<Integer> lengths = new ArrayList<>(1);

        Upload(Opened file, ArrayByteChunkProvider data) {
            super(null);
            this.file = file;
            this.data = data;
        }

        @Override
        void send() throws TransportException {
            while (data.isAvailable()) {
                send(new SMB2WriteRequest(dialect, file.id, id, file.tree, data, write));
                lengths.add(data.getLastWriteSize());
            }
        }

        @Override
        void get(Stop stop) throws IOException {
            await(stop, Wire.SLOW);
            for (int i = 0; i < lengths.size(); i++) {
                int n = ((SMB2WriteResponse) of(answers.get(i))).getBytesWritten();
                if (n != lengths.get(i)) throw new Refused(FULL);
            }
        }

        @Override
        void drop() {
        }
    }

    /** Asks for nothing but the closing. smbj's own also wants the attributes, which Samba logs as a fault for a pipe. */
    private static final class Close extends SMB2Close {
        private final SMB2FileId file;

        Close(SMB2Dialect dialect, long session, long tree, SMB2FileId file) {
            super(dialect, session, tree, file);
            this.file = file;
        }

        @Override
        protected void writeTo(SMBBuffer b) {
            b.putUInt16(structureSize);
            b.putUInt16(0);
            b.putReserved4();
            file.write(b);
        }
    }

    /** smbj tells its parts about the end of a session over this. Here, nobody listens. */
    private static final class Silence implements PubSubSupport<SMBEvent> {
        @Override
        public void subscribe(Object listener) {
        }

        @Override
        public boolean unsubscribe(Object listener) {
            return true;
        }

        @Override
        public IMessagePublication publish(SMBEvent event) {
            return null;
        }

        @Override
        public BusRuntime getRuntime() {
            return null;
        }
    }

    private final Object bell = new Object();
    private final Deque<Call> queue = new ArrayDeque<>();
    private final Set<Call> orphans = new HashSet<>();
    private final Map<String, Long> trees = new ConcurrentHashMap<>();
    private final String host;
    private final Session session;
    private final SMB2Dialect dialect;
    private final long id;
    private SmbWire wire;
    private boolean sending;
    private volatile long knocked;
    /** How much one request may read or write. */
    final int read;
    final int write;

    /** @param known whether this server has answered before */
    SmbLink(Server server, Secrets secrets, boolean known, Stop stop) throws IOException {
        String user = server.user;
        String domain = server.domain;
        int slash = user.indexOf('\\');
        if (slash >= 0) {
            domain = user.substring(0, slash);
            user = user.substring(slash + 1);
        }
        boolean account = !user.isEmpty();
        char[] password = account ? NetSource.password(server, secrets) : null;
        host = name(Wire.plain(server.host));
        Socket socket = Wire.connect(server, stop);
        boolean good = false;
        try (Wire.Hold h = new Wire.Hold(stop, socket)) {
            Connection connection = new Connection(config(socket, account), null, new SMBEventBus(new Silence()), new ServerList());
            // Otherwise smbj would try to sign off on a connection that has just broken.
            connection.lease();
            connection.connect(socket.getInetAddress().getHostAddress(), socket.getPort());
            if (server.encrypt && !connection.getConnectionContext().supportsEncryption()) throw unencrypted(server);
            session = connection.authenticate(account ? new AuthenticationContext(user, password, domain) : AuthenticationContext.guest());
            id = session.getSessionId();
            // Many servers take an unknown user for a guest, whose connection is neither signed nor encrypted.
            if (account && (session.isGuest() || session.isAnonymous())) throw Question.password(server, true);
            // In SMB 2, smbj would sign for a guest as well, with a key that the server doesn't have.
            if (!account) session.getSessionContext().setSessionKey(null);
            boolean sealed = session.shouldEncryptData();
            if (server.encrypt && !sealed) throw unencrypted(server);
            wire.sealed = sealed;
            NegotiatedProtocol p = connection.getNegotiatedProtocol();
            dialect = p.getDialect();
            int most = connection.getConnectionContext().supportsMultiCredit() ? 256 << 10 : 64 << 10;
            read = Math.max(4096, Math.min(most, p.getMaxReadSize()));
            write = Math.max(4096, Math.min(most, p.getMaxWriteSize()));
            good = true;
        } catch (SourceException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            stop.check();
            throw refused(server, account, known, e);
        } finally {
            if (!good) {
                if (wire != null) wire.disconnect();
                Wire.quiet(socket);
            }
        }
    }

    private SmbConfig config(Socket socket, boolean account) {
        SmbConfig.Builder b = SmbConfig.builder()
            .withTransportLayerFactory((handlers, config) -> wire = new SmbWire(socket, handlers, this::arrived))
            .withSecurityProvider(new SmbCiphers())
            .withAuthenticators(Collections.singletonList(new NtlmAuthenticator.Factory()))
            .withSigningRequired(account)
            // Guests have no key for it. Samba would take the offer, and then end their connection.
            .withEncryptData(account)
            .withDirectoryLeasingEnabled(false)
            .withTimeout(Wire.ANSWER, TimeUnit.MILLISECONDS);
        b.withNtlmConfig().withWorkstationName("ANDROID");
        return b.build();
    }

    /** How an address of IPv6 is written in the path of a share, where a colon can't be. */
    private static String name(String host) {
        return host.indexOf(':') < 0 ? host : host.replace(':', '-').replace('%', 's') + ".ipv6-literal.net";
    }

    private static Question unencrypted(Server server) {
        return Question.settings(server, server.hasAccount()
            ? "This server can't encrypt the connection, and its settings here ask for that."
            : "Only a connection with a user name can be encrypted, and the settings here ask for that.");
    }

    /** Why there is no connection. The text of smbj's errors can have the user's name, so it stays out. */
    private IOException refused(Server server, boolean account, boolean known, Exception e) {
        if (e instanceof SMBApiException) {
            long code = ((SMBApiException) e).getStatusCode();
            if (WRONG.contains(code)) return account ? Question.password(server, true) : needsAccount(server);
            return signIn(server, account, code);
        }
        // The server takes an unknown user for a guest.
        if (e instanceof SMB2GuestSigningRequiredException) return account ? Question.password(server, true) : needsAccount(server);
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof TimeoutException || t instanceof SocketTimeoutException) return new SocketTimeoutException();
            if (t instanceof SMB1NotSupportedException) return old();
        }
        if (wire != null && wire.refused()) return known ? new EOFException() : old();
        return new IOException("The sign-in failed.");
    }

    private static SourceException old() {
        return new SourceException(Kind.UNSUPPORTED,
            "This server doesn't answer to SMB 2 or 3. SMB 1 isn't safe, so this app doesn't use it.");
    }

    private static Question needsAccount(Server server) {
        return Question.settings(server, "This server lets nobody in without a user name and password.");
    }

    private static IOException signIn(Server server, boolean account, long code) {
        switch ((int) code) {
            case 0xC0000234: return new SourceException(Kind.DENIED, "The server has locked this user name after too many wrong passwords.");
            case 0xC0000072: return account ? new SourceException(Kind.DENIED, "This user name is switched off on the server.") : needsAccount(server);
            case 0xC0000193: return new SourceException(Kind.DENIED, "This user name has expired on the server.");
            case 0xC0000071:
            case 0xC0000224: return new SourceException(Kind.DENIED, "The password has expired. Set a new one on the server first.");
            case 0xC000006E:
            case 0xC000006F:
            case 0xC0000070:
            case 0xC000015B:
            case 0xC0000022: return account ? new SourceException(Kind.DENIED, "The server doesn't let this user name in over the network.") : needsAccount(server);
            case 0xC00000BB: return old();
            case 0xC00000D0: return new SourceException(Kind.OFFLINE, "The server takes no more connections at the moment.");
            default: return new SourceException(Kind.DENIED, "The server refused the sign-in.");
        }
    }

    private void ring() {
        synchronized (bell) {
            bell.notifyAll();
        }
    }

    private void arrived() {
        List<Call> late = null;
        synchronized (bell) {
            bell.notifyAll();
            for (Call c : orphans) {
                if (!c.there()) continue;
                if (late == null) late = new ArrayList<>();
                late.add(c);
            }
            if (late != null) orphans.removeAll(late);
        }
        if (late != null) for (Call c : late) c.shut();
    }

    private Call ask(SMB2Packet p) throws IOException {
        return ask(new Call(p));
    }

    private Call ask(Call c) throws IOException {
        if (!wire.isConnected()) throw wire.lost();
        synchronized (queue) {
            queue.add(c);
            if (sending) return c;
            sending = true;
        }
        Wire.WORK.execute(this::drain);
        return c;
    }

    private void drain() {
        while (true) {
            Call c;
            synchronized (queue) {
                c = queue.peek();
                if (c == null) {
                    sending = false;
                    return;
                }
            }
            long begin = System.nanoTime();
            try {
                c.send();
                synchronized (bell) {
                    c.sent = true;
                    bell.notifyAll();
                }
                synchronized (queue) {
                    queue.poll();
                }
            } catch (IOException | RuntimeException e) {
                // smbj waits for five seconds until the server takes more requests. Everything else is the end.
                if (wire.isConnected() && e instanceof RuntimeException && System.nanoTime() - begin > 4_000_000_000L) continue;
                wire.end(e);
                return;
            }
        }
    }

    /** Asks the server for a sign of life. */
    private void knock() {
        long now = System.nanoTime();
        if ((now - knocked) / 1_000_000 < ASK) return;
        knocked = now;
        SMB2Echo echo = new SMB2Echo(dialect);
        echo.getHeader().setSessionId(id);
        Wire.WORK.execute(() -> {
            try {
                ask(echo);
            } catch (IOException e) {
                // Those who wait notice it themselves.
            }
        });
    }

    boolean works() {
        return wire.isConnected();
    }

    /** Whether the server still answers. */
    boolean answers(Stop stop) throws IOException {
        SMB2Echo echo = new SMB2Echo(dialect);
        echo.getHeader().setSessionId(id);
        ask(echo).get(stop);
        return true;
    }

    /** Signs in to a share. */
    private long tree(String share, Stop stop) throws IOException {
        String key = share.toLowerCase(Locale.ROOT);
        Long known = trees.get(key);
        if (known != null) return known;
        SMB2Packet p = ask(new SMB2TreeConnectRequest(dialect, new SmbPath(host, share), id)).of(stop, Wire.ANSWER);
        long tree = p.getHeader().getTreeId();
        trees.put(key, tree);
        return tree;
    }

    /** @param path with backslashes, and empty for the share itself */
    Opened open(String share, String path, Set<AccessMask> access, SMB2CreateDisposition how, Set<SMB2CreateOptions> options, Stop stop) throws IOException {
        long tree = tree(share, stop);
        SMB2CreateResponse r = (SMB2CreateResponse) ask(new SMB2CreateRequest(dialect, id, tree, SMB2ImpersonationLevel.Impersonation, access,
            EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL), SMB2ShareAccess.ALL, how, options, new SmbPath(host, share, path))).of(stop, Wire.SLOW);
        return new Opened(tree, r, ByteBuffer.wrap(r.getBuffer().array()).order(ByteOrder.LITTLE_ENDIAN), r.getHeader().getHeaderStartPosition() + 64);
    }

    /** Closes it without waiting for the answer. */
    void close(Opened file) {
        try {
            ask(new Close(dialect, id, file.tree, file.id));
        } catch (IOException e) {
            // It was closed with the connection.
        }
    }

    /** Closes it, and returns when that is done. */
    void close(Opened file, Stop stop) throws IOException {
        ask(new Close(dialect, id, file.tree, file.id)).of(stop, Wire.SLOW);
    }

    Piece read(Opened file, long position, int length) throws IOException {
        return ask(new Download(new SMB2ReadRequest(dialect, file.id, id, file.tree, position, length)));
    }

    /** The bytes stay as they are until the answer is there. */
    Piece write(Opened file, long position, byte[] bytes, int length) throws IOException {
        return ask(new Upload(file, new ArrayByteChunkProvider(bytes, 0, length, position)));
    }

    /** Waits until everything is on the server's disk. */
    void flush(Opened file, Stop stop) throws IOException {
        ask(new SMB2Flush(dialect, file.id, id, file.tree)).of(stop, Wire.LONG);
    }

    void list(Opened folder, Taker taker, Stop stop) throws IOException {
        while (true) {
            byte[] b;
            try {
                b = ((SMB2QueryDirectoryResponse) ask(new SMB2QueryDirectoryRequest(dialect, id, folder.tree, folder.id,
                    FileInformationClass.FileFullDirectoryInformation, EnumSet.noneOf(SMB2QueryDirectoryFlags.class), 0, "*",
                    LIST)).of(stop, Wire.SLOW)).getOutputBuffer();
            } catch (Refused e) {
                if (e.code == NO_MORE_FILES || e.code == NO_SUCH_FILE) return;
                throw e;
            }
            if (b == null || b.length == 0) return;
            names(b, taker);
        }
    }

    /** Reads a part of a list: [MS-FSCC] 2.4.15, FileFullDirectoryInformation. */
    static void names(byte[] bytes, Taker taker) throws IOException {
        int head = 68;
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int at = 0;;) {
            if (at > bytes.length - head) throw broken();
            int next = b.getInt(at), length = b.getInt(at + 60);
            if (length < 0 || length > bytes.length - at - head || next != 0 && (next < head || next > bytes.length - at)) throw broken();
            Entry e = new Entry(b.getInt(at + 56), b.getLong(at + 40), b.getLong(at + 24));
            taker.item(text(bytes, at + head, length), e, e.special() && Entry.link(b.getInt(at + 64)));
            if (next == 0) return;
            at += next;
        }
    }

    /** Keeps halves of characters, which Java's own conversion would replace. */
    static String text(byte[] bytes, int from, int length) {
        char[] c = new char[length / 2];
        for (int i = 0; i < c.length; i++) c[i] = (char) (bytes[from + 2 * i] & 0xff | bytes[from + 2 * i + 1] << 8);
        return new String(c);
    }

    static IOException broken() {
        return new IOException("An answer of the server is broken.");
    }

    /** What the server knows about an open file, at least this many bytes. */
    ByteBuffer info(Opened file, FileInformationClass what, int length, Stop stop) throws IOException {
        return data(ask(new SMB2QueryInfoRequest(dialect, id, file.tree, file.id, SMB2QueryInfoType.SMB2_0_INFO_FILE, what, null, null, null)), length, stop);
    }

    ByteBuffer diskInfo(Opened file, FileSystemInformationClass what, int length, Stop stop) throws IOException {
        return data(ask(new SMB2QueryInfoRequest(dialect, id, file.tree, file.id, SMB2QueryInfoType.SMB2_0_INFO_FILESYSTEM, null, what, null, null)), length, stop);
    }

    private static ByteBuffer data(Call c, int length, Stop stop) throws IOException {
        byte[] b = ((SMB2QueryInfoResponse) c.of(stop, Wire.SLOW)).getOutputBuffer();
        if (b == null || b.length < length) throw broken();
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    void set(Opened file, FileInformationClass what, byte[] value, Stop stop) throws IOException {
        ask(new SMB2SetInfoRequest(dialect, id, file.tree, SMB2InfoType.SMB2_0_INFO_FILE, file.id, what, null, value)).of(stop, Wire.SLOW);
    }

    /** One of the calls that a server has for special things. What it answers can be null. */
    byte[] control(Opened file, long code, byte[] data, int most, Stop stop) throws IOException {
        SMB2IoctlResponse r = (SMB2IoctlResponse) ask(new SMB2IoctlRequest(dialect, id, file.tree, code, file.id,
            new ArrayByteChunkProvider(data, 0), true, most)).of(stop, Wire.LONG);
        // smbj takes this one for a yes, because the answer has the server's limits.
        if (r.getHeader().getStatusCode() == BAD_VALUE) throw new Refused(BAD_VALUE);
        return r.getOutputBuffer();
    }

    @Override
    public void close() {
        wire.disconnect();
    }
}
