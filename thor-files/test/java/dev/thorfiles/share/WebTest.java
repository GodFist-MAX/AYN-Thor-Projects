package dev.thorfiles.share;

import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.net.Tls;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** The web page as browsers and attackers use it. */
public final class WebTest {
    private static byte[] bytes(int n) {
        byte[] b = new byte[n];
        new Random(n).nextBytes(b);
        return b;
    }

    private static File sample() throws IOException {
        File f = Check.folder();
        Files.write(new File(f, "song.flac").toPath(), bytes(3_000_000));
        Files.write(new File(f, "Füße & Strände ☀️.txt").toPath(), "Sand".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(f, "<b>'\"&amp;.txt".replaceAll("[<>\"]", sharedStorage() ? "_" : "$0")).toPath(), new byte[0]);
        Files.createDirectories(new File(f, "Trips/2025").toPath());
        Files.write(new File(f, "Trips/2025/plan.md").toPath(), bytes(700));
        return f;
    }

    /** Android's shared storage takes fewer signs in names, and no links. */
    private static boolean sharedStorage() {
        return new File("/system/build.prop").exists();
    }

    private static List<String> names(File f) {
        String[] all = f.list();
        Arrays.sort(all);
        return Arrays.asList(all);
    }

    // --- The code

    @Test
    public void nothingWithoutTheCode() throws Exception {
        File f = sample();
        try (Served s = new Served(f, Rights.ALL); Raw r = new Raw(s.web)) {
            List<String> before = names(f);
            for (String p : new String[] {"/", "/d/", "/f/song.flac", "/z/", "/left", "/d/Trips/", "/x", "/f/nothing"}) {
                Raw.Answer a = r.get(p, "Accept: text/html\r\n");
                that(a.status == 403 || p.equals("/") && a.status == 200, p + a);
                that(a.text().contains("Enter the code"), p + a);
                that(!a.text().contains("song") && !a.text().contains("storage"), "It tells what is shared: " + a);
                same("", a.header("set-cookie"));
            }
            same(403, r.ask("PUT /f/new.txt", "", "x".getBytes()).status);
            same(403, r.form("/d/", "do=delete&n=song.flac&sure=1").status);
            same(403, r.form("/d/", "do=folder&name=New").status);
            same(403, r.ask("GET /d/", "Cookie: share" + s.web + "=\r\n", null).status);
            same(403, r.ask("GET /d/", "Cookie: share" + s.web + "=0000\r\n", null).status);
            same(before, names(f));
            same(0, s.sharing.guests().size());
        }
    }

    @Test
    public void theCodeOpensIt() throws Exception {
        try (Served s = new Served(sample(), Rights.READ); Raw r = Raw.guest(s)) {
            String page = r.get("/d/").text();
            that(page.contains("song.flac") && page.contains("Füße &amp; Strände ☀️.txt"), page);
            that(!page.contains("<b>'") && (sharedStorage() || page.contains("&lt;b&gt;&#39;&quot;&amp;amp;.txt")), page);
            same(1, s.sharing.guests().size());
            // The cookie is only good for the device that got it.
            try (Raw other = new Raw(s.web, "127.0.0.9")) {
                other.more = r.more;
                same(403, other.get("/d/").status);
            }
            // Programs can send the code along.
            try (Raw curl = new Raw(s.web)) {
                curl.more = "Authorization: Basic " + Base64.getEncoder().encodeToString(("me:" + Served.CODE).getBytes()) + "\r\nUser-Agent: curl/8\r\n";
                same(200, curl.get("/d/").status);
                same(200, curl.get("/d/Trips/").status);
                same(2, s.sharing.guests().size());
                same("curl", s.sharing.guests().get(1).program());
            }
            same(303, r.act("/out", "").status);
            same(403, r.get("/d/").status);
        }
    }

    @Test
    public void guessingIsHopeless() throws Exception {
        try (Served s = new Served(sample(), Rights.READ)) {
            try (Raw r = new Raw(s.web)) {
                for (int i = 0; i < 3; i++) same(403, r.form("/in", "code=00000" + i).status);
                // From now on even the right one has to wait.
                Raw.Answer a = r.form("/in", "code=" + Served.CODE);
                same(429, a.status);
                that(a.text().contains("Wait "), a.toString());
                a = r.ask("GET /d/", "Authorization: Basic " + Base64.getEncoder().encodeToString((":" + Served.CODE).getBytes()) + "\r\n", null);
                same(429, a.status);
            }
            // Another device isn't held up by that.
            try (Raw other = new Raw(s.web, "127.0.0.2")) {
                same(303, other.form("/in", "code=" + Served.CODE).status);
            }
            // Many devices together can't guess for long either.
            for (int i = 0; i < 50 && s.sharing.running(); i++) {
                try (Raw r = new Raw(s.web, "127.0.1." + (i + 1))) {
                    r.form("/in", "code=1111" + (10 + i));
                } catch (IOException e) {
                    break;
                }
            }
            that(s.ended(5), "It goes on after 50 wrong codes");
            that(s.sharing.why().contains("wrong codes"), s.sharing.why());
        }
    }

    // --- Downloads

    @Test
    public void downloads() throws Exception {
        File f = sample();
        byte[] song = Files.readAllBytes(new File(f, "song.flac").toPath());
        try (Served s = new Served(f, Rights.READ); Raw r = Raw.guest(s)) {
            Raw.Answer a = r.get("/f/song.flac");
            that(a.status == 200 && Arrays.equals(song, a.body), a.toString());
            that(a.header("content-disposition").startsWith("attachment"), a.toString());
            String tag = a.header("etag");
            a = r.get("/f/song.flac", "Range: bytes=1500000-\r\n");
            that(a.status == 206 && Arrays.equals(Arrays.copyOfRange(song, 1_500_000, song.length), a.body), a.toString());
            same("bytes 1500000-2999999/3000000", a.header("content-range"));
            a = r.get("/f/song.flac", "Range: bytes=10-19\r\nIf-Range: " + tag + "\r\n");
            that(a.status == 206 && Arrays.equals(Arrays.copyOfRange(song, 10, 20), a.body), a.toString());
            a = r.get("/f/song.flac", "Range: bytes=-5\r\n");
            that(a.status == 206 && Arrays.equals(Arrays.copyOfRange(song, song.length - 5, song.length), a.body), a.toString());
            a = r.get("/f/song.flac", "Range: bytes=10-19\r\nIf-Range: \"old\"\r\n");
            same(200, a.status, "A file that is different now comes whole");
            same(416, r.get("/f/song.flac", "Range: bytes=3000000-\r\n").status);
            same(200, r.get("/f/song.flac", "Range: bytes=1-2,5-6\r\n").status);
            same(200, r.get("/f/song.flac", "Range: lines=1-2\r\n").status);
            a = r.ask("HEAD /f/song.flac", "", null);
            that(a.status == 200 && a.header("content-length").equals("3000000"), a.toString());
            a = r.get("/f/F%C3%BC%C3%9Fe%20%26%20Str%C3%A4nde%20%E2%98%80%EF%B8%8F.txt?show");
            that(a.status == 200 && a.text().equals("Sand") && a.header("content-type").startsWith("text/plain"), a.toString());
            that(a.header("content-security-policy").contains("sandbox"), a.toString());
            same(404, r.get("/f/nothing").status);
            same(303, r.get("/f/Trips").status);
            same(404, r.get("/d/song.flac/").status);
            same("song.flac", s.sharing.transfers().get(s.sharing.transfers().size() - 1).name);
        }
    }

    @Test
    public void pagesInTheFolderStayFiles() throws Exception {
        File f = Check.folder();
        for (String n : new String[] {"a.html", "b.svg", "c.js", "d.xhtml", "e.htm"}) Files.write(new File(f, n).toPath(), "<script>alert(1)</script>".getBytes());
        try (Served s = new Served(f, Rights.READ); Raw r = Raw.guest(s)) {
            for (String n : new String[] {"a.html", "b.svg", "c.js", "d.xhtml", "e.htm"}) {
                for (String how : new String[] {"", "?show"}) {
                    Raw.Answer a = r.get("/f/" + n + how);
                    String type = a.header("content-type");
                    that(type.startsWith("text/plain") || type.equals("application/octet-stream"), n + how + a);
                    same("nosniff", a.header("x-content-type-options"));
                    that(type.startsWith("text/plain") ? a.header("content-security-policy").contains("sandbox") : a.header("content-disposition").startsWith("attachment"), a.toString());
                }
            }
        }
    }

    @Test
    public void severalFilesAsZip() throws Exception {
        File f = sample();
        new File(f, "Empty").mkdir();
        Files.setLastModifiedTime(new File(f, "song.flac").toPath(), FileTime.fromMillis(1_700_000_001_000L));
        try (Served s = new Served(f, Rights.READ); Raw r = Raw.guest(s)) {
            Raw.Answer a = r.get("/z/");
            same("attachment; filename=\"Test storage.zip\"; filename*=UTF-8''Test%20storage.zip", a.header("content-disposition"));
            Map<String, byte[]> in = unzip(a.body);
            that(Arrays.equals(Files.readAllBytes(new File(f, "song.flac").toPath()), in.get("song.flac")), "song.flac");
            that(in.containsKey("Empty/") && in.containsKey("Trips/2025/plan.md") && in.containsKey("Füße & Strände ☀️.txt"), in.keySet().toString());
            same(7, in.size());
            a = r.act("/d/Trips/", "do=zip&n=2025");
            same("attachment; filename=\"2025.zip\"; filename*=UTF-8''2025.zip", a.header("content-disposition"));
            same("[2025/, 2025/plan.md]", unzip(a.body).keySet().toString());
            // One file needs no ZIP.
            a = r.act("/d/", "do=zip&n=song.flac");
            same("/f/song.flac", a.header("location"));
        }
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> all = new TreeMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; (n = z.read(buffer)) > 0;) b.write(buffer, 0, n);
                if (e.getName().equals("song.flac")) same(1_700_000_001_000L, e.getLastModifiedTime().toMillis());
                all.put(e.getName(), b.toByteArray());
            }
        }
        return all;
    }

    // --- Uploads and changes

    @Test
    public void uploads() throws Exception {
        File f = sample();
        byte[] big = bytes(2_000_000);
        try (Served s = new Served(f, Rights.ADD); Raw r = Raw.guest(s)) {
            Raw.Answer a = r.ask("PUT /f/Trips/new%20%F0%9F%8E%88.bin", "X-Token: " + r.token + "\r\nX-Modified: 1700000000000\r\n", big);
            same(201, a.status, a.toString());
            File n = new File(f, "Trips/new 🎈.bin");
            that(Arrays.equals(big, Files.readAllBytes(n.toPath())) && n.lastModified() == 1_700_000_000_000L, "content and time");
            a = r.put("/f/song.flac", "x".getBytes());
            same("song (2).flac", a.text());
            same(3_000_000L, new File(f, "song.flac").length());
            same(404, r.put("/f/No/such.txt", "x".getBytes()).status);
            same(201, r.put("/f/No/such/way.txt?make", "x".getBytes()).status);
            that(new File(f, "No/such/way.txt").isFile(), "The folders on the way");
            // In pieces, without a size, and after the server said yes.
            r.head("PUT /f/pieces.txt", "X-Token: " + r.token + "\r\nTransfer-Encoding: chunked\r\nExpect: 100-continue\r\n");
            same(100, r.answer(false).status);
            r.send("4\r\nabcd\r\nA;x=y\r\n0123456789\r\n0\r\nX: y\r\n\r\n");
            same(201, r.answer(false).status);
            same("abcd0123456789", new String(Files.readAllBytes(new File(f, "pieces.txt").toPath())));
            // The form of a browser without scripts.
            String form = "--b\r\nContent-Disposition: form-data; name=\"t\"\r\n\r\n" + r.token + "\r\n--b\r\nContent-Disposition: form-data; name=\"f\"; filename=\"é 1.txt\"\r\n"
                + "Content-Type: text/plain\r\n\r\nfirst\r\n--\r\n--b\r\nContent-Disposition: form-data; name=\"f\"; filename=\"C:\\x\\2.txt\"\r\n\r\n\r\n--b--\r\n";
            a = r.ask("POST /d/Trips/", "Content-Type: multipart/form-data; boundary=b\r\n", form.getBytes(StandardCharsets.UTF_8));
            same(303, a.status, a.toString());
            that(r.get("/d/Trips/").text().contains("2 files have arrived."), "The page says it");
            same("first\r\n--", new String(Files.readAllBytes(new File(f, "Trips/é 1.txt").toPath())));
            same(0L, new File(f, "Trips/2.txt").length());
            // Names that the storage doesn't take get others.
            a = r.put("/f/" + "x".repeat(300) + ".txt", "x".getBytes());
            that(a.status == 201 && a.text().endsWith("x.txt") && a.text().length() < 250, a.toString());
            that(names(f).stream().noneMatch(FileSink::isPart), names(f).toString());
        }
    }

    @Test
    public void brokenUploadsLeaveNothing() throws Exception {
        File f = Check.folder();
        try (Served s = new Served(f, Rights.ADD)) {
            try (Raw r = Raw.guest(s)) {
                r.head("PUT /f/half.bin", "X-Token: " + r.token + "\r\nContent-Length: 1000000\r\n");
                r.send(bytes(400_000));
                until(() -> f.list().length == 1, "The upload has begun");
                that(FileSink.isPart(f.list()[0]), f.list()[0]);
                same("Empty", r(s).get("/d/").text().contains("This folder is empty.") ? "Empty" : "It shows a half file");
            }
            until(() -> f.list().length == 0, "Nothing is left");
            same(Transfer.State.BROKEN, s.sharing.transfers().get(0).state());
            // The same when the sharing ends in the middle of it.
            Raw r = Raw.guest(s);
            r.head("PUT /f/half.bin", "X-Token: " + r.token + "\r\nContent-Length: 1000000\r\n");
            r.send(bytes(400_000));
            until(() -> f.list().length == 1, "The upload has begun");
            s.sharing.stop();
            until(() -> f.list().length == 0, "Nothing is left");
            r.close();
        }
    }

    private static Raw r(Served s) throws IOException {
        return Raw.guest(s);
    }

    interface Fact {
        boolean is() throws Exception;
    }

    static void until(Fact fact, String what) throws Exception {
        for (long end = System.nanoTime() + 10_000_000_000L; System.nanoTime() < end;) {
            if (fact.is()) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Not after 10 seconds: " + what);
    }

    @Test
    public void rights() throws Exception {
        File f = sample();
        try (Served s = new Served(f, Rights.READ); Raw r = Raw.guest(s)) {
            List<String> before = names(f);
            String page = r.get("/d/").text();
            that(!page.contains("type=\"file\"") && !page.contains("value=\"delete\"") && !page.contains("value=\"rename\""), page);
            same(403, r.put("/f/new.txt", "x".getBytes()).status);
            same(403, r.put("/f/A/new.txt?make", "x".getBytes()).status);
            for (String act : new String[] {"do=folder&name=New", "do=delete&n=song.flac&sure=1", "do=rename&n=song.flac&name=x"}) {
                same(303, r.act("/d/", act).status);
                that(r.get("/d/").text().contains("class=\"note bad\""), act);
            }
            same(before, names(f));
        }
        try (Served s = new Served(f, Rights.ADD); Raw r = Raw.guest(s)) {
            that(!r.get("/d/").text().contains("value=\"delete\""), "There is a button to delete");
            r.act("/d/", "do=delete&n=song.flac&sure=1");
            r.act("/d/", "do=rename&n=song.flac&name=x");
            that(new File(f, "song.flac").isFile(), "It is gone");
            r.act("/d/", "do=folder&name=New+folder");
            that(new File(f, "New folder").isDirectory(), "A new folder");
            r.act("/d/", "do=folder&name=New+folder");
            that(r.get("/d/").text().contains("there already"), "It says that the folder is there");
        }
        try (Served s = new Served(f, Rights.ALL); Raw r = Raw.guest(s)) {
            r.act("/d/", "do=rename&n=song.flac&name=F%C3%BC%C3%9Fe+%26+Str%C3%A4nde+%E2%98%80%EF%B8%8F.txt");
            that(new File(f, "song.flac").isFile(), "It went over another file");
            r.act("/d/", "do=rename&n=song.flac&name=..%2Fout.flac");
            r.act("/d/", "do=rename&n=song.flac&name=new.flac");
            that(new File(f, "new.flac").isFile() && !new File(f.getParentFile(), "out.flac").exists(), names(f).toString());
            that(r.act("/d/", "do=delete&n=Trips").text().contains("Delete 1 thing?"), "It asks first");
            that(new File(f, "Trips").isDirectory(), "It asks first");
            r.act("/d/", "do=delete&n=Trips&n=new.flac&sure=1");
            that(!new File(f, "Trips").exists() && !new File(f, "new.flac").exists(), names(f).toString());
            r.act("/d/", "do=delete&n=..&sure=1");
            r.act("/d/", "do=delete&n=.&sure=1");
            r.act("/d/", "do=delete&n=&sure=1");
            that(f.isDirectory() && new File(f, "New folder").isDirectory(), "The shared folder itself is gone");
        }
    }

    // --- Encrypted

    @Test
    public void encrypted() throws Exception {
        OwnCertificate c = OwnCertificate.make("FileDeck");
        File f = Check.folder();
        byte[] big = new byte[3_000_000];
        new Random(4).nextBytes(big);
        Files.write(new File(f, "big.bin").toPath(), big);
        try (Served s = new Served(f, Rights.ALL, p -> p.certificate = c)) {
            that(s.sharing.webAddresses().get(0).startsWith("https://"), "The address");
            X509Certificate[] got = {null};
            SSLContext any = SSLContext.getInstance("TLS");
            any.init(null, new TrustManager[] {new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String type) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String type) {
                    got[0] = chain[0];
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, null);
            for (String version : new String[] {"TLSv1.3", "TLSv1.2"}) {
                SSLSocket socket = (SSLSocket) any.getSocketFactory().createSocket("127.0.0.1", s.web);
                socket.setEnabledProtocols(new String[] {version});
                socket.setSoTimeout(20_000);
                try (Raw r = new Raw(socket, s.web)) {
                    Raw.Answer a = r.form("/in", "code=" + Served.CODE);
                    that(a.status == 303 && a.header("set-cookie").contains("; Secure"), "The cookie never leaves without TLS: " + a);
                    r.more = "Cookie: " + a.header("set-cookie").replaceAll(";.*", "") + "\r\n";
                    r.token = r.get("/d/").text().replaceAll("(?s).*data-t=\"([0-9a-f]+)\".*", "$1");
                    that(Arrays.equals(big, r.get("/f/big.bin").body), "The download");
                    same(201, r.put("/f/up.bin", big).status);
                    same(403, r.ask("POST /d/", "Origin: http://127.0.0.1:" + s.web + "\r\nContent-Type: application/x-www-form-urlencoded\r\n", "do=folder&name=x".getBytes()).status);
                }
                same(version, socket.getSession().getProtocol());
                same(c.fingerprint(), Tls.pairs(Tls.sha256(got[0].getEncoded())));
                got[0].checkValidity();
            }
            that(Arrays.equals(big, Files.readAllBytes(new File(f, "up (2).bin").toPath())), "The upload");
            try (Raw r = new Raw(s.web)) {
                Raw.Answer a = r.get("/d/");
                same(303, a.status);
                same("https://127.0.0.1:" + s.web + "/", a.header("location"));
                same(0, a.body.length);
                same(null, r.line(), "It ends");
            }
            try (Socket half = new Socket("127.0.0.1", s.web)) {
                half.getOutputStream().write(new byte[] {22, 3, 1, 0, 5, 1, 2, 3, 4, 5});
                half.setSoTimeout(20_000);
                while (half.getInputStream().read() >= 0) Thread.yield();
            }
            that(s.sharing.running(), "It is still there");
        }
    }

    // --- Attackers

    @Test
    public void nothingOutsideOfTheFolder() throws Exception {
        File top = Check.folder(), f = new File(top, "shared");
        Files.createDirectories(new File(f, "in").toPath());
        Files.write(new File(top, "secret.txt").toPath(), "secret".getBytes());
        Files.write(new File(f, ".hidden").toPath(), "secret".getBytes());
        Files.write(new File(f, FileSink.partName()).toPath(), "secret".getBytes());
        Files.createDirectories(new File(f, ".git").toPath());
        Files.write(new File(f, ".git/config").toPath(), "secret".getBytes());
        if (!sharedStorage()) {
            Files.createSymbolicLink(new File(f, "link.txt").toPath(), new File(top, "secret.txt").toPath());
            Files.createSymbolicLink(new File(f, "up").toPath(), top.toPath());
        }
        try (Served s = new Served(f, Rights.ALL); Raw r = Raw.guest(s)) {
            String page = r.get("/d/").text();
            for (String n : new String[] {".hidden", "link.txt", ".git", "thorfiles-part", ">up<"}) that(!page.contains(n), "It shows " + n);
            String[] ways = {"../secret.txt", "..%2fsecret.txt", "%2e%2e/secret.txt", "%2e%2e%2fsecret.txt", "in/../../secret.txt", "..%5csecret.txt", "%2e%2e%5csecret.txt",
                "link.txt", "up/secret.txt", ".hidden", "%2ehidden", ".git/config", "in%00/../../secret.txt", "/../secret.txt", "..;/secret.txt", "%252e%252e/secret.txt",
                "%c0%ae%c0%ae/secret.txt", new File(top, "secret.txt").getPath().substring(1), "song%00.flac"};
            for (String w : ways) {
                for (String what : new String[] {"/f/", "/d/", "/z/", "/d/in/", "/f/in/../"}) {
                    Raw.Answer a = r.get(what + w);
                    if (a.status == 303) a = r.get(a.header("location")); // A folder's address ends with a "/".
                    that((a.status == 404 || a.status == 400) && !a.text().contains("secret\n") && !new String(a.body, StandardCharsets.ISO_8859_1).equals("secret"), what + w + a);
                }
                Raw.Answer a = r.put("/f/" + w, "changed".getBytes());
                // Some of these are odd but harmless names, and a name that is taken gets a number.
                that(a.status >= 400 || w.contains("%5c") || w.contains("%252e") || w.contains(";") || w.contains("%c0") || w.equals("link.txt"), w + a);
                a = r.put("/f/" + w + "?make", "changed".getBytes());
                r.act("/d/", "do=delete&sure=1&n=" + w);
                r.act("/d/", "do=rename&n=" + w + "&name=mine.txt");
                r.act("/d/", "do=rename&n=in&name=" + w.replace("%2f", "%252f"));
                r.act("/d/", "do=zip&n=" + w);
            }
            same("secret", new String(Files.readAllBytes(new File(top, "secret.txt").toPath())));
            same("secret", new String(Files.readAllBytes(new File(f, ".hidden").toPath())));
            same("secret", new String(Files.readAllBytes(new File(f, ".git/config").toPath())));
            same(Arrays.asList("secret.txt", "shared"), names(top));
            if (!sharedStorage()) that(Files.isSymbolicLink(new File(f, "link.txt").toPath()), "The link is gone");
            try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(r.get("/z/").body))) {
                for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                    that(!e.getName().contains("\\") && !e.getName().startsWith("/") && !Arrays.asList(e.getName().split("/")).contains(".."), e.getName());
                    if (!e.isDirectory()) same("changed", new String(z.readAllBytes()), e.getName());
                }
            }
        }
        try (Served s = new Served(f, Rights.READ, p -> p.hidden = true); Raw r = Raw.guest(s)) {
            same("secret", r.get("/f/.hidden").text());
            that(!r.get("/d/").text().contains("thorfiles-part"), "Unfinished files never show");
        }
    }

    @Test
    public void otherPagesCantUseTheGuest() throws Exception {
        File f = sample();
        try (Served s = new Served(f, Rights.ALL); Raw r = Raw.guest(s)) {
            String host = "127.0.0.1:" + s.web, type = "Content-Type: application/x-www-form-urlencoded\r\n";
            byte[] delete = ("t=" + r.token + "&do=delete&sure=1&n=song.flac").getBytes();
            same(403, r.ask("POST /d/", type + "Origin: http://evil.example\r\n", delete).status);
            same(403, r.ask("POST /d/", type + "Origin: null\r\n", delete).status);
            same(403, r.ask("POST /d/", type + "Origin: https://" + host + "\r\n", delete).status);
            same(403, r.ask("POST /d/", type + "Sec-Fetch-Site: cross-site\r\n", delete).status);
            same(403, r.ask("POST /d/", type, "do=delete&sure=1&n=song.flac".getBytes()).status);
            same(403, r.ask("POST /d/", type, "t=00&do=delete&sure=1&n=song.flac".getBytes()).status);
            same(403, r.ask("PUT /f/new.txt", "", "x".getBytes()).status);
            same(403, r.ask("PUT /f/new.txt", "X-Token: " + r.token + "\r\nOrigin: http://evil.example\r\n", "x".getBytes()).status);
            String form = "--b\r\nContent-Disposition: form-data; name=\"f\"; filename=\"new.txt\"\r\n\r\nx\r\n--b--\r\n";
            same(403, r.ask("POST /d/", "Content-Type: multipart/form-data; boundary=b\r\n", form.getBytes()).status);
            same(403, r.ask("POST /in", type + "Origin: http://evil.example\r\n", ("code=" + Served.CODE).getBytes()).status);
            // A name on the internet that leads to this device.
            for (String h : new String[] {"evil.example:" + s.web, "evil.example", "127.0.0.1.evil.example", ""}) same(421, r.ask("GET /d/", "Host: " + h + "\r\n", null).status, h);
            same(200, r.ask("GET /d/", "Host: localhost:" + s.web + "\r\n", null).status);
            that(new File(f, "song.flac").isFile() && !new File(f, "new.txt").exists(), names(f).toString());
            Raw.Answer a = r.get("/d/");
            that(a.header("content-security-policy").contains("frame-ancestors 'none'") && a.header("cache-control").equals("no-store"), a.toString());
            same(303, r.ask("POST /d/", type + "Origin: http://" + host + "\r\nSec-Fetch-Site: same-origin\r\n", delete).status);
            that(!new File(f, "song.flac").exists(), "The guest's own page can do it");
        }
    }

    @Test
    public void nonsense() throws Exception {
        try (Served s = new Served(sample(), Rights.ALL)) {
            String host = "Host: 127.0.0.1\r\n", login;
            try (Raw r = Raw.guest(s)) {
                login = r.more;
            }
            String[] bad = {"\u0016\u0003\u0001\u0002\u0000\u0001\r\n\r\n", "GET\r\n\r\n", "GET / HTTP/9\r\n\r\n", "GET http://127.0.0.1/ HTTP/1.1\r\n" + host + "\r\n", "GET / HTTP/1.1\r\nno colon\r\n\r\n",
                "GET / HTTP/1.1\r\n : x\r\n\r\n", "GET /" + "a".repeat(20_000) + " HTTP/1.1\r\n\r\n", "GET / HTTP/1.1\r\n" + "X: y\r\n".repeat(200) + "\r\n",
                "G{}T / HTTP/1.1\r\n\r\n", "TRACE / HTTP/1.1\r\n" + host + "\r\n", "CONNECT x:1 HTTP/1.1\r\n\r\n", "OPTIONS * HTTP/1.1\r\n\r\n",
                "POST /in HTTP/1.1\r\n" + host + "Content-Length: -5\r\n\r\n", "POST /in HTTP/1.1\r\n" + host + "Content-Length: 5\r\nContent-Length: 6\r\n\r\nabcdef",
                "POST /in HTTP/1.1\r\n" + host + "Content-Length: 5\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n", "POST /in HTTP/1.1\r\n" + host + "Transfer-Encoding: gzip\r\n\r\n",
                "POST /in HTTP/1.1\r\n" + host + "Transfer-Encoding: chunked\r\n\r\n-1\r\n\r\n", "POST /in HTTP/1.1\r\n" + host + "Transfer-Encoding: chunked\r\n\r\nffffffffffffffffff\r\n",
                "POST /in HTTP/1.1\r\n" + host + "Content-Length: 99999999\r\n\r\n" + "a=".repeat(40_000),
                "POST /d/ HTTP/1.1\r\n" + host + login + "Content-Type: multipart/form-data\r\nContent-Length: 2\r\n\r\nab",
                "POST /d/ HTTP/1.1\r\n" + host + login + "Content-Type: multipart/form-data; boundary=b\r\nContent-Length: 70\r\n\r\n--b\r\nContent-Disposition: form-data; name=\"f\"; filename=\"../x\"\r\n\r\n12"};
            for (String b : bad) {
                try (Raw r = new Raw(s.web)) {
                    r.send(b);
                    Raw.Answer a = r.answer(false);
                    that(a.status >= 400, b.substring(0, Math.min(40, b.length())) + a);
                }
            }
            // Half a request, and many connections that say nothing, don't hold up the others.
            List<Socket> silent = new ArrayList<>();
            for (int i = 0; i < 30; i++) silent.add(new Socket("127.0.0.1", s.web));
            try (Raw half = new Raw(s.web, "127.0.0.7")) {
                half.send("GET / HTTP/1.1\r\nHost:");
                try (Raw r = new Raw(s.web, "127.0.0.8")) {
                    same(200, r.get("/").status);
                }
            }
            for (Socket x : silent) x.close();
            // Several requests at once come one after the other.
            try (Raw r = new Raw(s.web)) {
                r.send("GET /icon.svg HTTP/1.1\r\n" + host + "\r\nGET /left HTTP/1.1\r\n" + host + "\r\n");
                same(200, r.answer(false).status);
                same(403, r.answer(false).status);
            }
        }
    }

    // --- The end

    @Test
    public void stoppingCutsEverything() throws Exception {
        File f = Check.folder();
        try (RandomAccessFile big = new RandomAccessFile(new File(f, "big.bin"), "rw")) {
            big.setLength(300_000_000);
        }
        try (Served s = new Served(f, Rights.READ); Raw r = Raw.guest(s); Raw idle = new Raw(s.web)) {
            r.head("GET /f/big.bin", "");
            r.line();
            until(() -> !s.sharing.transfers().isEmpty() && s.sharing.transfers().get(0).done() > 0, "The download runs");
            s.sharing.stop();
            that(s.ended(1), "It says that it has ended");
            Check.fails(IOException.class, () -> {
                while (r.bytes(100_000) != null) Thread.onSpinWait();
            });
            that(idle.line() == null, "The other connection ends, too");
            Check.fails(IOException.class, () -> new Raw(s.web));
            Check.fails(IOException.class, () -> new Raw(s.ftp));
            that(!s.sharing.running() && s.sharing.why() == null && s.sharing.left() == 0, "No reason, because the user did it");
        }
    }

    @Test
    public void endsWithoutUse() throws Exception {
        try (Served s = new Served(sample(), Rights.READ); Raw r = Raw.guest(s); Raw stranger = new Raw(s.web, "127.0.0.3")) {
            s.sharing.idle = 3;
            for (int i = 0; i < 8; i++) {
                Thread.sleep(600);
                r.get("/d/");
            }
            that(s.sharing.running(), "It ended while somebody used it");
            long begin = System.nanoTime();
            // Neither somebody without the code nor the page's own question for the time counts as use.
            while (!s.ended(0) && System.nanoTime() - begin < 10_000_000_000L) {
                Thread.sleep(300);
                try {
                    stranger.get("/");
                    r.get("/left");
                } catch (IOException e) {
                    break;
                }
            }
            that(s.ended(2) && System.nanoTime() - begin < 7_000_000_000L, "It goes on without use");
            that(s.sharing.why().startsWith("Nobody used it"), s.sharing.why());
        }
    }

    @Test
    public void endsWithTheFolderOrTheNetwork() throws Exception {
        File top = Check.folder(), f = new File(top, "shared");
        f.mkdir();
        try (Served s = new Served(top, Rights.READ, p -> p.folder = "/shared")) {
            that(f.delete(), "delete");
            that(s.ended(20), "It goes on without the folder");
            that(s.sharing.why().contains("folder"), s.sharing.why());
        }
        boolean[] there = {true};
        try (Served s = new Served(top, Rights.READ, p -> {
            Callable<List<Local>> real = p.network;
            p.network = () -> there[0] ? real.call() : List.of();
        })) {
            s.sharing.gone = 2;
            there[0] = false;
            that(s.ended(15), "It goes on without the network");
            that(s.sharing.why().contains("network"), s.sharing.why());
        }
        there[0] = false;
        that(Check.fails(IOException.class, () -> new Served(top, Rights.READ, p -> p.network = List::of)).getMessage().contains("Wi-Fi"), "It says what to do");
    }

    @Test
    public void onlyTheOwnNetwork() throws Exception {
        try (Served s = new Served(sample(), Rights.READ, p -> p.network = () -> List.of(new Local(InetAddress.getByName("127.0.0.1"), 24)))) {
            try (Raw near = new Raw(s.web, "127.0.0.200")) {
                same(200, near.get("/").status);
            }
            Check.fails(IOException.class, () -> {
                try (Raw far = new Raw(s.web, "127.0.1.200")) {
                    far.get("/");
                }
            });
            try (Raw r = Raw.guest(s)) {
                s.sharing.ban(s.sharing.guests().get(0));
                Check.fails(IOException.class, () -> r.get("/d/"));
            }
            Check.fails(IOException.class, () -> Raw.guest(s));
        }
    }
}
