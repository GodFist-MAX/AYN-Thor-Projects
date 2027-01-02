package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.share.OwnCertificate;
import dev.thorfiles.share.Rights;
import dev.thorfiles.share.Served;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;

/** The app's FTP client and its FTP server with each other, as on two devices that both have the app. */
public final class OwnServerTest {
    private static final Secrets CODE = Servers.secrets(Served.CODE, null, null);
    /** Android's shared storage takes fewer signs. */
    private static final String REFUSED = new File("/system/build.prop").exists() ? "\\*?\"<>|:" : "";

    private static Server server(int port, Server.Safety safety) {
        Server s = Servers.server(Server.Kind.FTP, port, safety);
        s.host = "127.0.0.1";
        return s;
    }

    @Test(seconds = 600)
    public void everything() throws Exception {
        try (Served served = new Served(Check.folder(), Rights.ALL, p -> p.hidden = true); Proxy proxy = new Proxy("127.0.0.1", served.ftp, true)) {
            Server server = server(served.ftp, Server.Safety.NONE);
            NetContract.all(through -> new FtpSource(Servers.through(server, through), CODE), proxy, "", NetContract.Limits.names(REFUSED, REFUSED));
        }
    }

    @Test(seconds = 600)
    public void everythingEncrypted() throws Exception {
        OwnCertificate certificate = OwnCertificate.make("Test");
        try (Served served = new Served(Check.folder(), Rights.ALL, p -> {
            p.hidden = true;
            p.certificate = certificate;
        })) {
            Server server = server(served.ftp, Server.Safety.TLS);
            try (FtpSource s = new FtpSource(server, CODE)) {
                Question q = Servers.asks(Question.Ask.CERTIFICATE, () -> s.stat("/", Stop.NEVER));
                same(certificate.fingerprint(), q.fingerprint, "Both devices show the same fingerprint");
                q.accept(server);
            }
            NetContract.all(through -> new FtpSource(server, CODE), null, "", NetContract.Limits.names(REFUSED, REFUSED));
            try (FtpSource s = new FtpSource(server(served.ftp, Server.Safety.NONE), CODE)) {
                fails(IOException.class, () -> s.stat("/", Stop.NEVER));
            }
            same(certificate.fingerprint(), OwnCertificate.read(certificate.write()).fingerprint(), "It can be kept");
            that(OwnCertificate.read("x y") == null && OwnCertificate.read(null) == null, "Something else isn't one");
        }
    }

    @Test
    public void onlyAdding() throws Exception {
        File f = Check.folder();
        Files.write(new File(f, "mine.txt").toPath(), "mine".getBytes());
        try (Served served = new Served(f, Rights.ADD); FtpSource s = new FtpSource(server(served.ftp, Server.Safety.NONE), CODE)) {
            NetContract.write(s, "/new.txt", "new".getBytes(), false);
            same(Arrays.asList("mine.txt", "new.txt"), Arrays.asList(SourceContract.list(s, "/").keySet().stream().sorted().toArray()));
            fails(Kind.DENIED, () -> s.delete("/mine.txt", Stop.NEVER));
            fails(Kind.DENIED, () -> s.move("/mine.txt", "/other.txt", Stop.NEVER));
            fails(IOException.class, () -> NetContract.write(s, "/mine.txt", "other".getBytes(), true));
            same("mine", new String(Files.readAllBytes(new File(f, "mine.txt").toPath())));
            // What came from this device can still be changed from there.
            s.move("/new.txt", "/newer.txt", Stop.NEVER);
            s.delete("/newer.txt", Stop.NEVER);
        }
        try (Served served = new Served(f, Rights.READ); FtpSource s = new FtpSource(server(served.ftp, Server.Safety.NONE), CODE)) {
            fails(IOException.class, () -> NetContract.write(s, "/new.txt", "new".getBytes(), false));
            same(1, SourceContract.list(s, "/").size());
        }
    }
}
