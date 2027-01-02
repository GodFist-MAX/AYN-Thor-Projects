package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * A card that is wearing out loses a part of a file. Then it gives zeros there, or an error. Everything else of the file
 * can still be read, wherever that spot is, and the app never offers to delete it.
 */
public class BadSpotTest {
    private static final int PIECE = 65536, SPOT = 32 << 10, LONG = 1_000_000;

    private final FakeDisk disk = new FakeDisk();
    private final byte[] film = SourceContract.bytes(300_000, 1);
    private final String place;
    private Vault vault = TamperTest.create(disk);

    public BadSpotTest() throws IOException {
        TamperTest.write(vault, "/film.mp4", film);
        place = disk.files().stream().filter(f -> f.startsWith("data/")).findFirst().get();
    }

    private void again() throws IOException {
        vault = Vault.open(disk, vault.master(), vault.keyFile());
    }

    private Checkup.Result check() throws IOException {
        return Checkup.run(vault, (p, n, of) -> { }, Stop.NEVER);
    }

    /** Which bytes of the contents lie in the pieces that touch this part of the file on the storage. */
    private boolean[] hit(int length, long from, long to) {
        boolean[] hit = new boolean[length];
        int piece = 0;
        for (int start = 0; start < length; piece++) {
            int end = (int) Math.min(length, Contents.pieceEnd(start));
            long a = piece == 0 ? 4096 : (long) piece * PIECE, b = a + end - start + 16;
            if (a < to && b > from) Arrays.fill(hit, start, end, true);
            start = end;
        }
        return hit;
    }

    private void onlyTheseAreLost(boolean[] hit, String what) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long[] last = new long[1];
        long lost = vault.rescue("/film.mp4", out, n -> last[0] = n, Stop.NEVER);
        byte[] got = out.toByteArray();
        Check.same(film.length, got.length, what);
        Check.same((long) film.length, last[0], what);
        int wanted = 0;
        for (int i = 0; i < got.length; i++) {
            if (hit[i]) wanted++;
            if (got[i] != (hit[i] ? 0 : film[i])) throw new AssertionError(what + ": byte " + i);
        }
        Check.same((long) wanted, lost, what);
    }

    @Test
    public void onlyThePiecesThatItHitsAreLost() throws IOException {
        int length = disk.get(place).length;
        List<Integer> starts = new ArrayList<>(Arrays.asList(0, 1, 4000, 4096, PIECE - SPOT / 2, PIECE, 2 * PIECE + 100, length - SPOT, length - 4096, length - 100));
        for (int i = 0; i < 20; i++) starts.add(new Random(i).nextInt(length));
        FakeDisk whole = disk.afterKill();
        for (int from : starts) {
            int to = Math.min(length, from + SPOT);
            boolean[] hit = hit(film.length, from, to);
            boolean any = new String(Arrays.toString(hit)).contains("true");
            for (boolean zeros : new boolean[] {true, false}) {
                String what = (zeros ? "zeros" : "errors") + " from " + from;
                disk.set(place, whole.get(place));
                if (zeros) {
                    byte[] b = whole.get(place);
                    Arrays.fill(b, from, to, (byte) 0);
                    disk.set(place, b);
                } else {
                    disk.spoil(place, from, to);
                }
                again();
                for (int round = 0; round < 2; round++) {
                    List<FileItem> all = new ArrayList<>();
                    Check.same(0, vault.list("/", all::add, Stop.NEVER), what);
                    Check.same("film.mp4, 300000 bytes", all.get(0).name + ", " + all.get(0).size + " bytes", what);
                    if (any) Check.fails(Kind.DAMAGED, () -> TamperTest.read(vault, "/film.mp4"));
                    else Check.same(film, TamperTest.read(vault, "/film.mp4"), what);
                    onlyTheseAreLost(hit, what);

                    Check.same(0, Checkup.tidy(vault, Stop.NEVER), what);
                    Checkup.Result r = check();
                    boolean label = from < 4096 || to > length - 4096;
                    Check.same(any ? Arrays.asList("/film.mp4") : Collections.emptyList(), r.damaged, what);
                    Check.same(Collections.emptyList(), r.unreadable, what);
                    Check.same(null, r.stuck, what);
                    Check.same(label && !zeros ? 1 : 0, r.badSpots, what);
                    Check.same(label && zeros && round == 0 ? 1 : 0, r.repaired.size(), what + ": " + r.repaired);
                    Checkup.deleteUnreadable(vault, Arrays.asList(place));
                }
            }
        }
    }

    @Test
    public void whatIsLeftOfACutFile() throws IOException {
        byte[] whole = disk.get(place);
        for (int length : new int[] {4096, 4097, 20_000, PIECE - 1, PIECE, PIECE + 1, 3 * PIECE + 20, (int) Contents.end(film.length) - 1}) {
            disk.set(place, Arrays.copyOf(whole, length));
            again();
            Check.fails(Kind.DAMAGED, () -> TamperTest.read(vault, "/film.mp4"));
            onlyTheseAreLost(hit(film.length, length, LONG), "cut at " + length);
            Checkup.Result r = check();
            Check.same(Arrays.asList("/film.mp4"), r.damaged);
            Check.same(0, r.unreadable.size());
        }
    }

    /** Both labels get the new name, so either one is enough to find the item where the user has put it. */
    @Test
    public void afterAnotherNameOneLabelIsEnough() throws IOException {
        vault.makeFolder("/a", Stop.NEVER);
        vault.makeFolder("/b", Stop.NEVER);
        TamperTest.write(vault, "/b/x", film);
        for (String from : new String[] {"/film.mp4", "/a"}) {
            for (String to : new String[] {"/other", "/b/other"}) {
                FakeDisk before = disk.afterKill();
                Vault v = Vault.open(before, vault.master(), vault.keyFile());
                Set<String> old = before.files();
                v.move(from, to, Stop.NEVER);
                String now = before.files().stream().filter(f -> !old.contains(f)).findFirst().get();
                byte[] whole = before.get(now);
                Check.same(Arrays.copyOf(whole, 4096), Arrays.copyOfRange(whole, whole.length - 4096, whole.length), "both labels");
                for (int at : new int[] {0, whole.length - 4096}) {
                    for (boolean zeros : new boolean[] {true, false}) {
                        String what = from + " to " + to + ", " + (zeros ? "zeros" : "errors") + " at " + at;
                        FakeDisk d = before.afterKill();
                        if (zeros) {
                            byte[] b = whole.clone();
                            Arrays.fill(b, at, at + 4096, (byte) 0);
                            d.set(now, b);
                        } else {
                            d.spoil(now, at, at + 1);
                        }
                        Vault again = Vault.open(d, vault.master(), vault.keyFile());
                        Checkup.tidy(again, Stop.NEVER);
                        for (int i = 0; i < 2; i++) {
                            Check.that(again.stat(to, Stop.NEVER) != null && again.stat(from, Stop.NEVER) == null, what);
                            Checkup.Result r = Checkup.run(again, (p, n, of) -> { }, Stop.NEVER);
                            Check.same(i == 0 && zeros ? Arrays.asList("One of the two labels of " + to + " was written again.") : Collections.emptyList(), r.repaired, what);
                            Check.same(zeros ? 0 : 1, r.badSpots, what);
                        }
                    }
                }
            }
        }
    }

    /** It can only be a loose contact, so the file is neither damaged nor something to delete. */
    @Test
    public void bothLabelsOnABadSpot() throws IOException {
        TamperTest.write(vault, "/other", new byte[] {1});
        int length = disk.get(place).length;
        disk.spoil(place, 0, length);
        again();
        List<FileItem> all = new ArrayList<>();
        Check.same(1, vault.list("/", all::add, Stop.NEVER), "the list says that there is something");
        Check.same(1, all.size());
        Check.fails(Kind.DAMAGED, () -> TamperTest.read(vault, "/film.mp4"));
        for (int i = 0; i < 2; i++) {
            Checkup.Result r = check();
            Check.same(1, r.badSpots);
            Check.that(!r.whole() && r.damaged.isEmpty() && r.unreadable.isEmpty() && r.repaired.isEmpty(), "nothing else");
            Checkup.deleteUnreadable(vault, Arrays.asList(place));
        }
        disk.spoil(place, 0, 0);
        Check.same(film, TamperTest.read(vault, "/film.mp4"));
        Check.that(check().whole(), "whole again");
    }

    /** With not a single item that can be read, it is the card. An empty list would look as if all files were gone. */
    @Test
    public void nothingCanBeRead() throws IOException {
        disk.spoil(place, 0, LONG);
        again();
        Check.fails(Kind.DAMAGED, () -> vault.list("/", i -> { }, Stop.NEVER));
        disk.trouble = new SourceException(Kind.OFFLINE, "The card is out.");
        Check.fails(Kind.LOCKED, () -> vault.list("/", i -> { }, Stop.NEVER));
        Check.fails(Kind.LOCKED, () -> vault.rescue("/film.mp4", new ByteArrayOutputStream(), n -> { }, Stop.NEVER));
    }

    /** What a crash has left in "new" stays too while the card has an error there. */
    @Test
    public void aLeftoverOnABadSpot() throws IOException {
        byte[] b = disk.get(place);
        disk.remove(place);
        String left = Vault.newName();
        disk.set(left, b);
        for (int from : new int[] {0, 100_000}) {
            disk.spoil(left, from, from == 0 ? LONG : from + SPOT);
            again();
            Check.same(0, Checkup.tidy(vault, Stop.NEVER));
            Check.that(disk.files().contains(left), "it is still there");
        }
        disk.spoil(left, 0, 0);
        again();
        Check.same(1, Checkup.tidy(vault, Stop.NEVER));
        Check.same(film, TamperTest.read(vault, "/film.mp4"));
    }

    /** The check looks at a file, somebody puts another one in its place, and only then the check writes its label again. */
    @Test(seconds = 120)
    public void aFileThatIsReplacedWhileItsLabelIsRepaired() throws Exception {
        int files = 6, repaired = 0;
        for (int run = 0; run < 150; run++) {
            byte[][] next = new byte[files][];
            for (int i = 0; i < files; i++) {
                String path = "/" + i;
                TamperTest.write(vault, path, SourceContract.bytes(50 + run, i));
                next[i] = SourceContract.bytes(1 + (run * 37 + i * 1009) % 5000, run + i);
            }
            for (String f : disk.files()) {
                if (!f.startsWith("data/") || f.equals(place)) continue;
                byte[] b = disk.get(f);
                b[run % 2 == 0 ? 10 : b.length - 10] ^= 1;
                disk.set(f, b);
            }
            Throwable[] failed = new Throwable[1];
            int order = run;
            Thread other = new Thread(() -> {
                try {
                    for (int i = 0; i < files; i++) {
                        int n = (i + order) % files;
                        TamperTest.write(vault, "/" + n, next[n]);
                    }
                } catch (Throwable e) {
                    failed[0] = e;
                }
            });
            other.start();
            Checkup.Result r = check();
            other.join();
            if (failed[0] != null) throw new AssertionError("run " + run, failed[0]);
            repaired += r.repaired.size();
            Check.that(r.whole(), "run " + run + ": " + r.damaged + r.unreadable + r.stuck + r.badSpots);
            for (int i = 0; i < files; i++) Check.same(next[i], TamperTest.read(vault, "/" + i), "run " + run + ", file " + i);
            r = check();
            Check.that(r.whole() && r.repaired.isEmpty(), "run " + run + ": " + r.repaired);
        }
        Check.that(repaired > 100, "the check had something to repair: " + repaired);
    }
}
