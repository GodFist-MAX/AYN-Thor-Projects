package dev.thorfiles.share;

import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.EmptySource;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** The small parts of the sharing, each on its own. */
public final class PiecesTest {
    @Test
    public void codes() throws Exception {
        long[] now = {5};
        CodeCheck c = new CodeCheck("012345", () -> now[0]);
        InetAddress a = InetAddress.getByName("10.0.0.1"), b = InetAddress.getByName("10.0.0.2");
        that(c.right(a, "012345") && c.right(a, " 012 345 ") && c.right(a, "012-345"), "The right one");
        that(!c.right(a, "12345") && !c.right(a, "") && c.wait(a) == 0, "Two tries are free");
        that(!c.right(a, "999999"), "The third one");
        that(c.wait(a) == 5 || c.wait(a) == 6, "Then it takes a while: " + c.wait(a));
        that(!c.right(a, "012345"), "Also for the right one");
        that(c.right(b, "012345"), "But not for others");
        now[0] += 6_000_000_000L;
        that(c.wait(a) == 0 && !c.right(a, "1") && c.wait(a) >= 10, "Then twice as long: " + c.wait(a));
        now[0] += 11_000_000_000L;
        that(c.right(a, "012345") && !c.right(a, "1") && c.wait(a) == 0, "The right one makes up for it");
        // One device with many addresses.
        CodeCheck six = new CodeCheck("012345", () -> now[0]);
        for (int i = 0; i < 3; i++) six.right(InetAddress.getByName("2001:db8:1:2::" + i), "1");
        that(six.wait(InetAddress.getByName("2001:db8:1:2:ffff::1")) > 0 && six.wait(InetAddress.getByName("2001:db8:1:3::1")) == 0, "IPv6");
        int tries = 0;
        for (int i = 0; !c.over(); i++, tries++) c.right(InetAddress.getByName("10.0.1." + i), "1");
        same(45, tries);
        that(!c.right(b, "012345"), "After the end, no code is right");
        for (int i = 0; i < 1000; i++) that(CodeCheck.isCode(CodeCheck.random()), "six digits");
    }

    @Test
    public void networks() throws Exception {
        Local l = new Local(InetAddress.getByName("192.168.178.20"), 24);
        that(l.near(InetAddress.getByName("192.168.178.255")) && !l.near(InetAddress.getByName("192.168.179.1")) && !l.near(InetAddress.getByName("8.8.8.8")), "24 bits");
        that(!l.near(InetAddress.getByName("fe80::1")), "another kind");
        Local m = new Local(InetAddress.getByName("172.16.5.4"), 20);
        that(m.near(InetAddress.getByName("172.16.15.255")) && !m.near(InetAddress.getByName("172.16.16.0")), "20 bits");
        that(!new Local(InetAddress.getByName("10.0.0.1"), 0).near(InetAddress.getByName("10.0.0.2")), "0 bits would be everybody");
        String six = new Local(InetAddress.getByName("2001:db8::1"), 64).host();
        that(six.equals("[2001:db8:0:0:0:0:0:1]") || six.equals("[2001:db8::1]"), six); // Android writes the short form.
    }

    @Test
    public void names() {
        same("a_b_c_.txt", SharedFolder.plain("a:b?c*.txt"));
        same("_", SharedFolder.plain("..."));
        same("x.tar.gz", SharedFolder.plain("x.tar.gz"));
        String longest = SharedFolder.plain("ä".repeat(200) + ".jpeg");
        that(longest.endsWith("ä.jpeg") && longest.getBytes(StandardCharsets.UTF_8).length <= 240, longest);
        that(SharedFolder.plain("😀".repeat(100)).codePoints().allMatch(c -> c == 0x1f600), "Whole signs only");
        same("_.txt", SharedFolder.plain("\udc80.txt"));
    }

    @Test
    public void forms() throws Exception {
        String name = "\\\\".repeat(8_000);
        String form = "--b\r\nContent-Disposition: form-data; name=\"f\"; filename=\"" + name + "\"\r\n\r\nx\r\n--b--\r\n";
        Multipart m = new Multipart(new ByteArrayInputStream(form.getBytes(StandardCharsets.UTF_8)), "multipart/form-data; boundary=b");
        Multipart.Part p = m.next();
        same("f", p.name);
        same(name, p.file);
        same("x", p.text(5));
        that(m.next() == null, "the end");
    }

    /** A vault that is open in the app while a guest moves its folder would lose what is changed in it. */
    @Test
    public void openVaults() throws Exception {
        File top = Check.folder();
        that(new File(top, "a/vault/x").mkdirs() && new File(top, "b").mkdir(), "the folders");
        List<String> news = Collections.synchronizedList(new ArrayList<>());
        FileSource vault = Sources.put(new EmptySource("sharetest-vault", null) {
            @Override
            public File keptIn() {
                return new File(top, "a/vault");
            }

            @Override
            public Closeable lock(Stop stop) {
                news.add("locked, folder " + (keptIn().isDirectory() ? "here" : "gone"));
                return () -> news.add("unlocked, folder " + (keptIn().isDirectory() ? "here" : "gone"));
            }
        });
        Closeable ears = Events.listen(new Events.Listener() {
            @Override
            public void moved(String source, String from, String toSource, String to) {
                if (source.equals("sharetest")) news.add(from + " is " + to);
            }
        });
        try {
            InetAddress guest = InetAddress.getByName("10.0.0.1");
            SharedFolder f = new SharedFolder(new DeviceSource("sharetest", "Test", top, null), "/", Rights.ALL, false);
            f.move("/b", "/c", guest, Stop.NEVER);
            same(List.of("/b is /c"), news);
            f.move("/a", "/c/a", guest, Stop.NEVER);
            same(List.of("/b is /c", "locked, folder here", "unlocked, folder gone", "/a is /c/a"), news);
            f.move("/c/a", "/a", guest, Stop.NEVER);
            news.clear();
            f.delete("/a", guest, Stop.NEVER);
            same(List.of("locked, folder here", "unlocked, folder gone"), news);
        } finally {
            ears.close();
            Sources.drop(vault.id());
        }
    }

    @Test
    public void programs() {
        same("Firefox on Windows", Guest.program("Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:130.0) Gecko/20100101 Firefox/130.0"));
        same("Edge on Windows", Guest.program("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0 Safari/537.36 Edg/129.0"));
        same("Chrome on Android", Guest.program("Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0 Mobile Safari/537.36"));
        same("Safari on iPhone", Guest.program("Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"));
        same("Safari on Mac", Guest.program("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15"));
        same("curl", Guest.program("curl/8.5.0"));
        same("Unknown program", Guest.program("<script>alert(1)</script>"));
        same("Unknown program", Guest.program(""));
        same("Unknown program", Guest.program(null));
    }

    @Test
    public void zip() throws Exception {
        List<ZipOut.Entry> all = new ArrayList<>();
        all.add(new ZipOut.Entry("empty.txt", false, 0, 1_700_000_000_000L));
        all.add(new ZipOut.Entry("Folder ä", true, -1, -1));
        for (int n : new int[] {1, 65_534, 65_535, 65_536, 200_000}) all.add(new ZipOut.Entry("Folder ä/" + n + ".bin", false, n, 315_532_800_000L + n * 1000L));
        // More than the old kind of ZIP can count.
        for (int i = 0; i < 66_000; i++) all.add(new ZipOut.Entry("many/" + i, false, 3, 0));
        File f = new File(Check.folder(), "a.zip");
        write(f, all);
        same(ZipOut.size(all), f.length(), "the size that was announced");
        try (ZipFile z = new ZipFile(f)) {
            same(all.size(), z.size());
            for (ZipOut.Entry e : all.subList(0, 20)) {
                ZipEntry got = z.getEntry(e.folder ? e.name + "/" : e.name);
                that(got != null, e.name);
                same(e.size, got.getSize(), e.name);
                byte[] b = z.getInputStream(got).readAllBytes();
                same(e.size, (long) b.length, e.name);
                for (byte x : b) if (x != 7) throw new AssertionError(e.name);
            }
        }
        // Tools of the system have to read it, too, where there are any.
        if (new File("/usr/bin/unzip").exists()) {
            Process p = new ProcessBuilder("unzip", "-tq", f.getPath()).redirectErrorStream(true).start();
            String say = new String(p.getInputStream().readAllBytes());
            that(p.waitFor() == 0, say);
        }
        all.set(0, new ZipOut.Entry("short.txt", false, 10, 0));
        ZipOut z = new ZipOut(OutputStream.nullOutputStream());
        z.begin(all.get(0));
        z.write(new byte[9], 0, 9);
        Check.fails(IOException.class, z::end);
        Check.fails(IOException.class, () -> z.write(new byte[2], 0, 2));
    }

    private static void write(File f, List<ZipOut.Entry> all) throws Exception {
        byte[] b = new byte[50_000];
        Arrays.fill(b, (byte) 7);
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(f), 1 << 20)) {
            ZipOut z = new ZipOut(out);
            for (ZipOut.Entry e : all) {
                z.begin(e);
                for (long left = e.size; left > 0; left -= Math.min(left, b.length)) z.write(b, 0, (int) Math.min(left, b.length));
                z.end();
            }
            z.finish();
        }
    }

    @Test(seconds = 600)
    public void hugeZip() throws Exception {
        if (!Boolean.getBoolean("big")) return;
        List<ZipOut.Entry> all = new ArrayList<>();
        all.add(new ZipOut.Entry("small", false, 5, 0));
        all.add(new ZipOut.Entry("huge", false, 5_000_000_000L, 0));
        all.add(new ZipOut.Entry("almost huge", false, 4_294_900_000L, 0));
        all.add(new ZipOut.Entry("after it", false, 5, 0));
        File f = new File(Check.folder(), "a.zip");
        write(f, all);
        same(ZipOut.size(all), f.length());
        try (ZipFile z = new ZipFile(f)) {
            for (Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements();) System.out.println("      " + e.nextElement().getName());
            same(5_000_000_000L, z.getEntry("huge").getSize());
            same(5, z.getInputStream(z.getEntry("after it")).readAllBytes().length);
        }
        Process p = new ProcessBuilder("unzip", "-tq", f.getPath()).redirectErrorStream(true).start();
        String say = new String(p.getInputStream().readAllBytes());
        that(p.waitFor() == 0, say);
        p = new ProcessBuilder("python3", "-c", "import zipfile,sys; print(zipfile.ZipFile(sys.argv[1]).testzip())", f.getPath()).redirectErrorStream(true).start();
        same("None", new String(p.getInputStream().readAllBytes()).trim());
        p.waitFor();
    }
}
