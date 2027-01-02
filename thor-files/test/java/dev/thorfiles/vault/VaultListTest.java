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

/** The list of vaults, and how it follows folders that other apps rename, move and copy. Nothing takes the app's copy of a key file away. */
public class VaultListTest {
    private static final char[] PASSWORD = "four loud clocks".toCharArray(), OTHER = "two quiet bells".toCharArray();

    private final File place = Check.folder(), file = new File(place, "app/vaults");
    private final VaultList list = new VaultList(file);

    private File vault(String name) throws IOException {
        File f = new File(place, name);
        Check.that(f.mkdirs(), name);
        Vault.create(new FolderDisk(f), PASSWORD, SlowKeyTest.QUICK, "").close();
        return f;
    }

    private File renamed(File f, String name) {
        File to = new File(place, name);
        Check.that(to.getParentFile().isDirectory() || to.getParentFile().mkdirs(), name);
        Check.that(f.renameTo(to), name);
        return to;
    }

    private static void delete(File f) {
        File[] in = f.listFiles();
        if (in != null) for (File i : in) delete(i);
        Check.that(f.delete(), f.getPath());
    }

    private static void withoutKeyFiles(File vault) {
        for (File f : vault.listFiles()) if (Vault.isKey(f.getName())) Check.that(f.delete(), f.getName());
    }

    /** What the app knows after a restart. */
    private Known later(Known k) {
        return new VaultList(file).get(k.id);
    }

    @Test
    public void keepsWhatItKnows() throws IOException {
        Check.same(0, list.all().size());
        Known a = list.find(vault("a")), b = list.find(vault("b"));
        list.seal(b.id, new byte[] {1, 2, 3});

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
        File a = vault("a");
        Known k = list.find(a);
        list.seal(k.id, new byte[] {7});
        File b = renamed(a, "deeper/b");
        Known now = list.find(b);
        Check.same(k.id, now.id);
        Check.same(b, now.folder);
        Check.same(new byte[] {7}, now.sealed);
        Check.same(1, new VaultList(file).all().size());
    }

    @Test
    public void findsAFolderWithANewName() throws IOException {
        vault("other");
        File a = vault("a");
        Known k = list.find(a);
        Check.same(a, list.again(k).folder);
        File b = renamed(a, "Holiday");
        Check.same(b, list.again(k).folder);
        Check.same(b, later(k).folder);

        File c = renamed(b, "app/b");
        Check.same(null, list.again(list.get(k.id)), "nobody looks there");
        Check.that(later(k).gone, "but it stays in the list");
        Check.same(null, list.at(b));
        Check.that(c.renameTo(b), "back");
        Check.same(b, list.again(list.get(k.id)).folder);
        Check.that(!later(k).gone, "there again");
    }

    @Test
    public void findsAFolderBelowOneWithANewName() throws IOException {
        File a = vault("Safe/deeper/a");
        vault("Other/deeper/a");
        Known k = list.find(a);
        renamed(new File(place, "Safe"), "Things");
        Check.same(new File(place, "Things/deeper/a"), list.again(k).folder);
    }

    /** One of them is a backup, and changes must not go in there only because it looks the same. */
    @Test
    public void takesNoneOfTwo() throws IOException {
        File a = vault("a");
        Known k = list.find(a);
        for (String name : new String[] {"b", "c"}) Copies.copy(a, new File(place, name));
        delete(a);
        Check.same(null, list.again(k));
        Check.same(a, later(k).folder);
        Check.same(k.id, list.find(new File(place, "c")).id, "the user says which one it is");
        Check.that(!later(k).gone, "there again");
    }

    @Test
    public void aCopyIsAVaultOfItsOwn() throws IOException {
        File a = vault("a"), b = new File(place, "b");
        Known k = list.find(a);
        Copies.copy(a, b);
        Known copy = list.find(b);
        Check.that(!copy.id.equals(k.id), "another id");
        Check.same(a, list.get(k.id).folder);

        // With both known, one that is gone is not taken for the other.
        renamed(a, "app/a");
        Check.same(null, list.again(k));
        Check.same(copy.id, list.find(b).id);
        Check.same(2, list.all().size());
        Check.same(a, later(k).folder);
    }

    /** Without the card, nobody knows whether the vault is still on it. */
    @Test
    public void aCopyOfAVaultOnACardThatIsOut() throws IOException {
        boolean[] in = {true};
        VaultList list = new VaultList(file, f -> in[0] || !f.getName().equals("a"));
        File a = vault("a"), b = new File(place, "b");
        Known k = list.find(a);
        Copies.copy(a, b);
        File away = renamed(a, "app/a");
        in[0] = false;
        Check.fails(Kind.OFFLINE, () -> list.again(k));
        Check.that(!list.refresh(), "no news");
        Check.that(!later(k).gone, "nobody knows");
        Check.that(!list.find(b).id.equals(k.id), "an entry of its own");
        in[0] = true;
        Check.that(away.renameTo(a), "back");
        Check.same(a, list.again(k).folder);
    }

    /** Another vault has come to the place of this one. The key file of the first one stays, also if it is the last one there is. */
    @Test
    public void anotherVaultInTheSameFolder() throws IOException {
        File a = vault("a");
        Known k = list.find(a);
        list.seal(k.id, new byte[] {7});
        File away = renamed(a, "app/a");
        vault("a");
        Known now = list.find(a);
        Check.that(!now.id.equals(k.id), "another vault");
        Check.same(now.id, list.at(a).id);
        Check.that(later(k).gone && later(k).key.equals(k.key), "the first one is still known");
        Check.same(new byte[] {7}, later(k).sealed);
        Check.same(now.id, list.find(a).id);
        Check.same(2, list.all().size());

        Known back = list.find(away);
        Check.same(k.id, back.id);
        Check.that(!back.gone && back.sealed != null, "and it is back with everything that the app knew");
        Check.same(2, new VaultList(file).all().size());
    }

    @Test
    public void aKnownFolderWithoutItsKeyFiles() throws IOException {
        File a = vault("a");
        Known k = list.find(a);
        withoutKeyFiles(a);
        Check.same(k.id, list.find(a).id, "the app's copy is enough");
        Check.same(k.id, list.again(k).id);

        File data = new File(a, Vault.DATA), away = new File(place, "app/data");
        Check.that(data.renameTo(away), "now the vault is gone");
        Check.fails(Kind.NOT_FOUND, () -> list.find(a));
        Check.same(null, list.at(a));
        Check.fails(Kind.NOT_FOUND, () -> list.find(a));
        Check.that(later(k).gone && later(k).key.equals(k.key), "its key file is still known");

        // A card with a fault can show a folder in many ways, one after the other.
        Check.that(away.renameTo(data), "back");
        Check.same(k.id, list.find(a).id);
        Check.same(k.id, list.at(a).id);
    }

    @Test
    public void damagedKeyFiles() throws IOException {
        File a = vault("a");
        Known k = list.find(a);
        for (File f : a.listFiles()) if (Vault.isKey(f.getName())) Files.write(f.toPath(), new byte[KeyFile.SIZE]);
        Check.same(k.id, list.find(a).id);
        Check.same(k.id, list.again(k).id);
        VaultSource s = new VaultSource(k.id, a);
        Check.that(s.unlock(PASSWORD, list.keys(k), false, x -> { }), "the app's copy opens it");
        s.lock();
    }

    /** A card doesn't tell "A" from "a". Elsewhere, both can be there, and then the key file says which one it is. */
    /** This version can't open those key files, but it can see whose they are. */
    @Test
    public void keyFilesOfALaterVersion() throws IOException {
        File v = vault("v");
        Known k = list.find(v);
        for (File f : v.listFiles()) {
            if (!Vault.isKey(f.getName())) continue;
            byte[] b = Files.readAllBytes(f.toPath());
            b[7] = 2;
            b[150] ^= 1;
            Files.write(f.toPath(), b);
        }
        Check.same(k.id, list.find(v).id);
        list.refresh();
        Check.that(!list.get(k.id).gone && list.again(list.get(k.id)) != null, "it is in its folder");
        File w = renamed(v, "w");
        Check.same(w, list.again(list.get(k.id)).folder, "found by its key files");
        Known theirs = list.find(vault("v"));
        Check.that(!theirs.id.equals(k.id), "another vault in the old place is no reason to take it for this one");
        list.remove(k.id);
        Check.that(Check.fails(Kind.UNSUPPORTED, () -> list.find(w)).getMessage().contains("newer version"), "it says why");
        Check.same(1, list.all().size());
    }

    @Test
    public void onlyTheLettersHaveChanged() throws IOException {
        File a = vault("vault");
        Known k = list.find(a);
        File b = renamed(a, "Vault");
        // The app lists the folder after such a rename, too. Without that, Android's shared storage takes a moment to find the new name.
        Check.that(Arrays.asList(place.list()).contains("Vault"), "the new name");
        Check.same(k.id, list.at(b).id);
        Check.same(k.id, list.find(b).id);
        Check.same(b, later(k).folder);
        Check.same(1, list.all().size());
    }

    @Test
    public void goesAlongWithAFolder() throws IOException {
        Known a = list.find(vault("Safe/a")), b = list.find(vault("Safe/deeper/b")), c = list.find(vault("Safer/c"));
        Check.that(list.moved(new File(place, "safe"), new File(place, "Things")), "two went along");
        Check.same(new File(place, "Things/a"), later(a).folder);
        Check.same(new File(place, "Things/deeper/b"), later(b).folder);
        Check.same(c.folder, later(c).folder);
        Check.that(!list.moved(new File(place, "Things/a/data/x"), new File(place, "x")), "only a file in a vault");
        Check.that(!list.moved(new File(place, "nothing"), new File(place, "x")), "nothing known");
    }

    /** What was at this place before doesn't go along with what is there now. */
    @Test
    public void onlyWhatIsThereGoesAlong() throws IOException {
        File a = vault("a");
        Known first = list.find(a);
        renamed(a, "app/a");
        Known second = list.find(vault("a"));
        Check.that(list.moved(a, new File(place, "b")), "moved");
        Check.same(a, later(first).folder);
        Check.same(new File(place, "b"), later(second).folder);
    }

    /** The app says that a folder has changed before it says where the vault in it went, and somebody can look in between. */
    @Test
    public void aLookBeforeTheNewsOfAMove() throws IOException {
        Known k = list.find(vault("a"));
        File b = renamed(k.folder, "b");
        Check.that(list.refresh() && later(k).gone, "it seems to be gone");
        Check.that(list.moved(k.folder, b), "it goes along");
        Check.same(b, later(k).folder);
        Check.that(!later(k).gone, "it is there");
        Check.that(!list.refresh(), "nothing new");
    }

    /** Both entries knew the vault at the old place, but only one of them can stand for it at the new one. */
    @Test
    public void aLookBeforeTheNewsWithTwoEntriesForOneVault() throws IOException {
        File a = vault("a"), copy = new File(place, "copy");
        Copies.copy(a, copy);
        Known first = list.find(a), second = list.find(copy);
        renamed(a, "app/a");
        list.refresh();
        renamed(copy, "a");
        Check.that(list.moved(copy, a), "the copy went to the old place of the first one");
        File b = renamed(a, "b");
        list.refresh();
        Check.that(later(first).gone && later(second).gone, "both seem to be gone");
        Check.that(list.moved(a, b), "it goes along");
        Check.same(1L, new VaultList(file).all().stream().filter(k -> !k.gone).count());
        Check.same(1L, new VaultList(file).all().stream().filter(k -> k.folder.equals(b)).count());
    }

    /** A look takes its time. What somebody has told meanwhile is newer than what it saw. */
    @Test
    public void newsInTheMiddleOfALook() throws IOException {
        Known k = list.find(vault("a"));
        File b = renamed(k.folder, "b");
        Check.that(!list.refresh(x -> !list.moved(k.folder, b)), "the look changes nothing");
        Check.same(b, later(k).folder);
        Check.that(!later(k).gone, "it is there");
    }

    @Test
    public void whileTheFolderIsOnTheWay() throws IOException {
        Known k = list.find(vault("a")), other = list.find(vault("other"));
        renamed(k.folder, "app/a");
        renamed(other.folder, "app/other");
        Check.that(list.refresh(x -> x.id.equals(k.id)), "the other one");
        Check.that(!later(k).gone && later(other).gone, "nobody can say yet where it is");
        Check.that(list.refresh() && later(k).gone, "now somebody can");
    }

    /** The app only says that something in a folder has changed, and not what. */
    @Test
    public void aFolderThatComesAndGoesIsNews() throws IOException {
        Known k = list.find(vault("Safe/a"));
        Check.that(!list.hasNews(place), "nothing has happened");
        File away = renamed(k.folder, "app/a");
        Check.that(!list.hasNews(away.getParentFile()), "no vault of the list was ever there");
        Check.that(list.hasNews(new File(place, "Safe")), "it went");
        Check.that(!list.hasNews(place), "that isn't new any more");
        Check.that(list.refresh() && later(k).gone, "gone");
        Check.that(!list.hasNews(place), "still nothing new");
        renamed(away, "Safe/a");
        Check.that(list.hasNews(place), "it came back");
        Check.that(list.refresh() && !later(k).gone, "there");
        Check.that(!list.hasNews(place), "that isn't new any more either");
    }

    /** After a start of the app, only the list knows how it was. */
    @Test
    public void itIsNewsAfterAStartToo() throws IOException {
        Known k = list.find(vault("a"));
        File away = renamed(k.folder, "app/a");
        Check.that(new VaultList(file).hasNews(place), "it went");
        list.refresh();
        Check.that(!new VaultList(file).hasNews(place), "it was gone before");
        renamed(away, "a");
        Check.that(new VaultList(file).hasNews(place), "it came back");
    }

    private int inTrash;

    /** The app only says that the folder above has changed when something goes into the trash. */
    private File trashed(File folder) throws IOException {
        File there = renamed(folder, ".thorfiles/trash/20270102T032455123Z-7/" + ++inTrash + "/" + folder.getName());
        Check.that(list.hasNews(folder.getParentFile()) && list.refresh(), "something new");
        return there;
    }

    @Test
    public void inTheTrashItIsNotThere() throws IOException {
        Known k = list.find(vault("a"));
        File trash = trashed(k.folder);
        Check.that(later(k).gone, "gone");
        Check.same(k.folder, later(k).folder);
        Check.same(null, list.at(trash));
        // Somebody can also bring it there by hand, and then it's an ordinary move.
        Check.that(!list.moved(k.folder, trash), "nothing goes along");
        Check.same(k.folder, later(k).folder);
        Check.same(null, list.again(list.get(k.id)));

        renamed(trash, "a");
        Check.that(list.hasNews(place) && list.refresh(), "it is back");
        Check.that(!later(k).gone, "there");
        Check.that(!list.moved(trash, k.folder), "that was known already");
        Check.same(k.folder, later(k).folder);
    }

    @Test
    public void backFromTheTrashBeforeAnybodyHasLooked() throws IOException {
        Known k = list.find(vault("a"));
        File trash = trashed(k.folder);
        renamed(trash, "a");
        Check.that(list.moved(trash, k.folder), "it goes along");
        Check.that(!later(k).gone, "there");
        Check.that(!list.refresh(), "nothing new");
    }

    /** That happens when something else has its name now. */
    @Test
    public void backFromTheTrashWithAnotherName() throws IOException {
        Known a = list.find(vault("Safe/a")), b = list.find(vault("Safe/deeper/b")), c = list.find(vault("Other/Safe"));
        File trash = trashed(new File(place, "Safe"));
        trashed(c.folder);
        Check.that(later(a).gone && later(b).gone && later(c).gone, "all of them are gone");
        Check.that(new File(place, "Safe").mkdir(), "a new folder");
        File back = renamed(trash, "Safe 2");
        Check.that(list.moved(trash, back), "two went along");
        Check.same(new File(back, "a"), later(a).folder);
        Check.same(new File(back, "deeper/b"), later(b).folder);
        Check.that(!later(a).gone && !later(b).gone, "there");
        Check.that(later(c).gone, "only its folder's name is the same");
        Check.same(c.folder, later(c).folder);
        Check.that(!list.refresh(), "nothing new");
    }

    @Test
    public void backFromTheTrashWhereANewVaultIs() throws IOException {
        Known old = list.find(vault("a"));
        File trash = trashed(old.folder);
        Known young = list.find(vault("a"));
        Check.that(later(old).gone && !later(young).gone, "the new one");
        File back = renamed(trash, "a 2");
        Check.that(list.moved(trash, back), "the old one");
        Check.same(back, later(old).folder);
        Check.same(young.folder, later(young).folder);
        Check.that(!later(old).gone && !later(young).gone, "both are there");
    }

    @Test
    public void backFromTheTrashInPlaceOfANewVault() throws IOException {
        Known old = list.find(vault("a"));
        File trash = trashed(old.folder);
        Known young = list.find(vault("a"));
        list.hasNews(place);
        renamed(young.folder, ".thorfiles/trash/20270102T032502456Z-8/1/a");
        renamed(trash, "a");
        Check.that(!list.hasNews(place), "there was a folder before, and there is one now");
        Check.that(list.moved(trash, old.folder), "the old one");
        Check.that(!later(old).gone && later(young).gone, "only the old one is there");
        Check.same(old.id, list.at(old.folder).id);
        Check.that(!list.refresh(), "nothing new");
    }

    @Test
    public void theTrashWasEmptied() throws IOException {
        Known k = list.find(vault("a"));
        File backup = new File(place, "Backup of a");
        Copies.copy(k.folder, backup);
        delete(trashed(k.folder));
        Check.that(!list.refresh(), "nothing new");
        Check.same(k.key, later(k).key);
        Check.same(backup, list.again(list.get(k.id)).folder);
        Check.that(!later(k).gone, "the copy takes its place");
    }

    /** Otherwise two vaults that don't know of each other would be open in the same folder. */
    @Test
    public void twoEntriesAreNeverTheSameVaultInTheSameFolder() throws IOException {
        File a = vault("a"), b = new File(place, "b");
        Copies.copy(a, b);
        Known first = list.find(a), second = list.find(b);
        Check.that(!first.id.equals(second.id), "a copy is a vault of its own");

        // The app replaces the copy with a newer one.
        delete(b);
        renamed(a, "b");
        list.moved(a, b);
        Check.that(!later(first).gone && later(second).gone, "only one of them is there");
        Check.same(b, later(first).folder);
        list.refresh();
        Check.same(null, list.again(list.get(second.id)));
        Check.that(!later(first).gone && later(second).gone, "still");
        Check.same(first.id, list.find(b).id);

        // The same by another app, and somebody opens the key file there.
        Copies.copy(b, a);
        Check.same(second.id, list.find(a).id);
        delete(b);
        list.refresh();
        renamed(a, "b");
        Check.same(second.id, list.find(b).id);
        list.refresh();
        Check.same(null, list.again(list.get(first.id)));
        Check.that(later(first).gone && !later(second).gone, "now it is the other one");
        Check.same(2, list.all().size());
    }

    @Test
    public void twoVaultsInOneFolderGoAlongTogether() throws IOException {
        File a = vault("a"), b = vault("b");
        Known first = list.find(a), second = list.find(b);
        Copies.merge(b, a, Copies.There.KEEP_BOTH);
        delete(b);
        list.refresh();
        Check.that(later(second).gone, "gone");
        Check.that(!list.isShared(list.get(first.id)), "nobody knows the other one in there yet");
        Known shared = list.opened(first.id, second.key);
        Check.same(second.id, shared.id, "it has its entry already");
        Check.same(a, later(second).folder);
        Check.same(2, list.all().size());
        Check.same(first.id, list.find(a).id);
        Check.that(list.isShared(list.get(first.id)) && list.isShared(shared), "both are in there");
        File to = renamed(a, "c");
        Check.that(list.moved(a, to), "moved");
        Check.same(to, later(first).folder);
        Check.same(to, later(shared).folder);
        Check.that(!later(first).gone && !later(shared).gone, "both are there");
        list.refresh();
        Check.that(!later(first).gone && !later(shared).gone, "both are there");
    }

    @Test
    public void looksWhoIsThere() throws IOException {
        File a = vault("a");
        Known k = list.find(a);
        list.find(vault("b"));
        Check.that(!list.refresh(), "no news");
        File away = renamed(a, "app/a");
        Check.that(list.refresh() && later(k).gone, "gone");
        Check.that(!list.refresh(), "no news");
        Check.that(away.renameTo(a) && list.refresh() && !later(k).gone, "back");
    }

    /** An unsaved text only remembers the vault's id and a path. It has to find its place again. */
    @Test
    public void aVaultThatIsAddedAgainHasTheSameId() throws IOException {
        File a = vault("a"), b = new File(place, "b");
        Known k = list.find(a);
        list.seal(k.id, new byte[] {7});
        list.remove(k.id);
        Check.same(null, later(k));
        Known again = list.find(a);
        Check.same(k.id, again.id);
        Check.same(null, again.sealed, "the fingerprint is gone with the first one");

        list.remove(k.id);
        a = renamed(a, "deeper/c");
        Check.same(k.id, new VaultList(file).find(a).id, "after a restart and with another name");
        Check.that(!new VaultList(file).find(vault("d")).id.equals(k.id), "another vault has another one");

        // Only one of two copies can have it. The other one keeps its own, whatever happens to the first one.
        VaultList later = new VaultList(file);
        Copies.copy(a, b);
        Known copy = later.find(b);
        Check.that(!copy.id.equals(k.id) && copy.id.startsWith(VaultSource.PREFIX + "-"), "another id");
        later.remove(k.id);
        Check.same(copy.id, later.find(b).id);
        Check.same(k.id, later.find(a).id);
        Check.same(3, later.all().size());
    }

    /** Two vaults were copied over each other. Each password opens its own one, and each of them has its own entry. */
    @Test
    public void thePasswordOfTheOtherVaultInTheFolder() throws IOException {
        File a = vault("a"), b = new File(place, "b");
        Check.that(b.mkdir(), "b");
        Vault.create(new FolderDisk(b), OTHER, SlowKeyTest.QUICK, "").close();
        Known first = list.find(a);
        list.seal(first.id, new byte[] {7});
        KeyFile theirs = VaultSource.look(b);
        Copies.merge(b, a, Copies.There.REPLACE);
        Check.same(first.id, list.find(a).id);

        VaultSource s = new VaultSource(first.id, a);
        Check.that(s.unlock(OTHER, list.keys(first), false, x -> { }), "the other one opens");
        Known other = list.opened(first.id, s.keyFile());
        s.lock();
        Check.same(2, new VaultList(file).all().size());
        Check.that(!other.id.equals(first.id) && other.key.equals(theirs) && other.folder.equals(a) && !other.gone, "it has its own entry");
        Check.that(later(first).key.equals(first.key) && later(first).sealed != null && !later(first).gone, "the first one is as it was");
        Check.same(Arrays.asList(theirs, first.key), list.keys(other));
        list.remove(other.id);
        Check.same(other.id, list.opened(first.id, theirs).id, "the same id again");

        // And the other way round. No third entry comes up.
        s = new VaultSource(other.id, a);
        Check.that(s.unlock(PASSWORD, list.keys(other), false, x -> { }), "the first one opens");
        Check.same(first.id, list.opened(other.id, s.keyFile()).id);
        s.lock();
        Check.same(2, list.all().size());
        Check.same(first.key, later(first).key);
        Check.same(theirs, later(other).key);

        list.remove(first.id);
        Check.same(null, list.opened(first.id, theirs), "the user took it off the list");
        Check.same(1, list.all().size());
    }

    @Test
    public void anOpeningWithTheSamePasswordChangesNothing() throws IOException {
        Known k = list.find(vault("a"));
        list.seal(k.id, new byte[] {7});
        list.opened(k.id, k.key);
        Check.same(1, list.all().size());
        Check.same(new byte[] {7}, later(k).sealed);
    }

    /** A vault can be opened to make room on the device. */
    @Test
    public void whatCannotBeStoredCountsForNow() throws IOException {
        Files.write(new File(place, "app").toPath(), new byte[1]);
        File a = vault("a");
        Known k = list.find(a);
        Check.same(k.id, list.find(a).id);
        Check.same(0, new VaultList(file).all().size());
        Check.fails(Kind.NO_SPACE, () -> list.seal(k.id, new byte[1]));
        Check.that(new File(place, "app").delete(), "room again");
        list.seal(k.id, new byte[1]);
        Check.same(k.id, new VaultList(file).all().get(0).id);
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
