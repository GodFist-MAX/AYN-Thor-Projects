package dev.thorfiles.elevated;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

/** The source in the app and the worker in the other process, with a folder in place of the device. */
public class ElevatedSourceTest {
    private static final String SHARED = "/storage/emulated/0", APP = "/data/data/org.example.app";

    private final File root = Check.folder();
    /** What was asked, and what the user says to it. */
    private final List<String> asked = new ArrayList<>();
    private boolean yes = true;
    private final FakeRights rights = new FakeRights();
    private final Worker worker;
    private boolean dead;
    private int biggest;
    private final Line line = (call, pages) -> {
        if (dead) throw new IOException("nobody there");
        biggest = Math.max(biggest, call.length);
        byte[] answer = workerOf().answer(call.clone(), pages == null ? null : page -> {
            biggest = Math.max(biggest, page.length);
            return pages.page(page.clone());
        });
        biggest = Math.max(biggest, answer.length);
        return answer;
    };
    private final ElevatedSource source = new ElevatedSource("root", "Device (root)", "Root isn't there any more.", stop -> line, (area, path, stop) -> {
        asked.add(area + " " + path);
        return yes;
    });

    public ElevatedSourceTest() throws IOException {
        worker = new Worker(root, rights);
        for (String f : new String[] {SHARED + "/Download", SHARED + "/Android/data/org.example.app/files", APP + "/files", "/data/data/org.example.other",
                "/data/app", "/data/local/tmp", "/system/etc", "/vendor/lib"}) {
            Files.createDirectories(path(f));
        }
        put("/system/etc/hosts", "127.0.0.1 localhost");
        put(APP + "/files/settings.xml", "<a/>");
        put(SHARED + "/Android/data/org.example.app/files/save.dat", "level 7");
    }

    private Worker workerOf() {
        return worker;
    }

    private Path path(String p) {
        return root.toPath().resolve(p.substring(1));
    }

    private void put(String p, String text) throws IOException {
        Files.write(path(p), text.getBytes());
    }

    private String text(String p) throws IOException {
        return new String(Files.readAllBytes(path(p)));
    }

    private static void write(ElevatedSource s, String path, String text, boolean replace) throws IOException {
        SourceContract.write(s, path, text.getBytes(), replace);
    }

    /** Remembers who got whose rights. Every folder below "data/data" belongs to somebody else. */
    private final class FakeRights implements Rights {
        final List<String> given = new ArrayList<>();
        boolean refuses;

        private String at(File f) {
            String p = f.getPath().substring(realRoot().length());
            return p.isEmpty() ? "/" : p;
        }

        @Override
        public void give(File model, File item) throws IOException {
            if (refuses) throw new IOException("no");
            Check.same(0L, item.isDirectory() ? 0L : item.length(), "rights come before the first byte");
            given.add(at(model) + " > " + (FileSink.isPart(item.getName()) ? at(item.getParentFile()) + "/(new)" : at(item)));
        }

        @Override
        public boolean same(File folder, File other) {
            return owner(at(folder)).equals(owner(at(other)));
        }

        private String owner(String p) {
            String[] n = p.split("/");
            return p.startsWith("/data/data/") ? n[3] : "";
        }
    }

    private String realRoot() {
        try {
            return root.getCanonicalPath();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    // What every source has to keep to.

    @Test
    public void keepsToTheContract() throws IOException {
        Files.createDirectories(path(SHARED + "/new"));
        SourceContract.writing(source, SHARED + "/new");
        Files.createDirectories(path(APP + "/new"));
        SourceContract.writing(source, APP + "/new");
        Map<String, byte[]> files = new HashMap<>();
        files.put("/system/etc/hosts", "127.0.0.1 localhost".getBytes());
        byte[] big = SourceContract.bytes(700_001, 5);
        Files.write(path("/system/big.bin"), big);
        files.put("/system/big.bin", big);
        SourceContract.reading(source, files);
        Check.same(Collections.emptyList(), asked, "questions about the user's own files");
        Check.that(biggest < 200_000, "the biggest message had " + biggest + " bytes");
    }

    @Test
    public void listsAFolderThatAppsCannotSee() throws IOException {
        Map<String, FileItem> all = SourceContract.list(source, SHARED + "/Android/data/org.example.app/files");
        Check.same(Collections.singleton("save.dat"), all.keySet());
        FileItem i = all.get("save.dat");
        Check.same(SHARED + "/Android/data/org.example.app/files/save.dat", i.path);
        Check.same(7L, i.size);
        Check.that(!i.folder && !i.link && i.modified > 1_000_000_000_000L, "a file with its time: " + i.modified);
        Check.same("level 7", new String(SourceContract.read(source, i.path)));
    }

    @Test
    public void bigFoldersComeInParts() throws IOException {
        Path many = Files.createDirectory(path("/data/local/tmp/many"));
        TreeSet<String> names = new TreeSet<>();
        for (int i = 0; i < 3000; i++) {
            String n = "a file with a rather long name, number " + i + ".txt";
            Files.createFile(many.resolve(n));
            names.add(n);
        }
        biggest = 0;
        Check.same(names, new TreeSet<>(SourceContract.list(source, "/data/local/tmp/many").keySet()));
        Check.that(biggest < 40_000, "the biggest part had " + biggest + " bytes");

        StopSwitch stop = new StopSwitch();
        AtomicInteger n = new AtomicInteger();
        Check.fails(StoppedException.class, () -> source.list("/data/local/tmp/many", i -> {
            if (n.incrementAndGet() == 10) stop.stop();
        }, stop));
        Check.same(10, n.get(), "items after the stop");

        Check.fails(IllegalStateException.class, () -> source.list("/data/local/tmp/many", i -> {
            throw new IllegalStateException("the caller's own fault");
        }, Stop.NEVER));
    }

    @Test
    public void callsInsideAListWork() throws IOException {
        List<String> found = new ArrayList<>();
        walk("/", found);
        Check.that(found.contains(APP + "/files/settings.xml") && found.contains("/system/etc/hosts"), "walked through everything: " + found);
    }

    private void walk(String folder, List<String> found) throws IOException {
        IOException[] failed = {null};
        source.list(folder, i -> {
            found.add(i.path);
            try {
                if (i.folder) walk(i.path, found);
            } catch (IOException e) {
                failed[0] = e;
            }
        }, Stop.NEVER);
        if (failed[0] != null) throw failed[0];
    }

    @Test
    public void readsFromAnywhere() throws IOException {
        byte[] data = SourceContract.bytes(1_000_000, 3);
        Files.write(path("/data/local/tmp/x"), data);
        Random r = new Random(4);
        try (SeekableByteChannel c = source.open("/data/local/tmp/x", Stop.NEVER)) {
            for (int i = 0; i < 2000; i++) {
                int at = r.nextInt(data.length + 1000), want = 1 + r.nextInt(r.nextInt(20) == 0 ? 400_000 : 3000);
                if (r.nextInt(3) > 0) at = (int) c.position();
                c.position(at);
                ByteBuffer b = ByteBuffer.allocate(want);
                int n = c.read(b);
                if (at >= data.length) {
                    Check.same(-1, n);
                    continue;
                }
                Check.that(n > 0 && n <= want, n + " bytes");
                Check.same((long) at + n, c.position());
                Check.same(Arrays.copyOfRange(data, at, at + n), Arrays.copyOf(b.array(), n), "from " + at);
            }
        }
    }

    @Test
    public void refusesWhatHasNoContents() throws IOException {
        if (!new File("/dev/zero").exists()) return;
        ElevatedSource real = new ElevatedSource("root", "Device", "", stop -> (call, pages) -> new Worker(new File("/"), rights).answer(call, pages), null);
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> real.open("/dev/zero", Stop.NEVER));
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> real.open("/dev", Stop.NEVER));
    }

    // What belongs to Android.

    @Test
    public void asksBeforeItChangesAndroid() throws IOException {
        yes = false;
        Check.fails(SourceException.Kind.DENIED, () -> write(source, "/system/etc/hosts", "changed", true));
        Check.fails(SourceException.Kind.DENIED, () -> write(source, "/system/etc/new", "new", false));
        Check.fails(SourceException.Kind.DENIED, () -> source.delete("/system/etc/hosts", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.makeFolder("/vendor/lib/new", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.setTime("/system/etc/hosts", 1000, Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.move("/system/etc/hosts", "/system/etc/hosts2", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.move("/system/etc/hosts", SHARED + "/hosts", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.move(SHARED + "/Download", "/system/Download", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.delete("/data/data/org.example.other", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.makeFolder("/data/app/new", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.makeFolder("/new", Stop.NEVER));
        Check.same(Arrays.asList("/system /system/etc/hosts", "/system /system/etc/new", "/system /system/etc/hosts", "/vendor /vendor/lib/new",
                "/system /system/etc/hosts", "/system /system/etc/hosts", "/system /system/etc/hosts", "/system /system/Download",
                "/data/data /data/data/org.example.other", "/data/app /data/app/new", "/new /new"), asked);
        Check.same("127.0.0.1 localhost", text("/system/etc/hosts"));
        Check.same(Collections.singleton("hosts"), SourceContract.list(source, "/system/etc").keySet(), "what is there after eleven times no");

        yes = true;
        asked.clear();
        write(source, "/system/etc/hosts", "changed", true);
        Check.same("changed", text("/system/etc/hosts"));
        source.delete("/system/etc/hosts", Stop.NEVER);
        Check.same(2, asked.size(), "every single change asks again: " + asked);
        source.move("/vendor/lib", "/system/lib", Stop.NEVER);
        Check.same(Arrays.asList("/vendor /vendor/lib", "/system /system/lib"), asked.subList(2, 4));
    }

    @Test
    public void oneYesIsEnoughForOnePieceOfWork() throws IOException {
        Closeable copy = source.busy(), other = source.busy();
        for (int i = 0; i < 5; i++) write(source, "/system/etc/" + i, "x", false);
        source.makeFolder("/vendor/a", Stop.NEVER);
        source.makeFolder("/vendor/b", Stop.NEVER);
        Check.same(Arrays.asList("/system /system/etc/0", "/vendor /vendor/a"), asked);
        copy.close();
        copy.close();
        source.delete("/vendor/a", Stop.NEVER);
        Check.same(2, asked.size(), "something still goes on");
        other.close();
        source.delete("/vendor/b", Stop.NEVER);
        Check.same(3, asked.size(), "and now it asks again");
    }

    @Test
    public void aLinkLeadsToNoChangeElsewhere() throws IOException {
        yes = false;
        try {
            Files.createSymbolicLink(path(APP + "/files/link"), path("/system/etc"));
            Files.createSymbolicLink(path(APP + "/hosts"), path("/system/etc/hosts"));
        } catch (IOException | UnsupportedOperationException e) {
            return; // Android's shared storage has no links.
        }
        Check.fails(SourceException.Kind.DENIED, () -> write(source, APP + "/files/link/hosts", "changed", true));
        Check.fails(SourceException.Kind.DENIED, () -> source.delete(APP + "/files/link/hosts", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.makeFolder(APP + "/files/link/new", Stop.NEVER));
        Check.same(3, asked.size());
        for (String s : asked) Check.that(s.startsWith("/system /system/etc/"), "the question names the real place: " + s);

        Check.same("/system/etc/hosts", source.follow(APP + "/hosts", Stop.NEVER));
        Check.that(source.stat(APP + "/hosts", Stop.NEVER).link, "a link shows as one");
        Check.same("127.0.0.1 localhost", new String(SourceContract.read(source, APP + "/hosts")));
        // The link itself lies in the app's folder, so that is what goes away, and not what it leads to.
        source.delete(APP + "/hosts", Stop.NEVER);
        source.delete(APP + "/files/link", Stop.NEVER);
        Check.same("127.0.0.1 localhost", text("/system/etc/hosts"));
        Check.same(3, asked.size());
    }

    @Test
    public void noQuestionAboutWhatCannotBeDone() throws IOException {
        File etc = path("/system/etc").toFile();
        if (!etc.setWritable(false) || Files.isWritable(etc.toPath())) return; // Root, or storage without rights.
        try {
            Check.fails(SourceException.Kind.DENIED, () -> source.delete("/system/etc/hosts", Stop.NEVER));
            Check.same(Collections.emptyList(), asked);
        } finally {
            Check.that(etc.setWritable(true), "can be deleted again");
        }
    }

    @Test
    public void onlySharedStorageHasATrash() throws IOException {
        source.makeFolder(source.volume(SHARED + "/Android/data/org.example.app") + "/.thorfiles", Stop.NEVER);
        for (String p : new String[] {APP + "/files", "/system/etc", "/data/local/tmp"}) {
            Check.fails(SourceException.Kind.UNSUPPORTED, () -> source.makeFolder(source.volume(p) + "/.thorfiles", Stop.NEVER));
        }
        Check.same(Collections.emptyList(), asked);
    }

    // Owners and rights.

    @Test
    public void newFilesBelongToWhereTheyAre() throws IOException {
        write(source, APP + "/files/new.txt", "a", false);
        write(source, APP + "/files/new.txt", "b", true);
        source.makeFolder(APP + "/files/folder", Stop.NEVER);
        Check.same(Arrays.asList(APP + "/files > " + APP + "/files/(new)", APP + "/files/new.txt > " + APP + "/files/(new)",
                APP + "/files > " + APP + "/files/folder"), rights.given);
    }

    @Test
    public void aFileStaysWhenItsRightsCannot() throws IOException {
        rights.refuses = true;
        Check.fails(SourceException.Kind.DENIED, () -> write(source, APP + "/files/settings.xml", "<b/>", true));
        Check.same("<a/>", text(APP + "/files/settings.xml"));
        Check.same(Collections.singleton("settings.xml"), SourceContract.list(source, APP + "/files").keySet(), "nothing left behind");
        write(source, APP + "/files/new.txt", "a", false);
        Check.same("a", text(APP + "/files/new.txt"));
    }

    @Test
    public void toAnotherOwnerItIsACopy() throws IOException {
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> source.move(APP + "/files/settings.xml", "/data/data/org.example.other/settings.xml", Stop.NEVER));
        Check.same("<a/>", text(APP + "/files/settings.xml"));
        source.move(APP + "/files/settings.xml", APP + "/settings.xml", Stop.NEVER);
        Check.same("<a/>", text(APP + "/settings.xml"));
    }

    // When the other process ends.

    @Test
    public void saysWhenTheOtherProcessIsGone() throws IOException {
        SeekableByteChannel c = source.open(APP + "/files/settings.xml", Stop.NEVER);
        FileSink s = source.write(APP + "/files/half", 10, false, Stop.NEVER);
        Check.same(APP + "/files", new File(s.part()).getParent(), "the unfinished file can be found again");
        Check.that(Files.exists(path(s.part())), "it is there");
        dead = true;
        Check.fails(SourceException.Kind.OFFLINE, () -> source.stat("/", Stop.NEVER));
        Check.fails(SourceException.Kind.OFFLINE, () -> source.list("/", i -> { }, Stop.NEVER));
        Check.fails(SourceException.Kind.OFFLINE, () -> c.read(ByteBuffer.allocate(10)));
        Check.fails(SourceException.Kind.OFFLINE, () -> {
            s.write(new byte[10]);
            s.commit();
        });
        c.close();
        s.close();
        Check.fails(ClosedChannelException.class, () -> c.read(ByteBuffer.allocate(10)));
        dead = false;
        Check.that(source.stat("/", Stop.NEVER).folder, "and back again");
    }

    @Test
    public void nonsenseDoesNoHarm() throws IOException {
        Random r = new Random(8);
        for (int i = 0; i < 20_000; i++) {
            byte[] call = new byte[r.nextInt(40)];
            r.nextBytes(call);
            if (call.length > 0) call[0] = (byte) r.nextInt(18);
            byte[] answer = worker.answer(call, page -> true);
            Check.that(answer.length > 0 && answer[0] >= Wire.DONE && answer[0] <= Wire.STOPPED, "an answer");
        }
        byte[] up = Wire.message(Wire.STAT, out -> out.writeUTF("/data/../system"));
        Check.same((byte) Wire.FAILED, worker.answer(up, null)[0]);
        Check.same("127.0.0.1 localhost", text("/system/etc/hosts"));
    }

    @Test
    public void knowsTheRoom() throws IOException {
        Check.that(source.space(SHARED + "/Download", Stop.NEVER).total > 0, "the shared storage has room");
        Check.that(source.space("/system/etc", Stop.NEVER).total > 0, "so has the system");
    }
}
