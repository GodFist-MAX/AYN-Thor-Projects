package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Somebody changes the vault's folder. The app may refuse a file, but it never shows anything else than what was put in. */
public class TamperTest {
    private static final int PIECE = 65536;

    private final FakeDisk disk = new FakeDisk();
    private final Vault vault = create(disk);

    static Vault create(Disk d) {
        try {
            return Vault.create(d, "a password".toCharArray(), SlowKeyTest.QUICK, "");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static void write(Vault v, String path, byte[] data) throws IOException {
        try (FileSink out = v.write(path, data.length, true, Stop.NEVER)) {
            out.write(data);
            out.commit();
        }
    }

    static byte[] read(Vault v, String path) throws IOException {
        try (SeekableByteChannel in = v.open(path, Stop.NEVER)) {
            ByteBuffer b = ByteBuffer.allocate((int) in.size());
            while (b.hasRemaining() && in.read(b) >= 0) Thread.yield();
            return b.array();
        }
    }

    static List<String> names(Vault v, String folder) throws IOException {
        List<String> all = new ArrayList<>();
        v.list(folder, i -> all.add(i.name), Stop.NEVER);
        all.sort(null);
        return all;
    }

    /** The place of an item that was just made, which is the one that wasn't there before. */
    private String place(Check.Body makes) throws Exception {
        Set<String> before = disk.files();
        makes.run();
        Set<String> after = new TreeSet<>(disk.files());
        after.removeAll(before);
        Check.same(1, after.size());
        return after.iterator().next();
    }

    private void refused(String path, String what) throws IOException {
        try {
            byte[] got = read(vault, path);
            throw new AssertionError(what + ": " + path + " was read, " + got.length + " bytes");
        } catch (SourceException e) {
            Check.that(e.kind == Kind.DAMAGED || e.kind == Kind.NOT_FOUND, what + ": " + e.kind);
        }
    }

    @Test(seconds = 200)
    public void everySingleByteCounts() throws Exception {
        byte[] data = SourceContract.bytes(2000, 1);
        vault.makeFolder("/folder", Stop.NEVER);
        String place = place(() -> write(vault, "/folder/file", data));
        byte[] good = disk.get(place);
        int end = 4096 + 2000 + 16;
        Check.same(4096 + 4096 + 4096, good.length);
        int fine = 0;
        for (int i = 0; i < good.length; i++) {
            byte[] b = good.clone();
            b[i] ^= 1 << i % 8;
            disk.set(place, b);
            if (i >= 4096 && i < end) {
                refused("/folder/file", "byte " + i);
                continue;
            }
            // One of the two labels, and the other one still tells everything. Or the zeros before the second one.
            Check.same(data, read(vault, "/folder/file"), "byte " + i);
            FileItem item = vault.stat("/folder/file", Stop.NEVER);
            Check.same("file 2000", item.name + " " + item.size);
            fine++;
        }
        Check.same(good.length - 2016, fine);
        for (int i = 0; i < 4096; i++) {
            byte[] b = good.clone();
            b[i] ^= 1;
            b[good.length - 1 - i] ^= 1;
            disk.set(place, b);
            refused("/folder/file", "both labels at " + i);
            Check.same(0, names(vault, "/folder").size());
            Check.same(1, vault.list("/folder", f -> { }, Stop.NEVER), "the list says that something can't be read");
        }
    }

    @Test
    public void everySingleByteOfAFolderCounts() throws Exception {
        String place = place(() -> vault.makeFolder("/folder", Stop.NEVER));
        write(vault, "/folder/file", new byte[] {5});
        byte[] good = disk.get(place);
        for (int i = 0; i < 4096; i++) {
            byte[] b = good.clone();
            b[i] ^= 64;
            disk.set(place, b);
            Vault again = Vault.open(disk, vault.master(), vault.keyFile());
            Check.same(new byte[] {5}, read(again, "/folder/file"), "one label, byte " + i);
            b[i + 4096] ^= 64;
            disk.set(place, b);
            Vault both = Vault.open(disk, vault.master(), vault.keyFile());
            Check.fails(Kind.DAMAGED, () -> read(both, "/folder/file"));
        }
    }

    @Test
    public void cutAnywhere() throws Exception {
        byte[] data = SourceContract.bytes(3 * PIECE, 2);
        String place = place(() -> write(vault, "/file", data));
        byte[] good = disk.get(place);
        List<Integer> cuts = new ArrayList<>(Arrays.asList(0, 1, 4095, 4096, 4097, 4111, 4112, 4113, 8191, 8192, 8193));
        // At the border of each piece, where a cut is the hardest to notice, and around it.
        for (int p = PIECE; p < good.length; p += PIECE) {
            for (int d : new int[] {-17, -16, -15, -1, 0, 1, 15, 16, 17, 18}) cuts.add(p + d);
        }
        int end = 4096 + data.length + 4 * 16;
        Check.same(end / 4096 * 4096 + 2 * 4096, good.length);
        for (int d = 1; d < 40; d++) cuts.add(end - d);
        for (int c : cuts) {
            disk.set(place, Arrays.copyOf(good, c));
            refused("/file", "cut at " + c);
        }
        // Behind the contents there are only zeros and the second label, and the first one is enough.
        for (int cut = end; cut <= good.length; cut += cut < end + 30 || cut > good.length - 30 ? 1 : 31) {
            disk.set(place, Arrays.copyOf(good, cut));
            Check.same(data, read(vault, "/file"), "only the label was cut, at " + cut);
        }
        for (int more : new int[] {1, 15, 16, 17, 100, PIECE, good.length}) {
            byte[] twice = Arrays.copyOf(good, good.length + more);
            System.arraycopy(good, good.length - more, twice, good.length, more);
            for (byte[] longer : new byte[][] {Arrays.copyOf(good, good.length + more), twice}) {
                disk.set(place, longer);
                Check.same(data, read(vault, "/file"), "nothing of the " + more + " bytes behind it gets in");
                // The last piece says that it is the last one, so the contents can't go on behind it either.
                System.arraycopy(good, end - 17, longer, end, 17);
                disk.set(place, longer);
                Check.same(data, read(vault, "/file"), "nor a piece of the contents");
            }
        }
    }

    private static byte[] withPiece(byte[] file, int to, byte[] from, int piece) {
        byte[] b = file.clone();
        System.arraycopy(from, piece * PIECE, b, to * PIECE, PIECE);
        return b;
    }

    @Test
    public void piecesInAnotherPlace() throws Exception {
        byte[] data = SourceContract.bytes(5 * PIECE, 3);
        String place = place(() -> write(vault, "/file", data)), other = place(() -> write(vault, "/other", data));
        byte[] good = disk.get(place), same = disk.get(other);
        for (int a = 1; a < 5; a++) {
            for (int b = 1; b < 5; b++) {
                if (a == b) continue;
                byte[] swapped = withPiece(withPiece(good, a, good, b), b, good, a);
                disk.set(place, swapped);
                refused("/file", "pieces " + a + " and " + b + " swapped");
                disk.set(place, withPiece(good, a, good, b));
                refused("/file", "piece " + b + " also at " + a);
            }
            disk.set(place, withPiece(good, a, same, a));
            refused("/file", "piece " + a + " of a file with the same contents");
        }
        // A whole piece taken out, so that everything behind it moves up.
        byte[] shorter = Arrays.copyOf(good, good.length - PIECE);
        System.arraycopy(good, 3 * PIECE, shorter, 2 * PIECE, shorter.length - 2 * PIECE);
        disk.set(place, shorter);
        refused("/file", "a piece taken out");

        // All contents of the other file, between this one's labels.
        byte[] body = good.clone();
        System.arraycopy(same, 4096, body, 4096, body.length - 8192);
        disk.set(place, body);
        refused("/file", "another file's contents");

        // The old version's pieces in the new one.
        disk.set(place, good);
        write(vault, "/file", data);
        byte[] next = disk.get(place);
        for (int a = 1; a < 5; a++) {
            disk.set(place, withPiece(next, a, good, a));
            refused("/file", "piece " + a + " of the version before");
        }
        disk.set(place, next);
        Check.same(data, read(vault, "/file"));
    }

    @Test
    public void aDamagedPieceLeavesTheOthers() throws Exception {
        byte[] data = SourceContract.bytes(4 * PIECE, 4);
        String place = place(() -> write(vault, "/file", data));
        byte[] b = disk.get(place);
        b[2 * PIECE + 77] ^= 1;
        disk.set(place, b);
        // The third piece has this part of the file.
        int from = 2 * PIECE - 4096 - 32, to = from + PIECE - 16;
        try (SeekableByteChannel in = vault.open("/file", Stop.NEVER)) {
            ByteBuffer before = ByteBuffer.allocate(from);
            Check.same(from, in.read(before));
            Check.same(Arrays.copyOf(data, from), before.array());
            for (int i = 0; i < 3; i++) {
                ByteBuffer one = ByteBuffer.allocate(100);
                Check.fails(Kind.DAMAGED, () -> in.read(one));
                Check.same(0, one.position(), "nothing was handed out");
                Check.same((long) from, in.position(), "and the position stayed");
            }
            in.position(to);
            ByteBuffer after = ByteBuffer.allocate(data.length - to);
            while (after.hasRemaining()) in.read(after);
            Check.same(Arrays.copyOfRange(data, to, data.length), after.array());
            in.position(from - 10);
            Check.fails(Kind.DAMAGED, () -> in.read(ByteBuffer.allocate(PIECE)));
            Check.same((long) from - 10, in.position());
        }
    }

    @Test
    public void filesInEachOthersPlace() throws Exception {
        byte[] one = SourceContract.bytes(500, 1), two = SourceContract.bytes(500, 2);
        vault.makeFolder("/a", Stop.NEVER);
        vault.makeFolder("/b", Stop.NEVER);
        String x = place(() -> write(vault, "/a/x", one)), y = place(() -> write(vault, "/a/y", two)), z = place(() -> write(vault, "/b/x", two));
        byte[] fx = disk.get(x), fy = disk.get(y), fz = disk.get(z);

        disk.set(x, fy);
        disk.set(y, fx);
        refused("/a/x", "swapped in one folder");
        refused("/a/y", "swapped in one folder");
        Check.same(0, names(vault, "/a").size());
        Check.same(2, vault.list("/a", i -> { }, Stop.NEVER));

        disk.set(y, fy);
        disk.set(x, fz);
        refused("/a/x", "the file with this name from another folder");
        Check.same(Arrays.asList("y"), names(vault, "/a"));
        disk.set(x, fx);

        // A copy next to the original, under a name that no item can have by chance.
        String free = x.substring(0, x.length() - 32) + "a".repeat(32);
        disk.set(free, fx);
        Check.same(Arrays.asList("x", "y"), names(vault, "/a"));
        Check.same(one, read(vault, "/a/x"));
    }

    @Test
    public void foldersInEachOthersPlace() throws Exception {
        String a = place(() -> vault.makeFolder("/private", Stop.NEVER)), b = place(() -> vault.makeFolder("/to send", Stop.NEVER));
        write(vault, "/private/x", new byte[] {1});
        write(vault, "/to send/y", new byte[] {2});
        byte[] fa = disk.get(a), fb = disk.get(b);
        disk.set(a, fb);
        disk.set(b, fa);
        // Otherwise a file could get into the folder whose contents are about to be sent away.
        Vault again = Vault.open(disk, vault.master(), vault.keyFile());
        Check.same(0, names(again, "/").size());
        Check.fails(Kind.DAMAGED, () -> write(again, "/private/z", new byte[] {3}));
        Check.fails(Kind.DAMAGED, () -> read(again, "/to send/y"));
    }

    @Test
    public void aFileFromAnotherVaultWithTheSamePassword() throws Exception {
        FakeDisk d = new FakeDisk();
        Vault other = create(d);
        write(other, "/file", new byte[] {1});
        String theirs = d.files().stream().filter(f -> f.startsWith("data/")).findFirst().get();
        String ours = place(() -> write(vault, "/file", new byte[] {2}));
        Check.that(!theirs.equals(ours), "the same name has other letters");
        disk.set(ours, d.get(theirs));
        refused("/file", "another vault's file");
        Check.same(1, check().foreign);

        // One of the two marks is enough to see that it can be somebody else's. Without any, nobody can read it again.
        byte[] good = d.get(theirs);
        for (int[] marks : new int[][] {{0}, {good.length - 4096}, {0, good.length - 4096}}) {
            byte[] b = good.clone();
            for (int at : marks) b[at + 3] ^= 1;
            disk.set(ours, b);
            Checkup.Result r = check();
            Check.same(marks.length == 2 ? 0 : 1, r.foreign);
            Check.same(marks.length == 2 ? Arrays.asList(ours) : new ArrayList<>(), r.unreadable);
            Checkup.deleteUnreadable(vault, Arrays.asList(ours));
            Check.same(marks.length < 2, disk.files().contains(ours), "it is still there");
        }
    }

    private Checkup.Result check() throws IOException {
        return Checkup.run(vault, (p, n, of) -> { }, Stop.NEVER);
    }

    /** Folders that are inside each other can only come from old copies. Whoever walks through them must get to an end. */
    @Test
    public void foldersInsideEachOther() throws Exception {
        String xTop = place(() -> vault.makeFolder("/x", Stop.NEVER)), yTop = place(() -> vault.makeFolder("/y", Stop.NEVER));
        byte[] x0 = disk.get(xTop);
        String yInX = place(() -> vault.move("/y", "/x/y", Stop.NEVER));
        byte[] y1 = disk.get(yInX);
        vault.move("/x/y", "/y", Stop.NEVER);
        String xInY = place(() -> vault.move("/x", "/y/x", Stop.NEVER));
        disk.set(yInX, y1);
        disk.set(xTop, x0);
        Vault again = Vault.open(disk, vault.master(), vault.keyFile());
        Check.same(Arrays.asList("x", "y"), names(again, "/"));
        Check.same(Arrays.asList("y"), names(again, "/x"));
        List<FileItem> in = new ArrayList<>();
        Check.same(1, again.list("/x/y", in::add, Stop.NEVER), "x in y in x");
        Check.same(0, in.size());
        Check.fails(Kind.DAMAGED, () -> again.list("/x/y/x", in::add, Stop.NEVER));
        Check.that(disk.files().contains(xInY) && disk.files().contains(yTop), "the test is what it says");
    }

    /** What the vault doesn't promise: an old state of a file that somebody kept fits again. VAULT.md says so. */
    @Test
    public void oldCopiesFit() throws Exception {
        String place = place(() -> write(vault, "/file", new byte[] {1}));
        byte[] old = disk.get(place);
        write(vault, "/file", new byte[] {2});
        disk.set(place, old);
        Check.same(new byte[] {1}, read(vault, "/file"));
        vault.move("/file", "/new name", Stop.NEVER);
        disk.remove(disk.files().stream().filter(f -> f.startsWith("data/")).findFirst().get());
        disk.set(place, old);
        Check.same(Arrays.asList("file"), names(vault, "/"), "a move was taken back");
        Check.same(new byte[] {1}, read(vault, "/file"));
    }

    @Test
    public void aFaultOfTheStorageIsNoDamage() throws Exception {
        byte[] data = SourceContract.bytes(3 * PIECE, 5);
        write(vault, "/file", data);
        try (SeekableByteChannel in = vault.open("/file", Stop.NEVER)) {
            disk.trouble = new SourceException(Kind.OFFLINE, "The card is out.");
            ByteBuffer b = ByteBuffer.allocate(data.length);
            Check.fails(Kind.OFFLINE, () -> in.read(b));
            Check.same(0, b.position());
            disk.trouble = null;
            while (b.hasRemaining()) in.read(b);
            Check.same(data, b.array(), "goes on when the card is back");
        }
    }

    @Test
    public void filesThatAreNotTheVaultsAreLeftAlone() throws Exception {
        vault.makeFolder("/f", Stop.NEVER);
        write(vault, "/f/a", new byte[] {1});
        String dir = null;
        for (String f : disk.files()) {
            if (f.startsWith("data/") && names(vault, "/f").size() == 1) dir = f.substring(0, f.lastIndexOf('/'));
        }
        Map<String, byte[]> foreign = new TreeMap<>();
        for (String n : new String[] {"Thumbs.db", ".DS_Store", "._x", "a b c", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "A".repeat(32)}) {
            foreign.put(dir + "/" + n, n.getBytes());
            foreign.put(dir + "/a large " + n, SourceContract.bytes(20_000, n.length()));
        }
        foreign.forEach(disk::set);
        Check.same(0, vault.list("/f", i -> { }, Stop.NEVER));
        Checkup.Result r = Checkup.run(vault, (p, n, of) -> { }, Stop.NEVER);
        Check.that(r.whole() && r.repaired.isEmpty(), "nothing to say about them");
        foreign.forEach((n, b) -> Check.same(b, disk.get(n)));
    }

    @Test
    public void aFullStorage() throws Exception {
        write(vault, "/small", new byte[] {1});
        disk.free = 100_000;
        Check.fails(Kind.NO_SPACE, () -> vault.write("/big", 100_000, false, Stop.NEVER));
        try (FileSink out = vault.write("/big", -1, false, Stop.NEVER)) {
            byte[] some = new byte[50_000];
            Check.fails(Kind.NO_SPACE, () -> {
                for (int i = 0; i < 10; i++) out.write(some);
            });
            disk.free = Long.MAX_VALUE / 4;
            out.write(some);
            Check.fails(Kind.DAMAGED, out::commit);
        }
        Check.same(Arrays.asList("small"), names(vault, "/"));
        Check.that(disk.files().stream().noneMatch(f -> f.startsWith("new/")), "unfinished files");
    }

    /** FAT32 says that it is full when a folder has no line left for another name, however much room there is. */
    @Test
    public void aFolderThatTakesNoMoreNames() throws Exception {
        vault.makeFolder("/a", Stop.NEVER);
        for (int i = 0; i < 5; i++) write(vault, "/" + i, new byte[] {1});
        disk.most = 6;
        for (Check.Body b : Arrays.<Check.Body>asList(
                () -> write(vault, "/more", new byte[] {1}),
                () -> vault.makeFolder("/more", Stop.NEVER),
                () -> {
                    write(vault, "/a/x", new byte[] {1});
                    vault.move("/a/x", "/more", Stop.NEVER);
                })) {
            SourceException e = Check.fails(Kind.DENIED, b);
            Check.same("The folder for “more” can't take more items on this card or drive, although there is room. Put it into another one.", e.getMessage());
        }
        Check.same(new byte[] {1}, read(vault, "/a/x"), "it is where it was");
        write(vault, "/1", new byte[] {2});
        vault.move("/2", "/a/2", Stop.NEVER);
        write(vault, "/more", new byte[] {3});
        Check.same(Arrays.asList("0", "1", "3", "4", "a", "more"), names(vault, "/"), "one left, so one fits");

        // The same for the folders of the vault, which all lie side by side.
        for (int i = 0; i < 4; i++) vault.makeFolder("/a/f" + i, Stop.NEVER);
        SourceException e = Check.fails(Kind.DENIED, () -> vault.makeFolder("/a/f0/more", Stop.NEVER));
        Check.same("This vault can't take more folders on this card or drive, although there is room.", e.getMessage());
        disk.free = 5000;
        Check.fails(Kind.NO_SPACE, () -> vault.makeFolder("/a/f0/more", Stop.NEVER));
        disk.free = Long.MAX_VALUE / 4;
        Check.that(disk.files().stream().noneMatch(f -> f.startsWith("new/")), "unfinished files");
        Check.same(6L, disk.folders().stream().filter(f -> f.startsWith("data/")).count());
        Check.that(check().whole(), "nothing is damaged");
    }

    /** FAT32 holds files of up to 4 GB. That has to be known before the first byte, and not after 4 GB of them. */
    @Test
    public void storageThatHoldsNoBigFiles() throws Exception {
        Check.same(-1L, vault.space().biggestFile);
        disk.biggestFile = 0xffffffffL;
        long most = vault.space().biggestFile;
        Check.same(4_293_906_432L, most);
        // The whole file with both of its labels has to fit, and its length is a multiple of 4,096.
        Check.same(0xfffff000L, Contents.sealedSize(most));
        Check.same(0xfffff000L + 4096, Contents.sealedSize(most + 1));
        vault.write("/film", most, false, Stop.NEVER).close();
        Check.fails(Kind.TOO_BIG, () -> vault.write("/film", most + 1, false, Stop.NEVER));
        long last = 0;
        for (long plain = 0; plain < 400_000; plain++) {
            long sealed = Contents.sealedSize(plain), fits = Contents.plainSize(sealed);
            Check.that(sealed % 4096 == 0 && sealed >= last && sealed - 4096 >= Contents.end(plain), "the length for " + plain);
            Check.that(fits >= plain && (fits == plain || Contents.sealedSize(plain + 1) == sealed), "no more fits than " + fits);
            Check.that(Contents.plainSize(sealed - 1) < Math.max(plain, 1), "one byte less is too short for " + plain);
            last = sealed;
        }
        for (long sealed = 12_288; sealed < 300_000; sealed++) {
            long plain = Contents.plainSize(sealed);
            Check.that(Contents.sealedSize(plain) <= sealed && Contents.sealedSize(plain + 1) > sealed, "the most for " + sealed);
        }
    }
}
