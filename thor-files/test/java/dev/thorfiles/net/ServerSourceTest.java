package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

/** A server as the app keeps it: silent until somebody uses it, and still the same after its settings have changed. */
public final class ServerSourceTest {
    /** Every open socket of this process, or null where nobody can tell. */
    private static Set<String> sockets() throws IOException {
        File[] all = new File("/proc/self/fd").listFiles();
        if (all == null) return null;
        Set<String> sockets = new TreeSet<>();
        for (File f : all) {
            try {
                String to = Files.readSymbolicLink(f.toPath()).toString();
                if (to.startsWith("socket:")) sockets.add(to);
            } catch (IOException e) {
                // It was closed in the meantime.
            }
        }
        return sockets;
    }

    @Test
    public void nothingConnectsBeforeTheFirstCall() throws Exception {
        try (ServerSocket door = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            door.setSoTimeout(300);
            Set<String> before = sockets();
            List<FileSource> all = new ArrayList<>();
            for (Server.Kind kind : Server.Kind.values()) {
                for (Server.Safety safety : Server.Safety.values()) {
                    Server s = Server.create(kind);
                    s.host = "127.0.0.1";
                    s.port = door.getLocalPort();
                    s.user = "anna";
                    s.safety = safety;
                    s.start = "/Files";
                    ServerSource source = new ServerSource(s, Servers.LOGINS);
                    all.add(source);
                    same(s.id, source.id());
                    same("127.0.0.1", source.name());
                    source.can();
                    source.volume("/Files/a");
                    same(null, source.watch("/Files", () -> { }));
                    source.busy().close();
                    source.use(s);
                    source.disconnect();
                    that(!source.connected(), "No connection");
                }
            }
            fails(SocketTimeoutException.class, door::accept);
            if (before != null) {
                Set<String> after = sockets();
                after.removeAll(before);
                same(new TreeSet<String>(), after, "New sockets");
            }
            // And with the first call there is one.
            Thread call = new Thread(() -> {
                try {
                    all.get(0).list("/", i -> { }, Stop.NEVER);
                } catch (IOException e) {
                    // Nobody answers there.
                }
            });
            call.start();
            door.accept().close();
            call.join();
            for (FileSource s : all) s.close();
        }
    }

    @Test
    public void newSettingsCountFromTheNextCall() throws Exception {
        if (!Servers.there(2121)) return;
        Server s = Servers.server(Server.Kind.FTP, 1, Server.Safety.NONE);
        AtomicReference<String> password = new AtomicReference<>("not this one");
        ServerSource source = new ServerSource(s, new Logins() {
            @Override
            public char[] password(Server server) {
                return password.get().toCharArray();
            }

            @Override
            public byte[] key(Server server) {
                return null;
            }

            @Override
            public char[] keyPassword(Server server) {
                return null;
            }
        });
        fails(SourceException.Kind.OFFLINE, () -> source.stat("/", Stop.NEVER));
        s.port = 2121;
        fails(SourceException.Kind.OFFLINE, () -> source.stat("/", Stop.NEVER));
        source.use(s);
        Servers.asks(Question.Ask.PASSWORD, () -> source.stat("/", Stop.NEVER));
        password.set(Servers.PASSWORD);
        source.use(s);
        that(source.stat("/", Stop.NEVER).folder, "It works now");
        that(source.connected(), "It is connected");

        String home = source.home(Stop.NEVER), file = (home.equals("/") ? "" : home) + "/edit " + System.nanoTime() + ".bin";
        byte[] text = new byte[3_000_000];
        for (int i = 0; i < text.length; i++) text[i] = (byte) (i * 7 + i / 251);
        try (FileSink sink = source.write(file, text.length, false, Stop.NEVER)) {
            sink.write(text, 0, 1_000_000);
            s.name = "Another name";
            source.use(s);
            same("Another name", source.name());
            sink.write(text, 1_000_000, 2_000_000);
            sink.commit();
        }
        try (SeekableByteChannel in = source.open(file, Stop.NEVER)) {
            ByteBuffer got = ByteBuffer.allocate(text.length + 1);
            in.read(got);
            source.use(s);
            while (in.read(got) >= 0) that(got.hasRemaining(), "Not more than was written");
            same(text.length, got.position());
            for (int i = 0; i < text.length; i++) if (got.get(i) != text[i]) that(false, "Byte " + i);
        }
        source.delete(file, Stop.NEVER);
        source.disconnect();
        that(!source.connected(), "Everything is closed");
        that(source.stat("/", Stop.NEVER).folder, "And the next call opens it again");
        source.close();
        fails(SourceException.Kind.OFFLINE, () -> source.stat("/", Stop.NEVER));
    }
}
