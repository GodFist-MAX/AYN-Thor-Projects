package dev.thorfiles.share;

import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileSink;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The FTP server with commands that no honest program sends. What programs do with it is in OwnServerTest. */
public final class FtpTest {
    private static final class Ftp implements AutoCloseable {
        final Raw raw;

        Ftp(Served s) throws IOException {
            this(s, "127.0.0.1");
        }

        Ftp(Served s, String from) throws IOException {
            raw = new Raw(s.ftp, from);
            that(answer().startsWith("220 "), "the greeting");
        }

        static Ftp guest(Served s) throws IOException {
            Ftp f = new Ftp(s);
            that(f.ask("USER anybody").startsWith("331 "), "USER");
            that(f.ask("PASS " + Served.CODE).startsWith("230 "), "PASS");
            return f;
        }

        /** The last line of an answer. */
        String answer() throws IOException {
            String l = raw.line();
            if (l == null || l.length() < 4 || l.charAt(3) != '-') return String.valueOf(l);
            String end = l.substring(0, 3) + " ";
            do {
                l = raw.line();
            } while (l != null && !l.startsWith(end));
            return String.valueOf(l);
        }

        String ask(String command) throws IOException {
            raw.send(command + "\r\n");
            return answer();
        }

        Socket data() throws IOException {
            String a = ask("PASV");
            Matcher m = Pattern.compile("227 .*\\(127,0,0,1,(\\d+),(\\d+)\\).*").matcher(a);
            that(m.matches(), a);
            return new Socket("127.0.0.1", Integer.parseInt(m.group(1)) * 256 + Integer.parseInt(m.group(2)));
        }

        String get(String command) throws IOException {
            try (Socket d = data()) {
                String a = ask(command);
                if (!a.startsWith("150 ")) return a;
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                InputStream in = d.getInputStream();
                for (int n; (n = in.read(buffer)) > 0;) b.write(buffer, 0, n);
                that(answer().startsWith("226 "), "the end");
                return new String(b.toByteArray(), StandardCharsets.UTF_8);
            }
        }

        @Override
        public void close() throws IOException {
            raw.close();
        }
    }

    @Test
    public void nothingWithoutTheCode() throws Exception {
        File f = Check.folder();
        Files.write(new File(f, "song.flac").toPath(), "x".getBytes());
        try (Served s = new Served(f, Rights.ALL)) {
            try (Ftp c = new Ftp(s)) {
                for (String x : new String[] {"LIST", "PASV", "EPSV", "RETR song.flac", "STOR x", "DELE song.flac", "SIZE song.flac", "PWD", "CWD /", "MLST", "PORT 127,0,0,1,200,1", "STAT", "HELP"}) {
                    that(c.ask(x).startsWith("530 "), x);
                }
                that(c.ask("USER root").startsWith("331 "), "Any name will do");
                that(c.ask("PASS 000000").startsWith("530 "), "a wrong code");
                same(null, c.raw.line(), "It hangs up after a wrong code");
            }
            for (int i = 0; i < 2; i++) {
                try (Ftp c = new Ftp(s)) {
                    that(c.ask("PASS 00000" + i).startsWith("530 "), "a wrong code");
                }
            }
            try (Ftp c = new Ftp(s)) {
                that(c.ask("PASS " + Served.CODE).contains("Wait "), "It has to wait now");
            }
            // The web page counts the same tries.
            try (Raw r = new Raw(s.web)) {
                same(429, r.form("/in", "code=" + Served.CODE).status);
            }
        }
    }

    @Test
    public void nothingOutside() throws Exception {
        File top = Check.folder(), f = new File(top, "shared");
        f.mkdir();
        Files.write(new File(top, "secret.txt").toPath(), "secret".getBytes());
        Files.write(new File(f, ".hidden").toPath(), "secret".getBytes());
        Files.write(new File(f, "song.flac").toPath(), "0123456789".getBytes());
        try (Served s = new Served(f, Rights.ALL); Ftp c = Ftp.guest(s)) {
            that(c.ask("CWD ..").startsWith("250 ") && c.ask("PWD").startsWith("257 \"/\""), "The top is the shared folder");
            for (String p : new String[] {"../secret.txt", "/../secret.txt", "/../../../../../../../../etc/passwd", "/etc/passwd", ".hidden", "..\\secret.txt", "a/../../secret.txt", "secret.txt"}) {
                for (String x : new String[] {"RETR ", "SIZE ", "MDTM ", "MLST ", "DELE ", "RNFR ", "RMD ", "CWD "}) that(c.get(x + p).startsWith("5"), x + p);
            }
            that(c.ask("RNFR song.flac").startsWith("350 ") && c.ask("RNTO ../../out.flac").startsWith("250 "), "It stays inside");
            that(new File(f, "out.flac").isFile(), Arrays.toString(f.list()));
            that(c.ask("RNFR out.flac").startsWith("350 ") && c.ask("RNTO .hidden").startsWith("5"), "No hidden names");
            that(c.ask("RNTO x").startsWith("503 "), "RNFR only counts once");
            that(c.ask("RMD /").startsWith("550 ") && c.ask("DELE /").startsWith("550 "), "Not the folder itself");
            same(2, top.list().length);
            same("secret", new String(Files.readAllBytes(new File(f, ".hidden").toPath())));
            String list = c.get("LIST -la");
            that(list.contains("out.flac") && !list.contains("hidden"), list);
            that(c.get("MLSD").contains("type=file;size=10;"), c.get("MLSD"));
            that(c.ask("REST 4").startsWith("350 "), "REST");
            try (Socket d = c.data()) {
                // PASV came between REST and RETR, as no program does it, so it starts from the beginning.
                that(c.ask("RETR out.flac").startsWith("150 "), "RETR");
                same(10, d.getInputStream().readAllBytes().length);
                c.answer();
            }
            try (Socket d = c.data()) {
                c.ask("REST 4");
                c.ask("RETR out.flac");
                same("456789", new String(d.getInputStream().readAllBytes()));
                c.answer();
            }
        }
    }

    @Test
    public void noKnockingOnOtherDoors() throws Exception {
        File f = Check.folder();
        Files.write(new File(f, "song.flac").toPath(), "x".getBytes());
        try (Served s = new Served(f, Rights.ALL); Ftp c = Ftp.guest(s)) {
            that(c.ask("PORT 127,0,0,2,200,1").startsWith("500 "), "another device");
            that(c.ask("EPRT |1|127.0.0.2|51201|").startsWith("500 "), "another device");
            that(c.ask("PORT 127,0,0,1,0,80").startsWith("500 "), "a port of the system");
            that(c.ask("PORT 127,0,0,1").startsWith("501 ") && c.ask("EPRT x").startsWith("501 ") && c.ask("EPRT ").startsWith("501 "), "nonsense");
            that(c.ask("RETR song.flac").startsWith("425 "), "no second connection");
            try (ServerSocket own = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
                int p = own.getLocalPort();
                that(c.ask("PORT 127,0,0,1," + (p >> 8) + "," + (p & 255)).startsWith("200 "), "its own device");
                that(c.ask("RETR song.flac").startsWith("150 "), "RETR");
                try (Socket d = own.accept()) {
                    same("x", new String(d.getInputStream().readAllBytes()));
                }
                that(c.answer().startsWith("226 "), "the end");
            }
            // Another device can't take the file away.
            String a = c.ask("EPSV");
            int port = Integer.parseInt(a.replaceAll(".*\\|(\\d+)\\|.*", "$1"));
            try (Socket thief = new Socket()) {
                thief.bind(new InetSocketAddress("127.0.0.66", 0));
                thief.connect(new InetSocketAddress("127.0.0.1", port));
                c.raw.send("RETR song.flac\r\n");
                that(c.answer().startsWith("150 "), "RETR");
                same(-1, thief.getInputStream().read(), "The thief got something");
                try (Socket d = new Socket("127.0.0.1", port)) {
                    same("x", new String(d.getInputStream().readAllBytes()));
                }
                that(c.answer().startsWith("226 "), "the end");
            }
        }
    }

    @Test
    public void calledOff() throws Exception {
        File f = Check.folder();
        try (Served s = new Served(f, Rights.ADD); Ftp c = Ftp.guest(s)) {
            try (Socket d = c.data()) {
                that(c.ask("STOR half.bin").startsWith("150 "), "STOR");
                d.getOutputStream().write(new byte[100_000]);
                WebTest.until(() -> f.list().length == 1 && FileSink.isPart(f.list()[0]), "The upload has begun");
                c.raw.send(new byte[] {(byte) 255, (byte) 244, (byte) 242});
                c.raw.send("ABOR\r\n");
                Thread.sleep(100);
            }
            that(c.answer().startsWith("426 "), "called off");
            that(c.answer().startsWith("226 "), "ABOR");
            same(0, f.list().length);
            // The program is suddenly gone.
            Socket d = c.data();
            c.ask("STOR half.bin");
            d.getOutputStream().write(new byte[100_000]);
            WebTest.until(() -> f.list().length == 1, "The upload has begun");
            d.setSoLinger(true, 0);
            d.close();
            that(c.answer().startsWith("426 "), "broken");
            same(0, f.list().length);
            that(c.ask("REST 5").startsWith("350 ") && c.ask("STOR half.bin").startsWith("554 "), "No upload in the middle");
            // Unfinished files of an app that never came back.
            try (Socket e = c.data()) {
                c.ask("STOR " + FileSink.partName());
                e.getOutputStream().write(1);
            }
            that(c.answer().startsWith("226 "), "STOR");
            same(1, f.list().length);
            try (Raw r = Raw.guest(s)) {
                that(!r.get("/d/").text().contains("thorfiles-part"), "Others see it");
            }
            s.sharing.stop();
            WebTest.until(() -> f.list().length == 0, "Nothing is left");
        }
    }

    @Test
    public void nonsense() throws Exception {
        try (Served s = new Served(Check.folder(), Rights.ALL); Ftp c = Ftp.guest(s)) {
            for (String x : new String[] {"", " ", "LIST", "RETR", "STOR", "XYZ", "TYPE Z", "MODE B", "STRU R", "REST -1", "REST 99999999999999999999", "MFMT x", "MFMT 20201340999999 x",
                "MKD", "MKD a\0b", "RMD", "RNTO x", "SITE CHMOD 777 x", "AUTH TLS", "PROT P", "OPTS x", "EPSV 9", "MLST nothing", "PORT 999,999,999,999,999,999", "EPRT |9|::|1|"}) {
                String a = c.ask(x);
                that(a.startsWith("5") || a.startsWith("4") || x.startsWith("EPSV") && a.startsWith("229 "), x + " " + a);
            }
            that(c.get("LIST " + "-a ".repeat(2_600)).isEmpty(), "The list of an empty folder");
            that(c.ask("NOOP").startsWith("200 "), "It is still there");
            c.raw.send("X".repeat(20_000) + "\r\n");
            that(c.raw.line() == null, "It hangs up");
        }
    }
}
