package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** FTP with and without TLS, against vsftpd, ProFTPD and Pure-FTPd. */
public final class FtpServersTest {
    private static Server server(int port, Server.Safety safety) {
        return Servers.server(Server.Kind.FTP, port, safety);
    }

    private static FtpSource source(Server server) {
        return new FtpSource(server, Servers.LOGINS);
    }

    private static void plain(int port, NetContract.Limits limits) throws Exception {
        if (!Servers.there(port)) return;
        Server server = server(port, Server.Safety.NONE);
        try (Proxy proxy = new Proxy(Servers.HOST, port, true)) {
            NetContract.all(through -> source(Servers.through(server, through)), proxy, "", limits);
        }
        // Asks for the links before any list, when nothing is known about them yet.
        try (FtpSource s = source(server)) {
            for (String link : new String[] {"/link to folder", "/A folder with spaces"}) {
                FileItem item = s.stat(link, Stop.NEVER);
                same(link.startsWith("/link"), item.link, link);
                same(!item.link, item.folder, link);
            }
        }
        try (FtpSource s = source(server)) {
            NetContract.files(s, "", limits);
            NetContract.links(s, "", limits);
            Map<String, FileItem> all = SourceContract.list(s, "/");
            that(all.containsKey("latin-\udce4.txt"), "a name that isn't UTF-8, in " + all.keySet());
            same(1, SourceContract.read(s, "/latin-\udce4.txt").length, "its content");
            same("/", s.home(Stop.NEVER), "home");
            that(s.connections() <= 4, "connections: " + s.connections());
        }
    }

    /** Says yes to the certificate of the test server, as a user would. */
    private static Server trusted(int port, Server.Safety safety) {
        Server server = server(port, safety);
        try (FtpSource s = source(server)) {
            Servers.asks(Question.Ask.CERTIFICATE, () -> s.stat("/", Stop.NEVER)).accept(server);
        }
        return server;
    }

    private static void tls(int port, Server.Safety safety, NetContract.Limits limits) throws Exception {
        if (!Servers.there(port)) return;
        Server server = trusted(port, safety);
        NetContract.all(through -> source(server), null, "", limits);
    }

    @Test(seconds = 900)
    public void vsftpd() throws Exception {
        plain(2121, NetContract.Limits.names("", ""));
    }

    @Test(seconds = 900)
    public void proftpd() throws Exception {
        plain(2131, NetContract.Limits.names("", "*"));
    }

    @Test(seconds = 900)
    public void pureftpd() throws Exception {
        plain(2141, NetContract.Limits.names("\\", "\\"));
    }

    @Test(seconds = 900)
    public void vsftpdTls() throws Exception {
        tls(2122, Server.Safety.TLS, NetContract.Limits.names("", ""));
    }

    @Test(seconds = 900)
    public void vsftpdTlsAtOnce() throws Exception {
        tls(2123, Server.Safety.TLS_AT_ONCE, NetContract.Limits.names("", ""));
    }

    @Test(seconds = 900)
    public void proftpdTls() throws Exception {
        tls(2132, Server.Safety.TLS, NetContract.Limits.names("", "*"));
    }

    @Test(seconds = 900)
    public void proftpdOnlyTls13() throws Exception {
        tls(2133, Server.Safety.TLS, NetContract.Limits.names("", "*"));
    }

    @Test(seconds = 900)
    public void pureftpdTls() throws Exception {
        tls(2141, Server.Safety.TLS, NetContract.Limits.names("\\", "\\"));
    }

    @Test(seconds = 120)
    public void fewConnections() throws Exception {
        for (int port : new int[] {2124, 2125, 2135}) {
            if (!Servers.there(port)) return;
            try (FtpSource s = source(port == 2135 ? trusted(port, Server.Safety.TLS) : server(port, Server.Safety.NONE))) {
                NetContract.fewConnections(s, port != 2125);
            }
        }
    }

    @Test
    public void nothingConnectsBeforeTheQuestionAboutProtection() throws Exception {
        if (!Servers.there(2121)) return;
        try (Proxy proxy = new Proxy(Servers.HOST, 2121, true)) {
            Server server = Servers.through(server(2121, Server.Safety.NONE), proxy);
            server.plainAccepted = false;
            try (FtpSource s = source(server)) {
                Servers.asks(Question.Ask.UNPROTECTED, () -> s.stat("/", Stop.NEVER)).accept(server);
                same(0, proxy.connections.get(), "connections before the yes");
            }
            try (FtpSource s = source(server)) {
                s.stat("/", Stop.NEVER);
                same(1, proxy.connections.get(), "connections after the yes");
            }
        }
    }

    @Test
    public void aServerWithoutTlsGetsNoPassword() throws Exception {
        if (!Servers.there(2121)) return;
        try (FtpSource s = source(server(2121, Server.Safety.TLS))) {
            Servers.asks(Question.Ask.SETTINGS, () -> s.stat("/", Stop.NEVER));
        }
    }

    @Test
    public void wrongAndMissingPassword() throws Exception {
        if (!Servers.there(2121)) return;
        Server server = server(2121, Server.Safety.NONE);
        try (FtpSource s = new FtpSource(server, Servers.logins("not this one", null, null))) {
            Question q = Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/", Stop.NEVER));
            that(!q.getMessage().contains("not this one"), "the message has no password");
        }
        try (FtpSource s = new FtpSource(server, Servers.logins(null, null, null))) {
            Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/", Stop.NEVER));
        }
    }

    /** None of them may take the others for a sign that the password is right and the server only full. */
    @Test
    public void aWrongPasswordFromSeveralSidesAtOnce() throws Exception {
        if (!Servers.there(2121)) return;
        try (FtpSource s = new FtpSource(server(2121, Server.Safety.NONE), Servers.logins("not this one", null, null))) {
            List<CompletableFuture<Void>> all = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                all.add(CompletableFuture.runAsync(() -> Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/", Stop.NEVER))));
            }
            for (CompletableFuture<Void> f : all) f.get();
        }
    }

    @Test
    public void anotherCertificateThanTheAcceptedOne() throws Exception {
        if (!Servers.there(2122)) return;
        Server server = server(2122, Server.Safety.TLS);
        server.certificate = "00".repeat(32);
        try (FtpSource s = source(server)) {
            Question q = Servers.asks(Question.Ask.CERTIFICATE, () -> s.stat("/", Stop.NEVER));
            same(95, q.fingerprint.length(), "the fingerprint");
            same("00:00", q.before.substring(0, 5), "the one before");
        }
    }

    @Test
    public void nobodyThere() throws Exception {
        Server server = server(1, Server.Safety.NONE);
        try (FtpSource s = source(server)) {
            fails(Kind.OFFLINE, () -> s.stat("/", Stop.NEVER));
        }
        server.host = "no-such-host.invalid";
        try (FtpSource s = source(server)) {
            fails(Kind.OFFLINE, () -> s.stat("/", Stop.NEVER));
        }
    }
}
