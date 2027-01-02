package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.util.Map;
import java.util.Set;

/** WebDAV against Apache, nginx and rclone. */
public final class DavServersTest {
    private static Server server(int port, Server.Safety safety, String base) {
        Server server = Servers.server(Server.Kind.WEBDAV, port, safety);
        server.base = base;
        return server;
    }

    private static DavSource source(Server server) {
        return new DavSource(server, Servers.LOGINS);
    }

    private static void all(Server server, boolean broken, NetContract.Limits limits) throws Exception {
        if (!Servers.there(server.port)) return;
        try (Proxy proxy = new Proxy(Servers.HOST, server.port, false)) {
            NetContract.all(through -> source(Servers.through(server, through)), broken ? proxy : null, "", limits);
        }
        try (DavSource s = source(server)) {
            NetContract.files(s, "", limits);
            NetContract.links(s, "", limits);
            that(s.connections() <= 6, "connections: " + s.connections());
        }
    }

    private static NetContract.Limits noLinks() {
        NetContract.Limits limits = new NetContract.Limits();
        limits.noLinks = true;
        return limits;
    }

    private static Server trusted(Server server) {
        try (DavSource s = source(server)) {
            Servers.asks(Question.Ask.CERTIFICATE, () -> s.stat("/", Stop.NEVER)).accept(server);
        }
        return server;
    }

    @Test(seconds = 900)
    public void apache() throws Exception {
        all(server(8081, Server.Safety.NONE, "/dav"), true, noLinks());
    }

    @Test(seconds = 900)
    public void apacheWithDigest() throws Exception {
        all(server(8081, Server.Safety.NONE, "/digest/"), true, noLinks());
    }

    @Test(seconds = 900)
    public void apacheWithTls() throws Exception {
        if (!Servers.there(8444)) return;
        all(trusted(server(8444, Server.Safety.TLS, "/dav/")), false, noLinks());
    }

    @Test(seconds = 900)
    public void nginx() throws Exception {
        NetContract.Limits limits = new NetContract.Limits();
        limits.hides = true;
        all(server(8082, Server.Safety.NONE, "/"), true, limits);
    }

    @Test(seconds = 900)
    public void rclone() throws Exception {
        all(server(8083, Server.Safety.NONE, "/"), true, noLinks());
    }

    @Test(seconds = 900)
    public void nextcloud() throws Exception {
        if (!Servers.there(8085)) return;
        Server server = server(8085, Server.Safety.NONE, "/remote.php/dav/files/tester");
        try (Proxy proxy = new Proxy(Servers.HOST, 8085, false)) {
            NetContract.all(through -> source(Servers.through(server, through)), proxy, "",
                NetContract.Limits.names("\\", "\\"));
        }
        try (DavSource s = source(server)) {
            that(!s.can().contains(Can.SET_TIME), "nobody knows yet whether it takes times");
            NetContract.write(s, "/time.txt", new byte[] {1}, true);
            long now = s.stat("/time.txt", Stop.NEVER).modified;
            that(Math.abs(now - System.currentTimeMillis()) < 60_000, "the time of a new file: " + now);
            that(s.can().contains(Can.SET_TIME), "it takes times");
            s.setTime("/time.txt", 1_400_000_000_000L, Stop.NEVER);
            same(1_400_000_000_000L, s.stat("/time.txt", Stop.NEVER).modified, "the time");
            s.delete("/time.txt", Stop.NEVER);
        }
    }

    @Test(seconds = 60)
    public void copiesWithoutTheWayThroughTheDevice() throws Exception {
        for (Server server : new Server[] {server(8081, Server.Safety.NONE, "/dav"), server(8082, Server.Safety.NONE, "/"),
                server(8083, Server.Safety.NONE, "/"), server(8085, Server.Safety.NONE, "/remote.php/dav/files/tester")}) {
            if (!Servers.there(server.port)) continue;
            String top = "/copies " + System.nanoTime(), from = top + "/100% Ärger & 😀 #1.bin", to = top + "/in/the cöpy + 1.bin";
            byte[] data = SourceContract.bytes(3_000_000, 11);
            try (DavSource s = source(server)) {
                that(s.can().contains(Can.COPY_INSIDE), "port " + server.port);
                s.makeFolder(top, Stop.NEVER);
                s.makeFolder(top + "/in", Stop.NEVER);
                NetContract.write(s, from, data, false);
                that(s.copyInside(from, to, Stop.NEVER), "port " + server.port);
                same(data, SourceContract.read(s, to), "the copy, port " + server.port);
                same(data, SourceContract.read(s, from), "the file itself, port " + server.port);
                fails(Kind.EXISTS, () -> s.copyInside(from, to, Stop.NEVER));
                fails(Kind.NOT_FOUND, () -> s.copyInside(top + "/nothing", top + "/x", Stop.NEVER));
                fails(Kind.NOT_FOUND, () -> s.copyInside(from, top + "/nothing/x", Stop.NEVER));
                same(false, s.copyInside(top + "/in", top + "/out", Stop.NEVER), "a folder");
                same(Set.of("in", FilePath.name(from)), SourceContract.list(s, top).keySet());
                same(Set.of(FilePath.name(to)), SourceContract.list(s, top + "/in").keySet());
                NetContract.Limits limits = new NetContract.Limits();
                limits.hides = server.port == 8082;
                NetContract.clear(s, top, limits);
            }
        }
    }

    /** Somebody moves a folder away, and only its visible files come along. {@link HiddenTest} has the same without a real server. */
    @Test
    public void hiddenFilesKeepTheirFolder() throws Exception {
        for (Server server : new Server[] {server(8081, Server.Safety.NONE, "/dav"), server(8082, Server.Safety.NONE, "/"), server(8083, Server.Safety.NONE, "/")}) {
            if (!Servers.there(server.port)) continue;
            String top = "/hidden " + System.nanoTime(), save = top + "/.save.dat";
            byte[] data = SourceContract.bytes(1000, 12);
            try (DavSource s = source(server)) {
                s.makeFolder(top, Stop.NEVER);
                NetContract.write(s, top + "/rom.bin", data, false);
                NetContract.write(s, save, data, false);
                for (FileItem i : SourceContract.list(s, top).values()) if (!i.path.equals(save)) s.delete(i.path, Stop.NEVER);
                fails(server.port == 8082 ? Kind.UNSUPPORTED : Kind.EXISTS, () -> s.delete(top, Stop.NEVER));
                same(data, SourceContract.read(s, save), "port " + server.port);
                s.removeFolder(top, Stop.NEVER);
                same(null, s.stat(save, Stop.NEVER), "A server that deletes everything in a folder, port " + server.port);
            }
        }
    }

    @Test
    public void aRedirectInsideTheServer() throws Exception {
        if (!Servers.there(8081)) return;
        try (DavSource s = source(server(8081, Server.Safety.NONE, "/moved"))) {
            Map<String, FileItem> all = SourceContract.list(s, "/");
            that(all.containsKey("random.bin"), "the folder behind the redirect: " + all.keySet());
        }
    }

    @Test
    public void noWebDavThere() throws Exception {
        if (!Servers.there(8081)) return;
        try (DavSource s = source(server(8081, Server.Safety.NONE, "/dav/nothing"))) {
            fails(Kind.NOT_FOUND, () -> s.stat("/", Stop.NEVER));
        }
        try (DavSource s = source(server(8081, Server.Safety.NONE, "/"))) {
            fails(Kind.UNSUPPORTED, () -> s.stat("/", Stop.NEVER));
        }
        if (!Servers.there(2121)) return;
        try (DavSource s = source(server(2121, Server.Safety.NONE, "/"))) {
            fails(Kind.UNSUPPORTED, () -> s.stat("/", Stop.NEVER));
        }
    }

    @Test
    public void aServerWithoutTlsGetsNoPassword() throws Exception {
        for (int port : new int[] {8081, 8082, 8083}) {
            if (!Servers.there(port)) continue;
            try (Proxy proxy = new Proxy(Servers.HOST, port, false); DavSource s = source(Servers.through(server(port, Server.Safety.TLS, "/"), proxy))) {
                Servers.asks(Question.Ask.SETTINGS, () -> s.stat("/", Stop.NEVER));
                same(1, proxy.connections.get(), "connections to port " + port);
            }
        }
    }

    @Test
    public void nothingConnectsBeforeTheQuestionAboutProtection() throws Exception {
        if (!Servers.there(8081)) return;
        try (Proxy proxy = new Proxy(Servers.HOST, 8081, false)) {
            Server server = Servers.through(server(8081, Server.Safety.NONE, "/dav"), proxy);
            server.plainAccepted = false;
            try (DavSource s = source(server)) {
                Servers.asks(Question.Ask.UNPROTECTED, () -> s.stat("/", Stop.NEVER)).accept(server);
                same(0, proxy.connections.get(), "connections before the yes");
            }
            try (DavSource s = source(server)) {
                s.stat("/", Stop.NEVER);
                same(1, proxy.connections.get(), "connections after the yes");
            }
        }
    }

    @Test
    public void wrongAndMissingPassword() throws Exception {
        if (!Servers.there(8081)) return;
        for (String base : new String[] {"/dav", "/digest"}) {
            Server server = server(8081, Server.Safety.NONE, base);
            try (DavSource s = new DavSource(server, Servers.logins("not this one", null, null))) {
                Question q = Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/", Stop.NEVER));
                that(!q.getMessage().contains("not this one"), "the message has no password");
            }
            try (DavSource s = new DavSource(server, Servers.logins(null, null, null))) {
                Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/", Stop.NEVER));
            }
            server.user = "";
            try (DavSource s = source(server)) {
                fails(Kind.SIGN_IN, () -> s.stat("/", Stop.NEVER));
            }
        }
    }
}
