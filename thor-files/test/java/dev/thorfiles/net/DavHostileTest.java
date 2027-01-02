package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What a WebDAV server can send that it shouldn't. */
public final class DavHostileTest {
    private static final String NO = Script.status("401 Unauthorized", "", "WWW-Authenticate: Basic realm=\"x\"");

    private static DavSource source(Script script, String base) {
        return new DavSource(script.server(base), Servers.LOGINS);
    }

    private static String entry(String href, String props) {
        return "<d:response><d:href>" + href + "</d:href><d:propstat><d:prop>" + props
            + "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>";
    }

    private static String folder(String href) {
        return entry(href, "<d:resourcetype><d:collection/></d:resourcetype>");
    }

    private static String file(String href, long size) {
        return entry(href, "<d:resourcetype/><d:getcontentlength>" + size + "</d:getcontentlength>"
            + "<d:getlastmodified>Sat, 02 Jan 2027 04:12:29 GMT</d:getlastmodified>");
    }

    private static String list(String... entries) {
        return Script.list("<d:multistatus xmlns:d=\"DAV:\">" + String.join("", entries) + "</d:multistatus>");
    }

    /** A server with one file of ten bytes, whose answer to GET the test writes. */
    private static Script one(Script.Play get) throws IOException {
        return new Script((head, body) -> head.startsWith("GET") ? get.answer(head, body)
            : head.contains(" /f ") ? list(file("/f", 10)) : list(folder("/")));
    }

    private static String read(Script script) throws IOException {
        try (DavSource s = source(script, "/")) {
            return part(s, 0);
        }
    }

    @Test
    public void addressesThatLeadOutOfTheFolder() throws Exception {
        String[] hrefs = {"/dav/", "/dav/good.txt", "http://127.0.0.1/dav/also%20good.txt", "http://other.example/dav/named.txt",
            "/dav/../secret.txt", "/dav/%2e%2e", "/dav/%2e%2e/", "/dav/..%2Fup.txt", "/dav/a%2Fb.txt", "/dav/%2Fetc", "/dav/.", "/dav/a%00b",
            "/dav/deep/er.txt", "/etc/passwd", "/", "", "dav/x.txt", "//dav/y.txt", "file:///dav/z.txt", "/davor.txt", "\\dav\\w.txt"};
        String[] entries = new String[hrefs.length];
        for (int i = 0; i < hrefs.length; i++) entries[i] = i == 0 ? folder(hrefs[i]) : file(hrefs[i], i);
        try (Script script = new Script((head, body) -> list(entries)); DavSource s = source(script, "/dav")) {
            Map<String, FileItem> got = SourceContract.list(s, "/");
            for (FileItem i : got.values()) that(i.path.equals("/" + i.name) && !i.name.contains("/"), "the path " + i.path);
            same(new TreeSet<>(Arrays.asList("good.txt", "also good.txt", "named.txt", "y.txt")), new TreeSet<>(got.keySet()), "the names");
        }
    }

    @Test
    public void aDocumentTypeIsRefused() throws Exception {
        int[] asked = {0};
        try (Script other = new Script((head, body) -> {
            asked[0]++;
            return Script.ok("secret");
        })) {
            String[] bad = {
                "<!DOCTYPE x [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;\"><!ENTITY c \"&b;&b;&b;&b;&b;\">]>"
                    + "<d:multistatus xmlns:d=\"DAV:\">" + folder("/") + file("/&c;", 1) + "</d:multistatus>",
                "<!DOCTYPE x [<!ENTITY a SYSTEM \"http://127.0.0.1:" + other.port() + "/a\">]><d:multistatus xmlns:d=\"DAV:\">"
                    + folder("/") + file("/&a;", 1) + "</d:multistatus>",
                "<!DOCTYPE x SYSTEM \"http://127.0.0.1:" + other.port() + "/x.dtd\"><d:multistatus xmlns:d=\"DAV:\">"
                    + folder("/") + "</d:multistatus>",
                "<!DOCTYPE x [<!ENTITY a SYSTEM \"file:///etc/hosts\">]><d:multistatus xmlns:d=\"DAV:\">"
                    + folder("/") + file("/&a;", 1) + "</d:multistatus>"};
            for (String text : bad) {
                try (Script script = new Script((head, body) -> Script.list(text)); DavSource s = source(script, "/")) {
                    fails(Kind.UNSUPPORTED, () -> SourceContract.list(s, "/"));
                }
            }
        }
        same(0, asked[0], "requests to the other server");
    }

    @Test
    public void listsThatNeverEnd() throws Exception {
        StringBuilder deep = new StringBuilder("<d:multistatus xmlns:d=\"DAV:\">");
        for (int i = 0; i < 20_000; i++) deep.append("<a>");
        StringBuilder wide = new StringBuilder("<d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>/");
        for (int i = 0; i < 200_000; i++) wide.append('x');
        StringBuilder head = new StringBuilder("HTTP/1.1 207 x\r\n");
        for (int i = 0; i < 100_000; i++) head.append("X-").append(i).append(": yyyyyyyy\r\n");
        for (String answer : new String[] {Script.list(deep.toString()), Script.list(wide.toString()), head.toString()}) {
            try (Script script = new Script((h, body) -> answer); DavSource s = source(script, "/")) {
                fails(SourceException.class, () -> SourceContract.list(s, "/"));
            }
        }
    }

    /** rclone ends a list like this when a file vanished while it was listing, and leaves out all that would follow. */
    @Test(seconds = 20)
    public void questionsForAPasswordThatNeverEnd() throws Exception {
        for (int length : new int[] {7_000, 200_000}) {
            for (String asked : new String[] {"Digest " + "a".repeat(length), "Basic realm=\"" + "\\x".repeat(length / 2) + "\"", " ,".repeat(length / 2),
                "Digest realm=\"x\", nonce=\"y\", qop=\"" + " ".repeat(length - 50) + "x\""}) {
                try (Script script = new Script((head, body) -> Script.status("401 Unauthorized", "", "WWW-Authenticate: " + asked));
                        DavSource s = source(script, "/")) {
                    SourceException e = fails(SourceException.class, () -> SourceContract.list(s, "/"));
                    that(e.kind == Kind.UNSUPPORTED || e.kind == Kind.SIGN_IN, "the kind: " + e.kind);
                }
            }
        }
    }

    @Test
    public void aListThatBrokeOffIsAskedForAgain() throws Exception {
        int[] n = {0};
        String whole = list(folder("/"), file("/a", 1), file("/b", 2));
        String half = Script.list("<d:multistatus xmlns:d=\"DAV:\">" + folder("/") + file("/a", 1) + "</d:multistatus>Internal Server Error");
        try (Script script = new Script((head, body) -> !head.contains("Depth: 1") ? whole : ++n[0] < 4 ? half : whole);
                DavSource s = source(script, "/")) {
            same(2, SourceContract.list(s, "/").size(), "files");
            same(4, n[0], "lists asked for");
        }
        try (Script script = new Script((head, body) -> head.contains("Depth: 1") ? half : whole); DavSource s = source(script, "/")) {
            fails(Kind.UNSUPPORTED, () -> SourceContract.list(s, "/"));
        }
    }

    @Test
    public void thePasswordStaysWithItsServer() throws Exception {
        try (Script other = new Script((head, body) -> NO)) {
            for (String to : new String[] {"http://127.0.0.1:" + other.port() + "/", "//127.0.0.1:" + other.port() + "/", "https://other.example/"}) {
                try (Script script = new Script((head, body) -> !head.contains("Authorization") ? NO
                        : Script.status("302 Found", "", "Location: " + to)); DavSource s = source(script, "/dav")) {
                    fails(SourceException.class, () -> s.stat("/", Stop.NEVER));
                    that(!script.heads.get(0).contains("Authorization"), "the password went out before the server asked for it");
                }
            }
            same(0, other.connections, "connections to the other server");
        }
        try (Script circle = new Script((head, body) -> Script.status("301 Moved", "", "Location: /dav/")); DavSource s = source(circle, "/")) {
            fails(Kind.UNSUPPORTED, () -> s.stat("/", Stop.NEVER));
            that(circle.heads.size() < 8, "requests: " + circle.heads.size());
        }
    }

    @Test
    public void aServerThatHangsUpWhenTlsBegins() throws Exception {
        try (ServerSocket door = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> {
                while (true) {
                    try (Socket s = door.accept()) {
                        s.getInputStream().readNBytes(50);
                    } catch (IOException e) {
                        return;
                    }
                }
            }, "hangs up");
            t.setDaemon(true);
            t.start();
            Server server = Servers.server(Server.Kind.WEBDAV, door.getLocalPort(), Server.Safety.TLS);
            server.host = "127.0.0.1";
            try (DavSource s = new DavSource(server, Servers.LOGINS)) {
                fails(Kind.OFFLINE, () -> s.stat("/", Stop.NEVER));
            }
        }
    }

    @Test
    public void cookiesGoBackOnlyWhereTheyBelong() throws Exception {
        try (Script script = new Script((head, body) -> {
            if (!head.contains("Authorization")) {
                return Script.status("401 Unauthorized", "", "WWW-Authenticate: Basic realm=\"x\"", "Set-Cookie: session=one; Path=/; HttpOnly",
                    "Set-Cookie: there=1; path=/dav", "Set-Cookie: elsewhere=1; path=/davos", "Set-Cookie: safe=1; Secure",
                    "Set-Cookie: old=1; expires=Thu, 01 Jan 1970 00:00:01 GMT", "Set-Cookie: gone=deleted; Max-Age=0", "Set-Cookie: junk");
            }
            return Script.status("207 x", list(folder("/dav/")).split("\r\n\r\n")[1], "Set-Cookie: session=two; Path=/");
        }); DavSource s = source(script, "/dav")) {
            s.stat("/", Stop.NEVER);
            that(script.heads.get(1).contains("Cookie: session=one; there=1\r\n"), script.heads.get(1));
            that(script.heads.get(2).contains("Cookie: there=1; session=two\r\n"), script.heads.get(2));
        }
    }

    @Test
    public void filesThatArriveOnlyInPart() throws Exception {
        try (Script whole = one((h, b) -> Script.status("200 OK", "0123456789"))) {
            same("0123456789", read(whole));
        }
        try (Script chunks = one((h, b) -> "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n4;x=y\r\n0123\r\n6\r\n456789\r\n0\r\nX: y\r\n\r\n")) {
            same("0123456789", read(chunks));
        }
        try (Script untilTheEnd = one((h, b) -> "HTTP/1.0 200 OK\r\n\r\n0123456789")) {
            same("0123456789", read(untilTheEnd));
        }
        String[] bad = {
            "HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n01234",
            "HTTP/1.1 200 OK\r\n\r\n01234",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n4\r\n0123\r\n0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n4\r\n01234\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nx\r\n01234",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n-4\r\n01234",
            "HTTP/1.1 200 OK\r\nContent-Length: -1\r\n\r\n01234",
            Script.status("200 OK", "01234"),
            Script.status("200 OK", "0123456789abc"),
            "SSH-2.0-nothing\r\n\r\n",
            ""};
        for (String answer : bad) {
            try (Script script = one((h, b) -> answer.replaceFirst("\r\n\r\n", "\r\nConnection: close\r\n\r\n"))) {
                fails(SourceException.class, () -> read(script));
            }
        }
    }

    @Test
    public void partsOfAFile() throws Exception {
        String all = "0123456789";
        try (Script ignores = one((h, b) -> Script.status("200 OK", all)); DavSource s = source(ignores, "/")) {
            same("789", part(s, 7), "from a server that always sends everything");
        }
        try (Script right = one((h, b) -> Script.status("206 Partial", all.substring(7), "Content-Range: bytes 7-9/10"));
                DavSource s = source(right, "/")) {
            same("789", part(s, 7));
        }
        for (String range : new String[] {"bytes 6-9/10", "bytes 7-9/11", "bytes */10", "lines 7-9/10", ""}) {
            try (Script wrong = one((h, b) -> Script.status("206 Partial", "789", "Content-Range: " + range));
                    DavSource s = source(wrong, "/")) {
                fails(SourceException.class, () -> part(s, 7));
            }
        }
    }

    @Test
    public void aFileThatChangesMeanwhile() throws Exception {
        String all = "0123456789".repeat(300_000);
        try (Script script = new Script((head, body) -> {
            if (!head.startsWith("GET")) return head.contains(" /f ") ? list(file("/f", all.length())) : list(folder("/"));
            Matcher range = Pattern.compile("bytes=(\\d+)-(\\d+)").matcher(head);
            if (!range.find()) return Script.status("200 OK", all, "ETag: \"a\"");
            int from = Integer.parseInt(range.group(1)), to = Integer.parseInt(range.group(2));
            return Script.status("206 Partial", all.substring(from, to + 1), "Content-Range: bytes " + from + "-" + to + "/" + all.length(),
                "ETag: \"" + (from < 2_000_000 ? "a" : "b") + "\"");
        }); DavSource s = source(script, "/"); SeekableByteChannel c = s.open("/f", Stop.NEVER)) {
            same((byte) '3', NetContract.read(c, 3, 1)[0]);
            same((byte) '5', NetContract.read(c, 1_000_005, 1)[0]);
            fails(Kind.DAMAGED, () -> NetContract.read(c, 2_500_000, 1));
        }
    }

    private static String part(DavSource s, long from) throws IOException {
        try (SeekableByteChannel c = s.open("/f", Stop.NEVER)) {
            return new String(NetContract.read(c, from, (int) (10 - from)), StandardCharsets.ISO_8859_1);
        }
    }
}
