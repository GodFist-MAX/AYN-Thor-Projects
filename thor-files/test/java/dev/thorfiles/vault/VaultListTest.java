package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.vault.VaultList.Known;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/** The list of vaults, and how it follows folders that other apps rename, move and copy. */
public class VaultListTest {
    private static final char[] PASSWORD = "four loud clocks".toCharArray();

    private final File place = Check.folder(), file = new File(place, "app/vaults");
    private final VaultList list = new VaultList(file);

    private File vault(String name) throws IOException {
        File f = new File(place, name);
        Check.that(f.mkdirs(), name);
        Vault.create(new FolderDisk(f), PASSWORD, SlowKeyTest.QUICK, "").close();
        return f;
    }

    private static void copy(File from, File to) throws IOException {
        Files.copy(from.toPath(), to.toPath());
        File[] in = from.listFiles();
        if (in != null) for (File f : in) copy(f, new File(to, f.getName()));
    }

    @Test
    public void keepsWhatItKnows() throws IOException {
        Check.same(0, list.all().size());
        Known a = list.find(vault("a")), b = list.find(vault("b"));
        list.put(b.with(new byte[] {1, 2, 3}));

        VaultList later = new VaultList(file);
        List<Known> all = later.all();
        Check.same(2, all.size());
        Check.same(a.id, all.get(0).id);
        Check.same(a.folder, all.get(0).folder);
        Check.same(a.key, all.get(0).key);
        Check.same(null, all.get(0).sealed);
        Check.same(new byte[] {1, 2, 3}, all.get(1).sealed);
        Check.same(b.id, later.at(b.folder).id);

        later.remove(a.id);
        Check.same(null, new VaultList(file).get(a.id));
        Check.same(b.id, new VaultList(file).get(b.id).id);
    }

    @Test
    public void addsAVaultOnce() throws IOException {
        File a = vault("a");
        Known k = list.find(a);
        Check.same(k.id, list.find(a).id);
        Check.same(1, list.all().size());
        Check.same(Kind.NOT_FOUND, Check.fails(Kind.NOT_FOUND, () -> list.find(place)).kind);
    }

    /** Whoever opens the folder under its new name sees the same vault, and not a second one. */
    @Test
    public void knowsAFolderThatWasMoved() throws IOException {
        File a = vault("a"), b = new File(place, "deeper/b");
        Known k = list.find(a);
        list.put(k.with(new byte[] {7}));
        Check.that(b.getParentFile().mkdir() && a.renameTo(b), "moved");
        Known now = list.find(b);
        Check.same(k.id, now.id);
        Check.same(b, now.folder);
        Check.same(new byte[] {7}, now.sealed);
        Check.same(1, new VaultList(file).all().size());
    }

    @Test
    public void findsAFolderWithANewName() throws IOException {
        vault("other");
        File a = vault("a"), b = new File(place, "Holiday");
        Known k = list.find(a);
        Check.same(a, list.again(k).folder);
        Check.that(a.renameTo(b), "renamed");
        Check.same(b, list.again(k).folder);
        Check.same(b, new VaultList(file).get(k.id).folder);

        Check.that(b.renameTo(new File(place, "app/b")), "moved to where nobody looks");
        Check.same(b, list.again(list.get(k.id)).folder);
    }

    @Test
    public void aCopyIsAVaultOfItsOwn() throws IOException {
        File a = vault("a"), b = new File(place, "b");
        Known k = list.find(a);
        copy(a, b);
        Known copy = list.find(b);
        Check.that(!copy.id.equals(k.id), "another id");
        Check.same(a, list.get(k.id).folder);

        // With both known, one that is gone is not taken for the other.
        Check.that(a.renameTo(new File(place, "app/a")), "gone");
        Check.same(a, list.again(k).folder);
        Check.same(copy.id, list.find(b).id);
        Check.same(2, list.all().size());
    }

    @Test
    public void anotherVaultInTheSameFolder() throws IOException {
        File a = vault("a");
        Known k = list.find(a);
        Check.that(a.renameTo(new File(place, "app/a")), "away");
        vault("a");
        Known now = list.find(a);
        Check.that(!now.id.equals(k.id), "another vault");
        Check.same(1, list.all().size());
    }

    @Test
    public void aKnownFolderWithoutItsKeyFiles() throws IOException {
        File a = vault("a");
        Known k = list.find(a);
        for (String n : new String[] {Vault.KEY, Vault.COPY}) Check.that(new File(a, n).delete(), n);
        Check.same(k.id, list.find(a).id, "the app's copy is enough");

        Check.that(new File(a, Vault.DATA).renameTo(new File(place, "app/data")), "now the vault is gone");
        Check.fails(Kind.NOT_FOUND, () -> list.find(a));
        Check.same(null, list.at(a));
    }

    @Test
    public void aDamagedListIsNoReasonToStop() throws IOException {
        list.find(vault("a"));
        list.find(vault("b"));
        byte[] whole = Files.readAllBytes(file.toPath());
        for (int n = 0; n < whole.length; n++) {
            Files.write(file.toPath(), Arrays.copyOf(whole, n));
            Check.that(new VaultList(file).all().size() < 2, "cut after " + n);
        }
        VaultList cut = new VaultList(file);
        cut.find(new File(place, "b"));
        Check.same(2, new VaultList(file).all().size());
    }
}
