package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * A later version of the app has worked in the vault, or in another one that shares its folder. This version reads what
 * it can and says why it can't do more, and every byte that the later one wrote stays as it is.
 */
public class LaterVersionTest {
    private static final char[] PASSWORD = "seven green keys".toCharArray(), OTHER = "eight red doors".toCharArray();
    private static final byte[] TEXT = SourceContract.bytes(5000, 1);

    private final FakeDisk disk = new FakeDisk();
    private final KeyFile first;
    private final byte[] master, labelKey;
    /** The name of the second key file. */
    private final String own;

    public LaterVersionTest() throws IOException {
        Vault v = Vault.create(disk, PASSWORD, SlowKeyTest.QUICK, "");
        v.makeFolder("/f", Stop.NEVER);
        v.makeFolder("/empty", Stop.NEVER);
        TamperTest.write(v, "/f/deep", new byte[] {7});
        TamperTest.write(v, "/file", TEXT);
        first = v.keyFile();
        master = v.master();
        labelKey = Crypto.derive(master, first.vault, "thor-files vault 1 labels", Crypto.KEY);
        own = Vault.ownKey(first.vault);
    }

    private static byte[] version(byte[] of, int version) {
        byte[] b = of.clone();
        b[7] = (byte) version;
        return b;
    }

    private static byte[] withSum(byte[] of) throws Exception {
        byte[] b = of.clone();
        MessageDigest sum = MessageDigest.getInstance("SHA-256");
        sum.update(b, 0, 136);
        System.arraycopy(sum.digest(), 0, b, 136, 32);
        return b;
    }

    /** What a later version may make of a key file. */
    private static List<byte[]> later(KeyFile k) throws Exception {
        byte[] function = k.bytes(), two = withSum(version(k.bytes(), 2));
        ByteBuffer.wrap(function).putInt(28, 2);
        return Arrays.asList(two, withSum(function), version(k.bytes(), 2), withSum(version(k.bytes(), 255)), Arrays.copyOf(two, 24), Arrays.copyOf(two, 1000));
    }

    @Test
    public void tooShortToSayWhoseItIs() throws Exception {
        Check.fails(Kind.DAMAGED, () -> KeyFile.read(Arrays.copyOf(version(first.bytes(), 2), 23)));
        Check.fails(Kind.DAMAGED, () -> KeyFile.read(version(first.bytes(), 0)));
    }

    private static Map<String, byte[]> everything(FakeDisk d) {
        Map<String, byte[]> all = new TreeMap<>();
        for (String f : d.files()) all.put(f, d.get(f));
        for (String f : d.folders()) all.put(f, null);
        return all;
    }

    private static void unchanged(Map<String, byte[]> before, FakeDisk d, String what) {
        Map<String, byte[]> now = everything(d);
        Check.same(before.keySet(), now.keySet(), what);
        before.forEach((name, b) -> Check.same(b, now.get(name), what + ": " + name));
    }

    private static Checkup.Result check(Vault v) throws IOException {
        return Checkup.run(v, (p, n, of) -> { }, Stop.NEVER);
    }

    private static String place(FakeDisk d, Check.Body makes) throws Exception {
        Set<String> before = d.files();
        makes.run();
        Set<String> after = new TreeSet<>(d.files());
        after.removeAll(before);
        Check.same(1, after.size());
        return after.iterator().next();
    }

    private static Vault anyway(FakeDisk d, KeyFile... spares) throws IOException {
        return Vault.open(d, PASSWORD, Arrays.asList(spares), true);
    }

    // Key files

    @Test
    public void itsKeyFilesStay() throws Exception {
        for (byte[] b : later(first)) {
            for (String[] names : new String[][] {{Vault.KEY}, {own}, {"vault (2).key"}, {Vault.KEY, own}}) {
                FakeDisk d = disk.afterKill();
                for (String n : names) d.set(n, b);
                String what = String.join(", ", names) + " of version " + b[7] + " with " + b.length + " bytes";
                Map<String, byte[]> before = everything(d);
                Check.that(Vault.ids(d).stream().allMatch(id -> Arrays.equals(id, first.vault)), "it still is this vault's");
                Check.same(null, Vault.open(d, master, first), "the fingerprint asks for the password");
                Check.same(null, Vault.open(d, OTHER, first), "a wrong password");
                if (names.length == 2) {
                    Check.fails(Kind.UNSUPPORTED, () -> Vault.look(d));
                    Check.fails(Kind.UNSUPPORTED, () -> Vault.open(d, PASSWORD, null));
                    SourceException e = Check.fails(Vault.Unsure.class, () -> Vault.open(d, PASSWORD, first));
                    Check.that(e.getMessage().contains("newer version"), e.getMessage());
                }
                // One that this version knows is enough to open it without a question, also where the app has no copy of its own.
                for (Vault v : new Vault[] {names.length == 2 ? anyway(d, first) : Vault.open(d, PASSWORD, null), anyway(d, first)}) {
                    onlyReads(v);
                    v.close();
                }
                unchanged(before, d, what);
            }
        }
    }

    private static void onlyReads(Vault v) throws IOException {
        Check.that(v.onlyReading().contains("newer version"), "it says why");
        Check.same(0, Checkup.tidy(v, Stop.NEVER));
        Check.same(Arrays.asList("empty", "f", "file"), TamperTest.names(v, "/"));
        Check.same(TEXT, TamperTest.read(v, "/file"));
        Check.same(new byte[] {7}, TamperTest.read(v, "/f/deep"));
        for (Check.Body b : Arrays.<Check.Body>asList(
                () -> TamperTest.write(v, "/new", TEXT),
                () -> TamperTest.write(v, "/file", new byte[1]),
                () -> v.makeFolder("/g", Stop.NEVER),
                () -> v.move("/file", "/f/file", Stop.NEVER),
                () -> v.move("/f", "/g", Stop.NEVER),
                () -> v.setTime("/file", 5, Stop.NEVER),
                () -> v.delete("/file", Stop.NEVER),
                () -> v.delete("/empty", Stop.NEVER),
                () -> v.changePassword(OTHER, SlowKeyTest.QUICK),
                () -> Checkup.deleteUnreadable(v, Collections.singletonList("data/x")))) {
            Check.same(v.onlyReading(), Check.fails(Kind.DENIED, b).getMessage());
        }
        Checkup.Result r = check(v);
        Check.that(r.whole() && r.repaired.isEmpty(), "a check finds nothing wrong");
        Check.same("2 files, 2 folders", r.files + " files, " + r.folders + " folders");
    }

    /** There is something to repair everywhere, and the later version may know better what it is. */
    @Test
    public void nothingIsRepairedWhileItOnlyReads() throws Exception {
        Vault v = Vault.open(disk, PASSWORD, null);
        String lost = place(disk, () -> v.makeFolder("/lost", Stop.NEVER)), half = place(disk, () -> TamperTest.write(v, "/half", TEXT));
        TamperTest.write(v, "/lost/x", TEXT);
        disk.remove(lost);
        byte[] b = disk.get(half);
        b[100] ^= 1;
        disk.set(half, b);
        disk.makeFolder(Vault.folder(Id.random()));
        disk.set(Vault.newName(), Arrays.copyOf(b, 9000));
        String whole = place(disk, () -> TamperTest.write(v, "/whole", TEXT));
        byte[] left = disk.get(whole);
        disk.remove(whole);
        disk.set(Vault.newName(), left);
        disk.set(Vault.KEY, later(first).get(0));
        Map<String, byte[]> before = everything(disk);
        Vault again = Vault.open(disk, PASSWORD, null);
        Check.same(0, Checkup.tidy(again, Stop.NEVER));
        Check.that(again.hasLost, "it says that something has lost its place");
        Checkup.Result r = check(again);
        Check.same(again.onlyReading(), r.stuck);
        Check.that(!r.whole() && r.repaired.isEmpty() && r.damaged.isEmpty(), "there is something to do, and it isn't done");
        Check.same(TEXT, TamperTest.read(again, "/half"));
        again.close();
        unchanged(before, disk, "a vault with many things to repair");

        // Whoever takes that key file away gets the vault back.
        disk.remove(Vault.KEY);
        Vault back = Vault.open(disk, PASSWORD, null);
        Check.same(null, back.onlyReading());
        Check.same(1, Checkup.tidy(back, Stop.NEVER));
        Check.same(2, check(back).repaired.size());
        Check.same(Arrays.asList("Recovered folder", "empty", "f", "file", "half", "whole"), TamperTest.names(back, "/"));
        Check.that(check(back).whole() && Arrays.equals(first.bytes(), disk.get(Vault.KEY)), "all is as it was");
    }

    @Test
    public void keyFilesOfAnotherVault() throws Exception {
        FakeDisk other = new FakeDisk();
        KeyFile theirs = Vault.create(other, OTHER, SlowKeyTest.QUICK, "").keyFile();
        String theirOwn = Vault.ownKey(theirs.vault);
        for (byte[] b : later(theirs)) {
            for (String[] names : new String[][] {{Vault.KEY}, {theirOwn}, {Vault.KEY, theirOwn}}) {
                FakeDisk d = disk.afterKill();
                for (String f : other.folders()) if (!d.folders().contains(f)) d.makeFolder(f);
                for (String n : names) d.set(n, b);
                Vault v = Vault.open(d, PASSWORD, null);
                Check.same(null, v.onlyReading());
                Checkup.tidy(v, Stop.NEVER);
                TamperTest.write(v, "/new", TEXT);
                Check.that(v.isShared() && check(v).whole(), "nothing is wrong with this vault");
                v.changePassword(OTHER, SlowKeyTest.QUICK);
                for (String n : names) Check.same(b, d.get(n), n);
                Check.same(v.keyFile().bytes(), d.get(own));
                Check.same(other.folders().size() + 3, d.folders().size(), "the other one's empty folder is there");
                v.close();
                Check.same(TEXT, TamperTest.read(Vault.open(d, OTHER, null), "/new"));
            }
        }
    }

    /** Another device with a later version has changed the vault, and a program that keeps both alike brings its key file. */
    @Test
    public void aKeyFileThatComesWhileTheVaultIsOpen() throws Exception {
        for (byte[] b : later(first)) {
            for (String n : new String[] {Vault.KEY, own}) {
                FakeDisk d = disk.afterKill();
                Vault v = Vault.open(d, PASSWORD, null);
                TamperTest.write(v, "/new", TEXT);
                d.set(n, b);
                Map<String, byte[]> before = everything(d);
                for (Check.Body change : Arrays.<Check.Body>asList(
                        () -> TamperTest.write(v, "/more", TEXT),
                        () -> v.move("/file", "/x", Stop.NEVER),
                        () -> v.changePassword(OTHER, SlowKeyTest.QUICK),
                        () -> check(v),
                        () -> TamperTest.names(v, "/"))) {
                    Check.that(Check.fails(Vault.Lost.class, change).getMessage().contains("newer version"), "it says why");
                }
                v.close();
                unchanged(before, d, n);
                Vault again = Vault.open(d, PASSWORD, null);
                Check.same(TEXT, TamperTest.read(again, "/new"));
                Check.that(again.onlyReading() != null, "only for reading now");
            }
        }
    }

    /** All of it is of a later version, and only the app's own copy of the key file is from before. */
    @Test
    public void nothingInItCanBeRead() throws Exception {
        for (boolean firstFolder : new boolean[] {true, false}) {
            FakeDisk d = disk.afterKill();
            for (String f : d.files()) {
                byte[] b = d.get(f);
                if (Vault.isKey(f)) d.set(f, withSum(version(b, 2)));
                if (!f.startsWith(Vault.DATA)) continue;
                b[7] = b[b.length - Label.SIZE + 7] = 2;
                d.set(f, b);
            }
            if (!firstFolder) d.remove(Vault.folder(Vault.open(disk, PASSWORD, null).top));
            Map<String, byte[]> before = everything(d);
            if (!firstFolder) {
                Check.fails(Kind.UNSUPPORTED, () -> anyway(d, first));
            } else {
                Vault v = anyway(d, first);
                Checkup.tidy(v, Stop.NEVER);
                Check.same(3, v.list("/", i -> { }, Stop.NEVER), "it says that there is something");
                Checkup.Result r = check(v);
                Check.same(0, r.unreadable.size(), "nothing to delete");
                Check.same(4, r.foreign);
            }
            unchanged(before, d, "a vault of a later version");
        }
    }

    @Test
    public void theAppSaysThatItOnlyReads() throws Exception {
        File folder = Check.folder(), key = new File(folder, Vault.KEY);
        Vault.create(new FolderDisk(folder), PASSWORD, SlowKeyTest.QUICK, "").close();
        VaultSource s = new VaultSource("vault-1", folder);
        Check.that(s.unlock(PASSWORD, null), "the password");
        SourceContract.write(s, "/a", TEXT, false);
        Check.that(s.can().contains(Can.WRITE) && s.onlyReading() == null && s.note("/") == null, "nothing to say");
        s.lock();
        KeyFile known = VaultSource.look(folder);
        Check.same("This is not the password of this vault.", VaultSource.wrong(folder, known));
        byte[] later = withSum(version(known.bytes(), 2));
        Files.write(key.toPath(), later);
        Check.that(VaultSource.wrong(folder, known).contains("newer version"), "a password from there isn't known here");

        Check.that(s.unlock(PASSWORD, null), "the password");
        s.tidy(Stop.NEVER);
        Check.same(EnumSet.of(Can.SPACE, Can.WATCH, Can.PRIVATE), s.can());
        Check.same(TEXT, SourceContract.read(s, "/a"));
        Check.same(s.onlyReading(), Check.fails(Kind.DENIED, () -> SourceContract.write(s, "/b", TEXT, false)).getMessage());
        Check.same(s.onlyReading(), s.note("/").text);
        Check.same(null, s.note("/folder"));
        Check.that(s.check((p, n, of) -> { }, Stop.NEVER).whole(), "nothing is damaged");
        s.lock();
        Check.same(null, s.onlyReading());
        Check.same(later, Files.readAllBytes(key.toPath()));
    }

    // Labels

    /** Both labels of an item with something else in their record, sealed with the vault's own key. */
    private void relabel(FakeDisk d, String place, Consumer<byte[]> change) {
        byte[] b = d.get(place), head = Arrays.copyOf(b, 8);
        for (int at : new int[] {0, b.length - Label.SIZE}) {
            byte[] record = Crypto.unseal(labelKey, Arrays.copyOfRange(b, at + 8, at + 20), head, b, at + 20, Label.SIZE - 20), nonce = Crypto.random(Crypto.NONCE);
            change.accept(record);
            ByteBuffer.wrap(b, at, Label.SIZE).put(head).put(nonce).put(Crypto.seal(labelKey, nonce, head, record));
        }
        d.set(place, b);
    }

    /** A later version has to put a higher number into the key files before it does any of this. In case it forgets that, nothing gets lost. */
    @Test
    public void itsItemsStay() throws Exception {
        List<Consumer<String>> ways = Arrays.asList(
                p -> {
                    byte[] b = disk.get(p);
                    b[7] = b[b.length - Label.SIZE + 7] = 2;
                    disk.set(p, b);
                },
                p -> {
                    // The battery fell out while it was writing the second one.
                    byte[] b = disk.get(p);
                    b[7] = 9;
                    Arrays.fill(b, b.length - Label.SIZE, b.length, (byte) 0xff);
                    disk.set(p, b);
                },
                p -> relabel(disk, p, r -> r[0] = 3),
                p -> relabel(disk, p, r -> r[49] = -1),
                p -> relabel(disk, p, r -> r[97] = 100));
        Vault v = Vault.open(disk, PASSWORD, null);
        Checkup.tidy(v, Stop.NEVER);
        int n = 0;
        for (Consumer<String> way : ways) {
            for (boolean folder : new boolean[] {false, true}) {
                String path = "/theirs " + n++, what = path + (folder ? ", a folder" : ", a file");
                String p = place(disk, () -> {
                    if (folder) v.makeFolder(path, Stop.NEVER);
                    else TamperTest.write(v, path, TEXT);
                });
                way.accept(p);
                byte[] b = disk.get(p);
                Check.same(1, v.list("/", i -> { }, Stop.NEVER), what + ": the list says that there is something");
                Check.fails(Kind.DAMAGED, () -> v.delete(path, Stop.NEVER));
                Check.fails(Kind.DAMAGED, () -> TamperTest.write(v, path, TEXT));
                Check.fails(Kind.EXISTS, () -> v.move("/file", path, Stop.NEVER));
                Checkup.Result r = check(v);
                Check.same(1, r.foreign, what);
                Check.same(0, r.unreadable.size(), what + ": nothing to delete");
                Checkup.deleteUnreadable(v, Collections.singletonList(p));
                Check.same(b, disk.get(p), what);
                // What is in a folder that only a later version can read comes back under a name of its own, as after damage.
                disk.remove(p);
                check(v);

                // In "new" it is something that a later version didn't finish.
                String left = Vault.newName();
                disk.set(left, b);
                Vault again = Vault.open(disk, PASSWORD, null);
                Check.same(0, Checkup.tidy(again, Stop.NEVER), what);
                Check.same(b, disk.get(left), what + " in “new”");
                disk.remove(left);
            }
        }
        Check.same(Arrays.asList("empty", "f", "file"), TamperTest.names(v, "/"));
    }

    /** There is room in a label behind the name. Whatever a later version puts there stays, wherever the item goes. */
    @Test
    public void whatItPutsBehindTheNameStays() throws Exception {
        byte[] more = SourceContract.bytes(2937, 3);
        Vault v = Vault.open(disk, PASSWORD, null);
        for (boolean folder : new boolean[] {false, true}) {
            String p = place(disk, () -> {
                if (folder) v.makeFolder("/a", Stop.NEVER);
                else TamperTest.write(v, "/a", TEXT);
            });
            relabel(disk, p, r -> System.arraycopy(more, 0, r, r.length - more.length, more.length));
            FileItem item = v.stat("/a", Stop.NEVER);
            Check.same("a, " + folder + ", " + (folder ? -1 : TEXT.length), item.name + ", " + item.folder + ", " + (folder ? -1 : item.size));
            keeps(more, "as it came");
            v.setTime("/a", 77, Stop.NEVER);
            keeps(more, "another date");
            String longest = "ü".repeat(512);
            v.move("/a", "/f/" + longest, Stop.NEVER);
            keeps(more, "the longest name in another folder");
            v.move("/f/" + longest, "/b", Stop.NEVER);
            keeps(more, "a short name again");

            String now = null;
            for (String f : disk.files()) if (f.startsWith(Vault.DATA) && Label.open(labelKey, disk.get(f), 0).name.equals("b")) now = f;
            for (int at : new int[] {0, disk.get(now).length - Label.SIZE}) {
                byte[] b = disk.get(now);
                b[at + 50] ^= 1;
                disk.set(now, b);
                Check.same(1, check(v).repaired.size());
                keeps(more, "a label that was written again");
            }
            byte[] b = disk.get(now);
            disk.remove(now);
            disk.set(Vault.folder(v.top) + "/" + "a".repeat(32), b);
            Check.same(1, check(v).repaired.size());
            keeps(more, "back from a wrong place");
            if (!folder) Check.same(TEXT, TamperTest.read(v, "/b"));
            v.delete("/b", Stop.NEVER);
        }
    }

    private void keeps(byte[] more, String what) {
        List<String> found = new ArrayList<>();
        for (String f : disk.files()) {
            byte[] b = disk.get(f);
            if (!f.startsWith(Vault.DATA)) continue;
            for (int at : new int[] {0, b.length - Label.SIZE}) {
                byte[] r = Crypto.unseal(labelKey, Arrays.copyOfRange(b, at + 8, at + 20), Arrays.copyOf(b, 8), b, at + 20, Label.SIZE - 20);
                if (Arrays.equals(more, Arrays.copyOfRange(r, r.length - more.length, r.length))) found.add(at == 0 ? "first" : "second");
            }
        }
        Check.same(Arrays.asList("first", "second"), found, what);
    }
}
