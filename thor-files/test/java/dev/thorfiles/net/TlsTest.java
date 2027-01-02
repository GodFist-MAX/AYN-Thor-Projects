package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocket;

/** Which certificates count, and that nothing is sent to a server with another one. */
public final class TlsTest {
    private static final long NOW = System.currentTimeMillis(), DAY = Certificates.DAY;

    /** What one visitor says to a server with this certificate after the handshake. */
    private static String said(Certificates c, Server server, String host, String text) throws Exception {
        try (ServerSocket door = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            CompletableFuture<String> got = new CompletableFuture<>();
            new Thread(() -> {
                try (Socket raw = door.accept();
                        SSLSocket s = (SSLSocket) c.context().getSocketFactory().createSocket(raw, "127.0.0.1", raw.getPort(), true)) {
                    s.setUseClientMode(false);
                    ByteArrayOutputStream all = new ByteArrayOutputStream();
                    try (InputStream in = s.getInputStream()) {
                        for (int b; (b = in.read()) >= 0;) all.write(b);
                    } catch (IOException e) {
                        // The app hung up.
                    }
                    got.complete(all.toString("UTF-8"));
                } catch (GeneralSecurityException | IOException e) {
                    got.completeExceptionally(e);
                }
            }).start();
            IOException refused = null;
            try (Socket plain = new Socket("127.0.0.1", door.getLocalPort());
                    SSLSocket s = new Tls(server, host).wrap(plain, door.getLocalPort(), "TLSv1.3", "TLSv1.2");
                    OutputStream out = s.getOutputStream()) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                refused = e;
            }
            String all = got.get(5, TimeUnit.SECONDS);
            if (refused == null) return all;
            same("", all, "what the server got although its certificate doesn't count");
            throw refused;
        }
    }

    private static Question asks(Certificates c, Server server, String host) {
        return Servers.asks(Question.Ask.CERTIFICATE, () -> said(c, server, host, "secret"));
    }

    private static Server server() {
        return Server.create(Server.Kind.WEBDAV);
    }

    @Test
    public void onlyTheOneThatTheUserSaidYesTo() throws Exception {
        Certificates first = new Certificates(null, "nas", NOW - DAY, NOW + DAY, "nas.local");
        Certificates second = new Certificates(null, "nas", NOW - DAY, NOW + DAY, "nas.local");
        Server s = server();
        Question q = asks(first, s, "nas.local");
        same("The server made it itself.", q.detail);
        same(first.print(), q.answer);
        same(first.print(), q.fingerprint.replace(":", ""));
        same("", q.before);
        q.accept(s);
        same("hello", said(first, s, "nas.local", "hello"));
        same("hello", said(first, s, "another name for it", "hello"), "the yes is for the certificate, whatever the address is");

        Question changed = asks(second, s, "nas.local");
        same(first.print(), changed.before.replace(":", ""));
        same(second.print(), changed.answer);
        that(changed.getMessage().contains("has changed"), changed.getMessage());
        same(first.print(), s.certificate, "nothing changes before the user's answer");
        changed.accept(s);
        same("hello", said(second, s, "nas.local", "hello"));
        asks(first, s, "nas.local");
    }

    @Test
    public void saysWhatIsWrong() throws Exception {
        Certificates old = new Certificates(null, "nas", NOW - 9 * DAY, NOW - 2 * DAY, "nas.local");
        that(asks(old, server(), "nas.local").detail.startsWith("It expired on "), "too old");
        Certificates early = new Certificates(null, "nas", NOW + 2 * DAY, NOW + 9 * DAY, "nas.local");
        that(asks(early, server(), "nas.local").detail.startsWith("It is valid only from "), "too early");
        Certificates nobody = new Certificates(null, "Nobody's authority", NOW - DAY, NOW + DAY);
        Certificates theirs = new Certificates(nobody, "nas", NOW - DAY, NOW + DAY, "nas.local");
        same("Nobody that Android knows has confirmed it.", asks(theirs, server(), "nas.local").detail);
    }

    /** Android's own list can't be changed for a test, so this one only runs elsewhere. */
    @Test
    public void aTrustedOneForAnotherHost() throws Exception {
        if (System.getProperty("java.vm.name", "").equals("Dalvik")) return;
        Certificates authority = new Certificates(null, "Trusted for this test", NOW - DAY, NOW + DAY);
        Certificates c = new Certificates(authority, "cloud", NOW - DAY, NOW + DAY, "cloud.example", "*.files.example", "ip:192.0.2.7");
        File store = new File(Check.folder(), "trusted");
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("authority", authority.certificate);
        try (OutputStream out = new FileOutputStream(store)) {
            trusted.store(out, Certificates.PASSWORD);
        }
        System.setProperty("javax.net.ssl.trustStore", store.getPath());
        System.setProperty("javax.net.ssl.trustStorePassword", new String(Certificates.PASSWORD));
        try {
            for (String host : new String[] {"cloud.example", "CLOUD.example.", "a.files.example", "192.0.2.7"}) {
                same("hello", said(c, server(), host, "hello"), host);
            }
            for (String host : new String[] {"evil.example", "files.example", "a.b.files.example", "192.0.2.8", "cloud"}) {
                Question q = asks(c, server(), host);
                same("It is for another host: cloud.example, *.files.example, 192.0.2.7.", q.detail, host);
            }
            Certificates nameless = new Certificates(authority, "cloud.example", NOW - DAY, NOW + DAY);
            same("It names no host.", asks(nameless, server(), "cloud.example").detail);
        } finally {
            System.clearProperty("javax.net.ssl.trustStore");
            System.clearProperty("javax.net.ssl.trustStorePassword");
        }
    }

    @Test
    public void names() throws Exception {
        Certificates c = new Certificates(null, "common.example", NOW, NOW + DAY, "One.example", "*.two.example", "*.example", "*", "a*.four.example",
            "*.*.five.example", "ip:192.168.1.20", "ip:fd00::1", "192.168.1.30");
        for (String yes : new String[] {"one.example", "ONE.EXAMPLE", "one.example.", "a.two.example", "192.168.1.20", "fd00::1", "fd00:0:0::1"}) {
            that(Tls.covers(c.certificate, yes), yes);
        }
        for (String no : new String[] {"common.example", "x.one.example", "two.example", "a.b.two.example", "three", "four.example.org", "ab.four.example",
                "a.b.five.example", "192.168.1.30", "192.168.1.2", "fd00::2", ".two.example", "*.six.example.org"}) {
            that(!Tls.covers(c.certificate, no), no);
        }
        same("AB:CD:EF", Tls.pairs("ABCDEF"));
        same("", Tls.pairs(""));
    }

    @Test
    public void noTls() throws Exception {
        try (ServerSocket door = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")); Socket plain = new Socket("127.0.0.1", door.getLocalPort());
                Socket other = door.accept()) {
            other.getOutputStream().write("220 Only plain text here\r\n".getBytes(StandardCharsets.US_ASCII));
            fails(IOException.class, () -> new Tls(server(), "127.0.0.1").wrap(plain, 1, "TLSv1.3", "TLSv1.2"));
            that(plain.isClosed(), "The connection is still open");
        }
    }
}
