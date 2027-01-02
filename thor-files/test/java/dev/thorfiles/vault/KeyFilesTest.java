package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;

/** The one thing that everything else in a vault depends on: its two key files, and the app's own copy of them. */
public class KeyFilesTest {
    private static final char[] PASSWORD = "seven green keys".toCharArray(), OTHER = "eight red doors".toCharArray();

    private final FakeDisk disk = new FakeDisk();
    private final KeyFile first;
    private final byte[] master;

    public KeyFilesTest() throws IOException {
        Vault v = Vault.create(disk, PASSWORD, PasswordTest.QUICK, "");
        TamperTest.write(v, "/file", new byte[] {42});
        first = v.keyFile();
        master = v.master();
    }

    private static void opens(Disk d, char[] password, KeyFile spare) throws IOException {
        Vault v = Vault.open(d, password, spare);
        Check.that(v != null, "the password opens it");
        Check.same(new byte[] {42}, TamperTest.read(v, "/file"));
        v.close();
    }

    private void healed(FakeDisk d, KeyFile with) {
        Check.same(with.bytes(), d.get(Vault.KEY), Vault.KEY);
        Check.same(with.bytes(), d.get(Vault.COPY), Vault.COPY);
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

    @Test
    public void oneOfTheTwoIsEnough() throws IOException {
        for (String n : new String[] {Vault.KEY, Vault.COPY}) {
            for (FakeDisk d : new FakeDisk[] {broken(n), without(n)}) {
                Check.same(first, Vault.look(d));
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
        Check.fails(Kind.DAMAGED, () -> Vault.open(broken(Vault.KEY, Vault.COPY), PASSWORD, null));
        Check.fails(Kind.NOT_FOUND, () -> Vault.open(without(Vault.KEY, Vault.COPY), PASSWORD, null));
        Check.fails(Kind.NOT_FOUND, () -> Vault.open(new FakeDisk(), PASSWORD, first));
        for (FakeDisk d : new FakeDisk[] {broken(Vault.KEY, Vault.COPY), without(Vault.KEY, Vault.COPY)}) {
            Check.same(null, Vault.open(d, OTHER, first), "a wrong password");
            opens(d, PASSWORD, first);
            healed(d, first);
        }
        for (FakeDisk d : new FakeDisk[] {broken(Vault.KEY, Vault.COPY), without(Vault.KEY, Vault.COPY)}) {
            Check.that(Vault.open(d, master, first) != null, "the fingerprint opens it");
            healed(d, first);
        }
    }

    /** The app was ended between the two. Whichever password is used next, it is the only one from then on. */
    @Test
    public void twoPasswords() throws IOException {
        FakeDisk changed = disk.afterKill();
        Vault.open(changed, PASSWORD, null).changePassword(OTHER, PasswordTest.QUICK);
        KeyFile second = KeyFile.read(changed.get(Vault.KEY));
        healed(changed, second);
        Check.same(first.changes + 1, second.changes);
        Check.same(null, Vault.open(changed, PASSWORD, null), "the old password");
        Check.same(null, Vault.open(changed, PASSWORD, first), "the old password, and a device that still has the old key file");
        opens(changed, OTHER, first);

        for (String fresh : new String[] {Vault.KEY, Vault.COPY}) {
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

    /** Without the password, nobody can tell a key file that was changed elsewhere from one that somebody made up. */
    @Test
    public void theFingerprintTrustsNoOtherKeyFile() throws IOException {
        FakeDisk changed = disk.afterKill();
        Vault.open(changed, PASSWORD, null).changePassword(OTHER, PasswordTest.QUICK);
        KeyFile second = KeyFile.read(changed.get(Vault.KEY));
        for (String n : new String[] {Vault.KEY, Vault.COPY, null}) {
            FakeDisk d = disk.afterKill();
            if (n == null || n.equals(Vault.KEY)) d.set(Vault.KEY, second.bytes());
            if (n == null || n.equals(Vault.COPY)) d.set(Vault.COPY, second.bytes());
            byte[] key = d.get(Vault.KEY), copy = d.get(Vault.COPY);
            Check.same(null, Vault.open(d, master, first));
            Check.same(key, d.get(Vault.KEY), "left as it is");
            Check.same(copy, d.get(Vault.COPY), "left as it is");
            opens(d, OTHER, first);
            Check.that(Vault.open(d, master, second) != null, "after that it works again");
        }
        Check.same(null, Vault.open(disk, Crypto.random(32), first), "the key of another vault");
    }

    /** A file manager that puts two vaults into one folder leaves the key files of one and the files of both. */
    @Test
    public void anotherVaultsKeyFiles() throws IOException {
        FakeDisk other = new FakeDisk();
        KeyFile theirs = Vault.create(other, OTHER, PasswordTest.QUICK, "").keyFile();
        FakeDisk d = disk.afterKill();
        d.set(Vault.KEY, theirs.bytes());
        d.set(Vault.COPY, theirs.bytes());
        Check.same(null, Vault.open(d, PASSWORD, null), "this password isn't for that key file");
        Check.fails(Kind.DAMAGED, () -> Vault.open(d, OTHER, null));
        Check.same(theirs.bytes(), d.get(Vault.KEY), "and nothing was changed");
        Check.same(null, Vault.open(d, master, first), "the fingerprint asks for the password");
        opens(d, PASSWORD, first);
        healed(d, first);

        // The same password for both, and only one of the two files was replaced.
        FakeDisk same = new FakeDisk(), e = disk.afterKill();
        e.set(Vault.KEY, Vault.create(same, PASSWORD, PasswordTest.QUICK, "").keyFile().bytes());
        opens(e, PASSWORD, null);
        healed(e, first);
    }

    /** An old copy of the key files was put back. The app's own copy is newer. */
    @Test
    public void olderKeyFiles() throws IOException {
        Vault.open(disk, PASSWORD, null).changePassword(OTHER, PasswordTest.QUICK);
        KeyFile second = KeyFile.read(disk.get(Vault.KEY));
        disk.set(Vault.KEY, first.bytes());
        disk.set(Vault.COPY, first.bytes());
        opens(disk.afterKill(), PASSWORD, second);
        opens(disk, OTHER, second);
        healed(disk, second);
    }

    /** Programs that copy a folder can leave out the empty ones, and an empty vault has nothing else. */
    @Test
    public void anEmptyVaultWithoutItsFolders() throws IOException {
        FakeDisk d = new FakeDisk();
        KeyFile k = Vault.create(d, PASSWORD, PasswordTest.QUICK, "").keyFile();
        for (String gone : new String[] {Vault.NEW, Vault.DATA, null}) {
            FakeDisk e = d.afterKill();
            if (gone == null || gone.equals(Vault.NEW)) e.remove(Vault.NEW);
            if (gone == null || gone.equals(Vault.DATA)) e.remove(Vault.DATA);
            Vault v = Vault.open(e, PASSWORD, null);
            Check.same(Collections.emptyList(), TamperTest.names(v, "/"));
            TamperTest.write(v, "/file", new byte[] {42});
            opens(e, PASSWORD, null);
            healed(e, k);
        }
    }

    @Test
    public void storageThatCanOnlyBeRead() throws IOException {
        FakeDisk d = broken(Vault.COPY);
        d.readOnly = true;
        opens(d, PASSWORD, null);
        Check.that(!Arrays.equals(d.get(Vault.KEY), d.get(Vault.COPY)), "nothing was written");
        Vault v = Vault.open(d, PASSWORD, null);
        Check.fails(Kind.DENIED, () -> v.makeFolder("/x", Stop.NEVER));
        Checkup.Result r = Checkup.run(v, (p, n, of) -> { }, Stop.NEVER);
        Check.that(r.stuck != null && !r.whole() && r.damaged.isEmpty(), "the check says that it can't repair: " + r.stuck);
    }
}
