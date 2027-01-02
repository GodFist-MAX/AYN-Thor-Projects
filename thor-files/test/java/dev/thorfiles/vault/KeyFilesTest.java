package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;

/** The one thing that everything else in a vault depends on: its two key files, and the app's own copy of them. */
public class KeyFilesTest {
    private static final char[] PASSWORD = "seven green keys".toCharArray(), OTHER = "eight red doors".toCharArray();

    private final FakeDisk disk = new FakeDisk();
    private final KeyFile first;
    private final byte[] master;
    /** The name of the second one. */
    private final String own;

    public KeyFilesTest() throws IOException {
        Vault v = Vault.create(disk, PASSWORD, SlowKeyTest.QUICK, "");
        TamperTest.write(v, "/file", new byte[] {42});
        first = v.keyFile();
        master = v.master();
        own = Vault.ownKey(first.vault);
    }

    private static void opens(Disk d, char[] password, KeyFile spare) throws IOException {
        opens(d, password, spare, false);
    }

    private static Vault anyway(Disk d, char[] password, KeyFile... spares) throws IOException {
        return Vault.open(d, password, Arrays.asList(spares), true);
    }

    private static void opens(Disk d, char[] password, KeyFile spare, boolean anyway) throws IOException {
        Vault v = anyway ? anyway(d, password, spare) : Vault.open(d, password, spare);
        Check.that(v != null, "the password opens it");
        Check.same(new byte[] {42}, TamperTest.read(v, "/file"));
        v.close();
    }

    /** It opens, but only after a question. Until that is answered, nothing in the folder changes. */
    private static void opensAfterAQuestion(FakeDisk d, char[] password, KeyFile spare) throws IOException {
        FakeDisk before = d.afterKill();
        Check.fails(Vault.Unsure.class, () -> Vault.open(d, password, spare));
        Check.same(before.files(), d.files());
        for (String f : d.files()) Check.same(before.get(f), d.get(f), f);
        opens(d, password, spare, true);
    }

    private void healed(FakeDisk d, KeyFile with) {
        Check.same(with.bytes(), d.get(Vault.KEY), Vault.KEY);
        Check.same(with.bytes(), d.get(own), own);
        Check.same(2L, d.files().stream().filter(Vault::isKey).count(), "key files");
        Check.that(d.files().stream().noneMatch(f -> f.startsWith("new/")), "nothing is left over");
    }

    private FakeDisk broken(String... names) {
        FakeDisk d = disk.afterKill();
        for (String n : names) {
            byte[] b = d.get(n);
            b[90] ^= 1;
            d.set(n, b);
        }
        return d;
    }

    private FakeDisk without(String... names) {
        FakeDisk d = disk.afterKill();
        for (String n : names) d.remove(n);
        return d;
    }

    private FakeDisk with(KeyFile key) {
        FakeDisk d = disk.afterKill();
        d.set(Vault.KEY, key.bytes());
        d.set(own, key.bytes());
        return d;
    }

    @Test
    public void oneOfTheTwoIsEnough() throws IOException {
        for (String n : new String[] {Vault.KEY, own}) {
            for (FakeDisk d : new FakeDisk[] {broken(n), without(n)}) {
                Check.same(Arrays.asList(first), Vault.look(d));
                Check.same(null, Vault.open(d, OTHER, null), "a wrong password");
                opens(d, PASSWORD, null);
                healed(d, first);
            }
            for (FakeDisk d : new FakeDisk[] {broken(n), without(n)}) {
                Check.same(new byte[] {42}, TamperTest.read(Vault.open(d, master, first), "/file"));
                healed(d, first);
            }
        }
    }

    @Test
    public void theAppsCopyIsTheLastOne() throws IOException {
        Check.fails(Kind.DAMAGED, () -> Vault.open(broken(Vault.KEY, own), PASSWORD, null));
        Check.fails(Kind.NOT_FOUND, () -> Vault.open(without(Vault.KEY, own), PASSWORD, null));
        Check.fails(Kind.NOT_FOUND, () -> Vault.open(new FakeDisk(), PASSWORD, first));
        for (FakeDisk d : new FakeDisk[] {broken(Vault.KEY, own), without(Vault.KEY, own)}) {
            Check.same(null, Vault.open(d, OTHER, first), "a wrong password");
        }
        FakeDisk d = broken(Vault.KEY, own);
        opens(d, PASSWORD, first);
        healed(d, first);
        d = broken(Vault.KEY, own);
        Check.that(Vault.open(d, master, first) != null, "the fingerprint opens it");
        healed(d, first);

        // Whoever moves the folder takes its key files first or last, and then this isn't all of the vault.
        d = without(Vault.KEY, own);
        Check.same(null, Vault.open(d, master, first), "the fingerprint asks for the password");
        opensAfterAQuestion(d, PASSWORD, first);
        healed(d, first);
    }

    /** The app was ended between the two. Whichever password is used next, it is the only one from then on. */
    @Test
    public void twoPasswords() throws IOException {
        FakeDisk changed = disk.afterKill();
        Vault.open(changed, PASSWORD, null).changePassword(OTHER, SlowKeyTest.QUICK);
        KeyFile second = KeyFile.read(changed.get(Vault.KEY));
        healed(changed, second);
        Check.same(first.changes + 1, second.changes);
        Check.same(null, Vault.open(changed, PASSWORD, null), "the old password");
        opens(changed, OTHER, first);

        for (String fresh : new String[] {Vault.KEY, own}) {
            FakeDisk d = disk.afterKill();
            d.set(fresh, second.bytes());
            FakeDisk e = d.afterKill();
            opens(d, PASSWORD, null);
            healed(d, first);
            Check.same(null, Vault.open(d, OTHER, null));
            opens(e, OTHER, null);
            healed(e, second);
            Check.same(null, Vault.open(e, PASSWORD, null));
        }
    }

    /** A device that still has the old key file, after the password was changed on another one. */
    @Test
    public void theOldPasswordOpensOnlyAfterAQuestion() throws IOException {
        FakeDisk changed = disk.afterKill();
        Vault.open(changed, PASSWORD, null).changePassword(OTHER, SlowKeyTest.QUICK);
        opensAfterAQuestion(changed, PASSWORD, first);
        healed(changed, first);
        Check.same(null, Vault.open(changed, OTHER, first), "only the one that was used last");
    }

    /** Anybody who can write to the storage can do this without a password: it looks newer, and nothing opens it. */
    private KeyFile forged(int memory) throws Exception {
        byte[] b = first.bytes();
        ByteBuffer.wrap(b).putInt(24, first.changes + 1).putInt(32, memory);
        b[100] ^= 1;
        MessageDigest sum = MessageDigest.getInstance("SHA-256");
        sum.update(b, 0, 136);
        System.arraycopy(sum.digest(), 0, b, 136, 32);
        return KeyFile.read(b);
    }

    @Test
    public void forgedKeyFilesLockNobodyOut() throws Exception {
        KeyFile forged = forged(first.cost.memory);
        for (String n : new String[] {Vault.KEY, own}) {
            FakeDisk d = disk.afterKill();
            d.set(n, forged.bytes());
            opens(d, PASSWORD, null);
            healed(d, first);
        }
        FakeDisk d = with(forged);
        Check.same(null, Vault.open(d, PASSWORD, null), "a device that never knew another key file");
        Check.same(null, Vault.open(d, master, first), "the fingerprint asks for the password");
        Check.same(null, Vault.open(d, OTHER, first), "a wrong password");
        opensAfterAQuestion(d, PASSWORD, first);
        healed(d, first);
    }

    /** Nobody can tell a newer version of the app from somebody who only writes another number into the file. */
    @Test
    public void keyFilesOfANewerVersion() throws Exception {
        byte[] b = first.bytes();
        b[7]++;
        FakeDisk d = disk.afterKill();
        for (String n : new String[] {Vault.KEY, own}) d.set(n, b);
        Check.fails(Kind.UNSUPPORTED, () -> Vault.look(d));
        Check.fails(Kind.UNSUPPORTED, () -> Vault.open(d, PASSWORD, null));
        Check.same(null, Vault.open(d, master, first), "the fingerprint asks for the password");
        Check.same(null, Vault.open(d, OTHER, first), "a wrong password");
        opensAfterAQuestion(d, PASSWORD, first);
        healed(d, first);
    }

    /** All key files of this vault were replaced by those of another one, and its files are still there. */
    @Test
    public void theAppTriesWhatItKnowsAboutTheFolder() throws IOException {
        KeyFile theirs = Vault.create(new FakeDisk(), OTHER, SlowKeyTest.QUICK, "").keyFile();
        FakeDisk d = without(own);
        d.set(Vault.KEY, theirs.bytes());
        Check.fails(Vault.Unsure.class, () -> Vault.open(d, PASSWORD, Arrays.asList(theirs, first), false));
        Check.same(new byte[] {42}, TamperTest.read(anyway(d, PASSWORD, theirs, first), "/file"));
        Check.same(first.bytes(), d.get(own));
    }

    /** It asks for as much memory as is allowed, which is more than a device gives to an app. */
    @Test(seconds = 120)
    public void aKeyFileThatAsksForTooMuch() throws Exception {
        KeyFile forged = forged(1024 * 1024);
        FakeDisk d = disk.afterKill();
        d.set(Vault.KEY, forged.bytes());
        opens(d, PASSWORD, null);
        healed(d, first);
        opensAfterAQuestion(with(forged), PASSWORD, first);
    }

    /** Without the password, nobody can tell a key file that was changed elsewhere from one that somebody made up. */
    @Test
    public void theFingerprintTrustsNoOtherKeyFile() throws IOException {
        FakeDisk changed = disk.afterKill();
        Vault.open(changed, PASSWORD, null).changePassword(OTHER, SlowKeyTest.QUICK);
        KeyFile second = KeyFile.read(changed.get(Vault.KEY));
        for (String n : new String[] {Vault.KEY, own, "vault (2).key", null}) {
            FakeDisk d = n == null ? with(second) : disk.afterKill();
            if (n != null) d.set(n, second.bytes());
            byte[] key = d.get(Vault.KEY), copy = d.get(own);
            Check.same(null, Vault.open(d, master, first));
            Check.same(key, d.get(Vault.KEY), "left as it is");
            Check.same(copy, d.get(own), "left as it is");
            opens(d, OTHER, first);
            healed(d, second);
            Check.that(Vault.open(d, master, second) != null, "after that it works again");
        }
        Check.same(null, Vault.open(disk, Crypto.random(32), first), "the key of another vault");
    }

    /** Somebody has kept both versions of a file with the same name. */
    @Test
    public void keyFilesWithANumber() throws IOException {
        FakeDisk changed = disk.afterKill();
        Vault.open(changed, PASSWORD, null).changePassword(OTHER, SlowKeyTest.QUICK);
        KeyFile second = KeyFile.read(changed.get(Vault.KEY));
        for (char[] password : new char[][] {PASSWORD, OTHER}) {
            FakeDisk d = disk.afterKill();
            d.set("vault (2).key", second.bytes());
            d.set(own.replace(".", " (1)."), second.bytes());
            opens(d, password, null);
            healed(d, password == PASSWORD ? first : second);
        }
        FakeDisk only = without(Vault.KEY, own);
        only.set("Vault - copy.KEY", first.bytes());
        only.set("vault plans.key", new byte[30]);
        opens(only, PASSWORD, null);
        Check.same(first.bytes(), only.get(Vault.KEY));
        Check.same(first.bytes(), only.get(own));
        Check.same(new byte[30], only.get("vault plans.key"), "somebody else's file");
    }

    /** Two vaults are in one folder after somebody has copied the one over the other. Each still opens with its own password. */
    @Test
    public void anotherVaultsKeyFiles() throws IOException {
        FakeDisk other = new FakeDisk();
        KeyFile theirs = Vault.create(other, OTHER, SlowKeyTest.QUICK, "").keyFile();
        String theirOwn = Vault.ownKey(theirs.vault);
        for (KeyFile spare : new KeyFile[] {null, first, theirs}) {
            FakeDisk d = disk.afterKill();
            for (String f : other.files()) d.set(f, other.get(f));
            for (String f : other.folders()) if (!d.folders().contains(f)) d.makeFolder(f);
            Check.same(theirs, Vault.look(d).get(0));
            Check.same(2L, Vault.look(d).stream().distinct().count(), "both are there");
            opens(d, PASSWORD, spare);
            Vault v = Vault.open(d, OTHER, spare);
            Check.same(Collections.emptyList(), TamperTest.names(v, "/"));
            v.changePassword(PASSWORD, SlowKeyTest.QUICK);
            Check.same(first.bytes(), d.get(own), "only its own two change");
            Check.same(v.keyFile().bytes(), d.get(theirOwn));
            Check.same(v.keyFile().bytes(), d.get(Vault.KEY));
        }

        // Only the key files came over, and this vault's own one is gone.
        FakeDisk d = without(Vault.KEY, own);
        d.set(Vault.KEY, theirs.bytes());
        d.set(theirOwn, theirs.bytes());
        Check.same(null, Vault.open(d, PASSWORD, null), "this password isn't for that key file");
        Check.fails(Kind.DAMAGED, () -> anyway(d, OTHER));
        Check.same(theirs.bytes(), d.get(Vault.KEY), "and nothing was changed");
        Check.same(null, Vault.open(d, master, first), "the fingerprint asks for the password");
        opensAfterAQuestion(d, PASSWORD, first);
        Check.same(first.bytes(), d.get(own));
        Check.same(theirs.bytes(), d.get(Vault.KEY), "the other vault keeps its key file");
        opens(d, PASSWORD, null);

        // The same password for both, and only one of the two files was replaced.
        FakeDisk e = disk.afterKill();
        KeyFile same = Vault.create(new FakeDisk(), PASSWORD, SlowKeyTest.QUICK, "").keyFile();
        e.set(Vault.KEY, same.bytes());
        opens(e, PASSWORD, null);
        Check.same(first.bytes(), e.get(own));
        Check.same(same.bytes(), e.get(Vault.KEY));
    }

    /** An old copy of the key files was put back. The app's own copy is newer. */
    @Test
    public void olderKeyFiles() throws IOException {
        Vault.open(disk, PASSWORD, null).changePassword(OTHER, SlowKeyTest.QUICK);
        KeyFile second = KeyFile.read(disk.get(Vault.KEY));
        FakeDisk d = with(first);
        opens(d.afterKill(), PASSWORD, second);
        opens(d, OTHER, second);
        healed(d, second);
    }

    /** Programs that copy a folder can leave out the empty ones, and an empty vault has nothing else. */
    @Test
    public void anEmptyVaultWithoutItsFolders() throws IOException {
        FakeDisk d = new FakeDisk();
        KeyFile k = Vault.create(d, PASSWORD, SlowKeyTest.QUICK, "").keyFile();
        for (String gone : new String[] {Vault.NEW, Vault.DATA, null}) {
            FakeDisk e = d.afterKill();
            if (gone == null || gone.equals(Vault.NEW)) e.remove(Vault.NEW);
            if (gone == null || gone.equals(Vault.DATA)) {
                e.remove(Vault.DATA);
                // Or something is taking the files away right now.
                Check.fails(Vault.Unsure.class, () -> Vault.open(e, PASSWORD, null));
                Check.same(null, Vault.open(e, Vault.open(d, PASSWORD, null).master(), k), "the fingerprint asks for the password");
            }
            Vault v = anyway(e, PASSWORD);
            Check.same(Collections.emptyList(), TamperTest.names(v, "/"));
            TamperTest.write(v, "/file", new byte[] {42});
            opens(e, PASSWORD, null);
        }
    }

    /** The first folder is gone, and others are there. */
    @Test
    public void aPartIsMissing() throws IOException {
        FakeDisk d = disk.afterKill();
        Vault v = Vault.open(d, PASSWORD, null);
        v.makeFolder("/folder", Stop.NEVER);
        TamperTest.write(v, "/folder/x", new byte[] {1});
        d.remove(Vault.folder(v.top));
        Check.fails(Kind.LOCKED, () -> {
            d.remove(Vault.KEY);
            TamperTest.write(v, "/new", new byte[1]);
        });
        for (boolean keysToo : new boolean[] {false, true}) {
            FakeDisk e = d.afterKill();
            if (keysToo) e.remove(own);
            Check.fails(Vault.Unsure.class, () -> Vault.open(e, PASSWORD, first));
            Vault left = anyway(e, PASSWORD, first);
            Check.same(0, TamperTest.names(left, "/").size());
            Checkup.run(left, (p, n, of) -> { }, Stop.NEVER);
            Check.same(new byte[] {1}, TamperTest.read(left, "/Recovered folder/x"));
            healed(e, first);
        }
    }

    /** Only the app's own copy of the key file fits, and nothing in the folder is the vault's. */
    @Test
    public void noVaultAtAll() throws IOException {
        FakeDisk d = new FakeDisk();
        d.makeFolder(Vault.DATA);
        for (boolean anyway : new boolean[] {false, true}) {
            Check.fails(Kind.NOT_FOUND, () -> Vault.open(d, PASSWORD, Collections.singletonList(first), anyway));
        }
        FakeDisk other = new FakeDisk();
        TamperTest.write(Vault.create(other, OTHER, SlowKeyTest.QUICK, ""), "/file", new byte[] {7});
        for (String f : other.files()) if (Vault.isKey(f)) other.remove(f);
        Check.fails(Kind.NOT_FOUND, () -> Vault.open(other, PASSWORD, Collections.singletonList(first), true));
    }

    @Test
    public void storageThatCanOnlyBeRead() throws IOException {
        FakeDisk d = broken(own);
        d.readOnly = true;
        opens(d, PASSWORD, null);
        Check.that(!Arrays.equals(d.get(Vault.KEY), d.get(own)), "nothing was written");
        Vault v = Vault.open(d, PASSWORD, null);
        Check.fails(Kind.DENIED, () -> v.makeFolder("/x", Stop.NEVER));
        Checkup.Result r = Checkup.run(v, (p, n, of) -> { }, Stop.NEVER);
        Check.that(r.stuck != null && !r.whole() && r.damaged.isEmpty(), "the check says that it can't repair: " + r.stuck);
    }
}
