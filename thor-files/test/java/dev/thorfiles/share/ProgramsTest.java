package dev.thorfiles.share;

import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** The sharing with programs that other people wrote, where the computer has them. */
public final class ProgramsTest {
    private static final String[] NAMES = {"plain.txt", "with some spaces.txt", "Ärger mit Ümläuten é.txt", "日本語.txt", "emoji 😀👩‍🚀.txt", "100% & more #1 + 2 = 3.txt",
        "[brackets] {x}; 'quotes'.txt", "empty.bin", "sub folder/deeper ö/big.bin", "sub folder/small.txt"};

    private static boolean has(String program) {
        for (String dir : System.getenv().getOrDefault("PATH", "").split(":")) if (new File(dir, program).canExecute()) return true;
        System.out.println("      skipped, no " + program + " here");
        return false;
    }

    private static String run(File in, String... command) throws Exception {
        ProcessBuilder b = new ProcessBuilder(command).directory(in).redirectErrorStream(true);
        b.environment().put("LC_ALL", "C.UTF-8");
        b.environment().put("HOME", in.getPath());
        File say = File.createTempFile("say", null);
        Process p = b.redirectOutput(say).start();
        try {
            that(p.waitFor(60, TimeUnit.SECONDS), "It hangs: " + String.join(" ", command));
            String s = new String(Files.readAllBytes(say.toPath()), StandardCharsets.UTF_8);
            that(p.exitValue() == 0, p.exitValue() + ": " + String.join(" ", command) + "\n" + s);
            return s;
        } finally {
            p.destroyForcibly();
            say.delete();
        }
    }

    private static File fill(File f) throws IOException {
        Random r = new Random(7);
        for (String n : NAMES) {
            File g = new File(f, n);
            g.getParentFile().mkdirs();
            byte[] b = new byte[n.startsWith("empty") ? 0 : n.endsWith("big.bin") ? 5_000_001 : 100 + r.nextInt(9000)];
            r.nextBytes(b);
            Files.write(g.toPath(), b);
            Files.setLastModifiedTime(g.toPath(), FileTime.fromMillis(1_600_000_000_000L + r.nextInt(100_000) * 1000L));
        }
        return f;
    }

    /** Everything below a folder, as names with content and time. */
    private static Map<String, String> all(File f, boolean times) throws IOException {
        Map<String, String> m = new TreeMap<>();
        try (Stream<Path> s = Files.walk(f.toPath())) {
            for (Path p : (Iterable<Path>) s::iterator) {
                String n = f.toPath().relativize(p).toString();
                if (Files.isDirectory(p)) m.put(n + "/", "");
                else m.put(n, Arrays.hashCode(Files.readAllBytes(p)) + (times ? " " + Files.getLastModifiedTime(p).toMillis() / 1000 : ""));
            }
        }
        return m;
    }

    private static void lftp(boolean tls) throws Exception {
        if (!has("lftp")) return;
        File top = Check.folder(), here = fill(new File(top, "here")), shared = new File(top, "shared"), back = new File(top, "back");
        shared.mkdir();
        OwnCertificate c = tls ? OwnCertificate.make("Test") : null;
        try (Served s = new Served(shared, Rights.ALL, p -> p.certificate = c)) {
            // Desktop Java ends a connection with TLS 1.3 in a way that lftp takes for a break. Android's TLS doesn't.
            String start = "set net:max-retries 2; set net:timeout 10; set ssl:verify-certificate no; set ssl:priority NORMAL:-VERS-TLS1.3; set ftp:ssl-force " + tls + "; set ftp:ssl-protect-data true; "
                + "open -u any," + Served.CODE + " ftp://127.0.0.1:" + s.ftp + "; ";
            run(top, "lftp", "-c", start + "mirror -R --parallel=3 here up");
            same(all(here, true), all(new File(shared, "up"), true), "sent");
            run(top, "lftp", "-c", start + "mirror --parallel=3 up back");
            same(all(here, true), all(back, true), "fetched");
            String list = run(top, "lftp", "-c", start + "cls -l up; cls up");
            for (String n : NAMES) if (!n.contains("/")) that(list.contains(n), n + " in " + list);
            run(top, "lftp", "-c", start + "mv 'up/plain.txt' 'up/moved 😀.txt'; mkdir -p a/b/c; rm -r 'up/sub folder'; du");
            that(new File(shared, "up/moved 😀.txt").isFile() && new File(shared, "a/b/c").isDirectory() && !new File(shared, "up/sub folder").exists(), "changed");
            // The end of a file that is there in part.
            File part = new File(top, "big.bin");
            byte[] big = Files.readAllBytes(new File(here, "sub folder/deeper ö/big.bin").toPath());
            Files.write(part.toPath(), Arrays.copyOf(big, 1_234_567));
            Files.write(new File(shared, "big.bin").toPath(), big);
            run(top, "lftp", "-c", start + "get -c big.bin");
            that(Arrays.equals(big, Files.readAllBytes(part.toPath())), "continued");
            run(top, "lftp", "-c", start + "set ftp:passive-mode off; set ftp:port-ipv4 127.0.0.1; get big.bin -o active.bin; ls");
            that(Arrays.equals(big, Files.readAllBytes(new File(top, "active.bin").toPath())), "active");
        }
    }

    @Test(seconds = 120)
    public void lftp() throws Exception {
        lftp(false);
    }

    @Test(seconds = 120)
    public void lftpEncrypted() throws Exception {
        lftp(true);
    }

    @Test(seconds = 120)
    public void curl() throws Exception {
        if (!has("curl")) return;
        for (boolean tls : new boolean[] {false, true}) {
            File top = Check.folder(), here = fill(new File(top, "here")), shared = new File(top, "shared");
            shared.mkdir();
            OwnCertificate c = tls ? OwnCertificate.make("Test") : null;
            try (Served s = new Served(shared, Rights.ALL, p -> p.certificate = c)) {
                String ftp = "ftp://127.0.0.1:" + s.ftp + "/", web = (tls ? "https" : "http") + "://127.0.0.1:" + s.web;
                byte[] big = Files.readAllBytes(new File(here, "sub folder/deeper ö/big.bin").toPath());
                File out = new File(top, "out.bin");
                String[] base = {"curl", "-sS", "--fail", "-k", "-u", "me:" + Served.CODE};
                String safe = tls ? "--ssl-reqd" : "--no-ssl";
                run(top, and(base, safe, "-T", "here/sub folder/deeper ö/big.bin", ftp + "new/one%20%C3%A4.bin", "--ftp-create-dirs"));
                that(Arrays.equals(big, Files.readAllBytes(new File(shared, "new/one ä.bin").toPath())), "FTP, sent");
                run(top, and(base, safe, "-r", "1000000-", ftp + "new/one%20%C3%A4.bin", "-o", "out.bin"));
                that(Arrays.equals(Arrays.copyOfRange(big, 1_000_000, big.length), Files.readAllBytes(out.toPath())), "FTP, a part");
                that(run(top, and(base, safe, ftp + "new/")).contains("one ä.bin"), "FTP, the list");

                same("one ä (2).bin", run(top, and(base, "-T", "here/plain.txt", web + "/f/new/one%20%C3%A4.bin")).trim());
                run(top, and(base, web + "/f/new/one%20%C3%A4.bin", "-o", "out.bin"));
                that(Arrays.equals(big, Files.readAllBytes(out.toPath())), "fetched");
                Files.write(out.toPath(), Arrays.copyOf(big, 2_000_000));
                run(top, and(base, "-C", "-", web + "/f/new/one%20%C3%A4.bin", "-o", "out.bin"));
                that(Arrays.equals(big, Files.readAllBytes(out.toPath())), "continued");
                run(top, and(base, "-F", "file=@here/with some spaces.txt", "-F", "file=@here/emoji 😀👩‍🚀.txt", web + "/d/new/"));
                that(new File(shared, "new/with some spaces.txt").isFile() && new File(shared, "new/emoji 😀👩‍🚀.txt").isFile(), Arrays.toString(new File(shared, "new").list()));
            }
        }
    }

    private static String[] and(String[] base, String... more) {
        return Stream.concat(Arrays.stream(base), Arrays.stream(more)).toArray(String[]::new);
    }

    @Test(seconds = 120)
    public void wget() throws Exception {
        if (!has("wget")) return;
        File top = Check.folder(), here = fill(new File(top, "here"));
        try (Served s = new Served(here, Rights.READ)) {
            run(top, "wget", "-q", "-r", "-nH", "-P", "back", "--user=any", "--password=" + Served.CODE, "ftp://127.0.0.1:" + s.ftp + "/");
            Map<String, String> back = all(new File(top, "back"), false);
            back.remove(".listing");
            same(all(here, false), back);
        }
    }
}
