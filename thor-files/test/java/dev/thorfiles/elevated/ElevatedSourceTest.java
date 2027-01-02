package dev.thorfiles.elevated;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Space;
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
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** The source in the app and the worker in the other process, with a folder in place of the device. */
public class ElevatedSourceTest {
    private static final String SHARED = "/storage/emulated/0", APP = "/data/data/org.example.app", OTHER = "/data/data/org.example.other";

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
        /** A folder that its app replaces with a link to the other app's, as soon as something of it is held. */
        Path swapped;

        @Override
        public Held hold(File f) throws IOException {
            Held h = Rights.super.hold(f);
            if (swapped == null || !h.real().toPath().startsWith(swapped.toRealPath())) return h;
            Path now = swapped.resolveSibling("moved"), rest = swapped.toRealPath().relativize(h.real().toPath());
            Files.move(swapped, now);
            Files.createSymbolicLink(swapped, path(OTHER));
            swapped = null;
            return new Held() {
                @Override
                public File real() {
                    return h.real();
                }

                @Override
                public File way() {
                    return now.resolve(rest).toFile();
                }

                @Override
                public void close() {
                }
            };
        }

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

    /** Android's shared storage has no links. */
    private boolean link(String at, String to) throws IOException {
        try {
            Files.createSymbolicLink(path(at), path(to));
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            return false;
        }
    }

    @Test
    public void aLinkLeadsToNoChangeElsewhere() throws IOException {
        yes = false;
        if (!link("/data/local/tmp/etc", "/system/etc") || !link("/data/local/tmp/hosts", "/system/etc/hosts")) return;
        Check.fails(SourceException.Kind.DENIED, () -> write(source, "/data/local/tmp/etc/hosts", "changed", true));
        Check.fails(SourceException.Kind.DENIED, () -> source.delete("/data/local/tmp/etc/hosts", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.makeFolder("/data/local/tmp/etc/new", Stop.NEVER));
        Check.same(3, asked.size());
        for (String s : asked) Check.that(s.startsWith("/system /system/etc/"), "the question names the real place: " + s);

        Check.same("/system/etc/hosts", source.follow("/data/local/tmp/hosts", Stop.NEVER));
        Check.that(source.stat("/data/local/tmp/hosts", Stop.NEVER).link, "a link shows as one");
        Check.same("127.0.0.1 localhost", new String(SourceContract.read(source, "/data/local/tmp/hosts")));
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> source.setTime("/data/local/tmp/hosts", 1000, Stop.NEVER));
        Check.that(Files.getLastModifiedTime(path("/system/etc/hosts")).toMillis() > 1000, "its time stays");
        // The link itself lies in a free place, so that is what goes away, and not what it leads to.
        source.delete("/data/local/tmp/hosts", Stop.NEVER);
        source.delete("/data/local/tmp/etc", Stop.NEVER);
        Check.same("127.0.0.1 localhost", text("/system/etc/hosts"));
        Check.same(3, asked.size());
    }

    /** An app could make such a link to get at what only root can read or change. */
    @Test
    public void noLinkLeadsOutOfAnAppsFolder() throws IOException {
        put(OTHER + "/account", "secret");
        if (!link(APP + "/files/account", OTHER + "/account") || !link(APP + "/files/other", OTHER) || !link(APP + "/files/etc", "/system/etc")) return;
        SourceException why = Check.fails(SourceException.Kind.DENIED, () -> source.open(APP + "/files/account", Stop.NEVER));
        Check.that(why.getMessage().startsWith("“account” leads out of the folder of org.example.app, to " + OTHER + "/account."), why.getMessage());
        Check.fails(SourceException.Kind.DENIED, () -> source.open(APP + "/files/other/account", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.open(APP + "/files/etc/hosts", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.list(APP + "/files/other", i -> { }, Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> write(source, APP + "/files/other/account", "changed", true));
        Check.fails(SourceException.Kind.DENIED, () -> write(source, APP + "/files/other/new", "new", false));
        Check.fails(SourceException.Kind.DENIED, () -> write(source, APP + "/files/etc/hosts", "changed", true));
        Check.fails(SourceException.Kind.DENIED, () -> source.makeFolder(APP + "/files/other/new", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.delete(APP + "/files/other/account", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.setTime(APP + "/files/other/account", 1000, Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.move(APP + "/files/other/account", APP + "/files/mine", Stop.NEVER));
        Check.fails(SourceException.Kind.DENIED, () -> source.move(APP + "/files/settings.xml", APP + "/files/other/settings.xml", Stop.NEVER));
        Check.same(Collections.emptyList(), asked, "questions about places that the link only pretends to be");
        Check.same(Collections.singleton("account"), SourceContract.list(source, OTHER).keySet());
        Check.same("secret", text(OTHER + "/account"));
        Check.same("127.0.0.1 localhost", text("/system/etc/hosts"));

        // Where it leads can still be seen, and the way there is open for the user.
        Check.same(OTHER + "/account", source.follow(APP + "/files/account", Stop.NEVER));
        Check.same("secret", new String(SourceContract.read(source, OTHER + "/account")));
        source.move(APP + "/files/account", APP + "/files/renamed", Stop.NEVER);
        source.delete(APP + "/files/renamed", Stop.NEVER);
        source.delete(APP + "/files/other", Stop.NEVER);
        Check.same("secret", text(OTHER + "/account"));
    }

    @Test
    public void linksInsideAnAppsFolderWork() throws IOException {
        String shared = SHARED + "/Android/data/org.example.app";
        if (!link(APP + "/save", shared + "/files/save.dat") || !link(APP + "/more", shared + "/files") || !link(APP + "/settings", APP + "/files/settings.xml")) return;
        Check.same("level 7", new String(SourceContract.read(source, APP + "/save")));
        Check.same("<a/>", new String(SourceContract.read(source, APP + "/settings")));
        Check.same(Collections.singleton("save.dat"), SourceContract.list(source, APP + "/more").keySet());
        write(source, APP + "/more/new", "new", false);
        Check.same("new", text(shared + "/files/new"));
    }

    /** The app has all the time in the world to do that between two calls, and with some luck also within one. */
    @Test
    public void aLinkThatComesInBetweenLeadsNowhere() throws Throwable {
        put(OTHER + "/settings.xml", "secret");
        if (!link(APP + "/try", OTHER)) return;
        String folder = APP + "/files", file = folder + "/settings.xml";
        List<Check.Body> calls = Arrays.asList(
                () -> Check.same("<a/>", new String(SourceContract.read(source, file))),
                () -> Check.same(Collections.singleton("settings.xml"), SourceContract.list(source, folder).keySet()),
                () -> write(source, file, "changed", true),
                () -> write(source, folder + "/new", "new", false),
                () -> source.makeFolder(folder + "/folder", Stop.NEVER),
                // It looks for both places, and the second one leads out by then.
                () -> Check.fails(SourceException.Kind.DENIED, () -> source.move(file, folder + "/renamed", Stop.NEVER)),
                () -> source.delete(file, Stop.NEVER));
        for (Check.Body call : calls) {
            rights.swapped = path(folder);
            call.run();
            Check.that(rights.swapped == null && Files.isSymbolicLink(path(folder)), "the link came in between");
            Check.same(Collections.singleton("settings.xml"), SourceContract.list(source, OTHER).keySet());
            Check.same("secret", text(OTHER + "/settings.xml"));
            Files.delete(path(folder));
            Files.move(path(APP + "/moved"), path(folder));
        }
        Check.same(new TreeSet<>(Arrays.asList("folder", "new")), new TreeSet<>(SourceContract.list(source, folder).keySet()), "what the calls have done");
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

    /** Something that keeps its files in a folder of the shared storage, as an open vault does. */
    private static final class Keeper implements FileSource {
        private final DeviceSource files = new DeviceSource("keeper", "Papers", Check.folder(), null);
        boolean busy;
        int locks, held;

        @Override
        public File keptIn() {
            return new File(SHARED + "/Secret/Papers");
        }

        @Override
        public Closeable lock(Stop stop) throws IOException {
            if (busy) {
                stop.check();
                throw new AssertionError("it would wait for ever");
            }
            locks++;
            held++;
            return () -> held--;
        }

        @Override
        public String id() {
            return files.id();
        }

        @Override
        public String name() {
            return files.name();
        }

        @Override
        public Set<Can> can() {
            return files.can();
        }

        @Override
        public FileItem stat(String path, Stop stop) throws IOException {
            return files.stat(path, stop);
        }

        @Override
        public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
            files.list(folder, out, stop);
        }

        @Override
        public SeekableByteChannel open(String path, Stop stop) throws IOException {
            return files.open(path, stop);
        }

        @Override
        public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
            return files.write(path, size, replace, stop);
        }

        @Override
        public void makeFolder(String path, Stop stop) throws IOException {
            files.makeFolder(path, stop);
        }

        @Override
        public void move(String from, String to, Stop stop) throws IOException {
            files.move(from, to, stop);
        }

        @Override
        public boolean copyInside(String from, String to, Stop stop) {
            return false;
        }

        @Override
        public void delete(String path, Stop stop) throws IOException {
            files.delete(path, stop);
        }

        @Override
        public void setTime(String path, long modified, Stop stop) throws IOException {
            files.setTime(path, modified, stop);
        }

        @Override
        public Space space(String path, Stop stop) throws IOException {
            return files.space(path, stop);
        }

        @Override
        public Closeable watch(String folder, Runnable changed) {
            return null;
        }

        @Override
        public String follow(String link, Stop stop) throws IOException {
            return files.follow(link, stop);
        }
    }

    /** An open vault can't see what root does to its folder, because Android's shared storage doesn't show it. */
    @Test
    public void whatKeepsItsFilesThereIsLockedFirst() throws IOException {
        String raw = "/data/media/0";
        for (String f : new String[] {SHARED + "/Secret/Papers/data", SHARED + "/Secrets", raw + "/Secret/Papers/data"}) Files.createDirectories(path(f));
        put(raw + "/Secret/Papers/vault.key", "the key");
        Keeper keeper = new Keeper();
        Sources.put(keeper);
        try {
            source.list(raw + "/Secret/Papers", i -> { }, Stop.NEVER);
            write(source, SHARED + "/Secrets/a", "a", false);
            source.makeFolder(raw + "/Secret/Papers 2", Stop.NEVER);
            source.delete(raw + "/Secret/Papers 2", Stop.NEVER);
            write(source, APP + "/files/a", "a", false);
            Check.same(0, keeper.locks, "locks for work somewhere else");

            source.delete(raw + "/Secret/Papers/vault.key", Stop.NEVER);
            Check.same(1, keeper.locks);
            try (FileSink s = source.write(raw + "/Secret/Papers/vault.key", 1, false, Stop.NEVER)) {
                Check.same(1, keeper.held, "nobody unlocks it while a file is on its way");
                s.write(1);
                s.commit();
            }
            source.makeFolder(SHARED + "/Secret/Papers/data/new", Stop.NEVER);
            source.move(raw + "/Secret", raw + "/Other", Stop.NEVER);
            source.move(SHARED + "/Secrets", SHARED + "/Secret/Papers/Secrets", Stop.NEVER);
            Check.same(5, keeper.locks);
            Check.same(0, keeper.held, "and it can be unlocked again");

            keeper.busy = true;
            SourceException why = Check.fails(SourceException.Kind.DENIED, () -> source.delete(SHARED + "/Secret/Papers/Secrets", Stop.NEVER));
            Check.that(why.getMessage().contains("“Papers”"), why.getMessage());
            Check.fails(SourceException.Kind.DENIED, () -> write(source, SHARED + "/Secret/Papers/vault.key", "x", false));
            Check.that(Files.exists(path(SHARED + "/Secret/Papers/Secrets")) && !Files.exists(path(SHARED + "/Secret/Papers/vault.key")), "nothing has changed");
        } finally {
            Sources.drop(keeper.id());
        }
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
