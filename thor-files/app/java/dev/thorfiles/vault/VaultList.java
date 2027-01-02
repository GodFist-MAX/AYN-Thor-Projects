package dev.thorfiles.vault;

import dev.thorfiles.fs.NewFile;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * The vaults that the app knows, each with the app's own copy of its key file. A vault that isn't in here opens from its
 * folder as before. But if the key files in the folder are damaged, the copy in here is the last one. So nothing but the
 * user takes a vault off this list. One that isn't in its folder any more is only marked as gone.
 */
final class VaultList {
    private static final int VERSION = 2;

    static final class Known {
        /** The id of its source. */
        final String id;
        final File folder;
        /** The key file as it was when a password opened it last. */
        final KeyFile key;
        /** The vault's key, which only a fingerprint can open. Null if the fingerprint isn't set up. */
        final byte[] sealed;
        /** It wasn't in its folder when the app looked there last. */
        final boolean gone;

        private Known(String id, File folder, KeyFile key, byte[] sealed, boolean gone) {
            this.id = id;
            this.folder = folder;
            this.key = key;
            this.sealed = sealed;
            this.gone = gone;
        }

        private Known in(File folder, boolean gone) {
            return new Known(id, folder, key, sealed, gone);
        }

        private Known with(KeyFile key) {
            return new Known(id, folder, key, sealed, gone);
        }

        private Known with(byte[] sealed) {
            return new Known(id, folder, key, sealed, gone);
        }
    }

    private final File file;
    private final Predicate<File> isThere;
    private List<Known> all;
    /** Whoever looks into folders holds this, so that the others don't have to wait for a slow card. */
    private final Object search = new Object();
    /** Whether the folder of each vault was there when {@link #hasNews} was asked last. */
    private final Map<String, Boolean> there = new ConcurrentHashMap<>();

    VaultList(File file) {
        this(file, f -> true);
    }

    /** The second one says whether the storage of a folder is in the device now. */
    VaultList(File file, Predicate<File> isThere) {
        this.file = file;
        this.isThere = isThere;
    }

    private synchronized List<Known> known() {
        if (all == null) all = read();
        return all;
    }

    List<Known> all() {
        return new ArrayList<>(known());
    }

    /** Null if the app doesn't know it any more. */
    Known get(String id) {
        for (Known k : known()) if (k.id.equals(id)) return k;
        return null;
    }

    /** The vault in this folder, by the folder's path alone. Nothing is read from it. */
    Known at(File folder) {
        for (Known k : known()) if (!k.gone && isPath(k.folder, folder)) return k;
        return null;
    }

    /** Neither a card nor Android's own storage tells "A" from "a". */
    private static boolean isPath(File a, File b) {
        return a.getPath().equalsIgnoreCase(b.getPath());
    }

    /** The vault's key for the fingerprint, or null if it doesn't open the vault any more. */
    synchronized void seal(String id, byte[] sealed) throws IOException {
        Known k = get(id);
        if (k != null) write(changed(k.with(sealed)));
    }

    private List<Known> changed(Known k) {
        List<Known> next = all();
        next.replaceAll(o -> o.id.equals(k.id) ? k : o);
        return next;
    }

    synchronized void remove(String id) throws IOException {
        List<Known> next = all();
        next.removeIf(k -> k.id.equals(id));
        write(next);
    }

    /**
     * The entry of the vault that lies in this folder. One that isn't known yet is added. Throws if there is no vault.
     * In the background, because it looks into the folders.
     */
    Known find(File folder) throws IOException {
        synchronized (search) {
            Known here = at(folder);
            List<KeyFile> keys;
            try {
                keys = VaultSource.lookAll(folder);
            } catch (SourceException e) {
                if (e.kind == Kind.OFFLINE || e.kind == Kind.DENIED) throw e;
                // Without its key files, a vault still opens with the app's copy of them.
                Known mine = null;
                for (Known k : known()) if (isPath(k.folder, folder) && (mine == null || k == here) && isHere(folder, k.key)) mine = k;
                if (here != null && here != mine) place(here, here.folder, true);
                if (mine != null) return place(mine, folder);
                if (here == null || e instanceof KeyFile.Newer) throw e;
                throw new SourceException(Kind.NOT_FOUND, "There is no vault in this folder any more. From now on it opens like any other.", e);
            }
            if (here != null) {
                if (isHere(folder, here.key)) return place(here, folder);
                place(here, here.folder, true);
            }
            List<Known> all = all();
            // An entry that is in its folder comes before one that is free to take it, or both would stand for one vault.
            all.sort(Comparator.comparing(k -> k.gone));
            for (KeyFile key : keys) {
                for (Known k : all) {
                    if (!same(k.key, key)) continue;
                    // The same vault in two folders is a copy, and each of them gets an entry of its own.
                    if (k.gone || VaultSource.isSame(k.folder, folder) || isThere.test(k.folder) && !isHere(k.folder, key)) return place(k, folder);
                }
            }
            return add(folder, keys.get(0));
        }
    }

    /**
     * A vault that was taken off the list gets the same id again, so whatever remembered a place in it still finds it. Only
     * a second copy of a vault gets another one.
     */
    private synchronized Known add(File folder, KeyFile key) {
        String id = VaultSource.PREFIX + "-" + Crypto.base32(key.vault, key.vault.length);
        if (get(id) != null) id = VaultSource.PREFIX + "-" + Crypto.base32(Crypto.random(10), 10);
        Known added = new Known(id, folder, key, null, false);
        List<Known> next = all();
        next.add(added);
        keep(next);
        return added;
    }

    /**
     * Looks whether a vault is in its folder. If it isn't, it looks around there, because the folder or one above it can
     * have another name now. Returns the entry as it is after that, or null if the vault isn't there.
     */
    Known again(Known k) throws IOException {
        if (!isThere.test(k.folder)) throw new SourceException(Kind.OFFLINE, "The storage that this vault is on isn't in the device. Is it on a card?");
        synchronized (search) {
            if (!isTaken(k) && isHere(k.folder, k.key)) return place(k, k.folder);
            File found = null;
            for (File f : near(k.folder)) {
                if (at(f) != null || !has(f, k.key)) continue;
                if (found != null) {
                    // Nobody can tell which of the two is only a copy.
                    found = null;
                    break;
                }
                found = f;
            }
            if (found != null) return place(k, found);
            place(k, k.folder, true);
            return null;
        }
    }

    /** Where a folder can be if it got another name, or if one above it did. */
    private static List<File> near(File folder) {
        File missing = folder;
        String below = "";
        for (File up = missing.getParentFile(); up != null && !up.isDirectory(); up = up.getParentFile()) {
            below = "/" + missing.getName() + below;
            missing = up;
        }
        File[] there = missing.getParentFile() == null ? null : missing.getParentFile().listFiles(File::isDirectory);
        List<File> near = new ArrayList<>();
        if (there != null) for (File f : there) near.add(new File(f.getPath() + below));
        return near;
    }

    /** Looks by the usual names only, because there can be many folders. */
    private static boolean has(File folder, KeyFile key) {
        for (String name : new String[] {Vault.ownKey(key.vault), Vault.KEY}) {
            File f = new File(folder, name);
            if (f.length() != KeyFile.SIZE) continue;
            try {
                if (Arrays.equals(KeyFile.vaultOf(Files.readAllBytes(f.toPath())), key.vault)) return true;
            } catch (IOException e) {
                // Then it isn't this one.
            }
        }
        return false;
    }

    boolean refresh() {
        return refresh(k -> false);
    }

    /**
     * Looks which vaults are in their folders, for the list that the user sees. Returns whether there was anything new.
     * Nobody can say that of one whose folder is just on the way to another place, so the caller names those.
     */
    boolean refresh(Predicate<Known> onTheWay) {
        synchronized (search) {
            boolean any = false;
            for (Known k : all()) {
                if (!isThere.test(k.folder)) continue;
                boolean gone;
                try {
                    gone = isTaken(k) || !isHere(k.folder, k.key);
                } catch (IOException e) {
                    continue;
                }
                // In this order: whoever moves a folder says where it is before it lets go of the vault.
                if (gone != k.gone && !onTheWay.test(k) && replace(k, k.in(k.folder, gone))) any = true;
            }
            return any;
        }
    }

    /** False if the entry is another one by now, because somebody knew more than the one who wants to change it. */
    private synchronized boolean replace(Known before, Known now) {
        if (get(before.id) != before) return false;
        keep(changed(now));
        return true;
    }

    /**
     * For when something in this folder has changed: whether that was the coming or going of a vault's folder, so that
     * {@link #refresh} has something to do. Reads nothing, because this can be asked a few times a second.
     */
    boolean hasNews(File folder) {
        boolean any = false;
        for (Known k : known()) {
            if (!isIn(folder, k.folder)) continue;
            boolean now = k.folder.isDirectory();
            Boolean before = there.put(k.id, now);
            any |= now != (before == null ? !k.gone : before);
        }
        return any;
    }

    /** The app has given a folder another place, and the vaults in it go along. Returns whether there were any. In the background. */
    boolean moved(File from, File to) {
        // In the trash, a vault isn't there. Its entry waits at the old place.
        if (isInTrash(to)) return false;
        synchronized (search) {
            Map<String, File> go = new HashMap<>();
            for (Known k : known()) if (!k.gone && isIn(from, k.folder)) go.put(k.id, along(k.folder, from, to));
            for (Known k : known()) {
                File now = k.gone ? foundAgain(k, from, to) : null;
                if (now != null && !isKnown(k.key, now, go)) go.put(k.id, now);
            }
            return !go.isEmpty() && go(go);
        }
    }

    /**
     * Where a vault is now that counted as gone. Somebody can have looked at its old place before the news of its move came,
     * or it comes back from the trash, maybe with another name. In there, only the name says what it was before. Null if this
     * isn't the vault.
     */
    private static File foundAgain(Known k, File from, File to) {
        for (File f = k.folder; f != null; f = f.getParentFile()) {
            if (!(isInTrash(from) ? f.getName().equalsIgnoreCase(from.getName()) : isPath(f, from))) continue;
            File now = along(k.folder, f, to);
            if (isHereNow(now, k.key)) return now;
        }
        return null;
    }

    /** Whether an entry stands for this vault in this folder already, or will once these have gone. */
    private boolean isKnown(KeyFile key, File folder, Map<String, File> go) {
        for (Known o : known()) {
            File at = go.containsKey(o.id) ? go.get(o.id) : o.gone ? null : o.folder;
            if (at != null && isPath(at, folder) && same(o.key, key)) return true;
        }
        return false;
    }

    private synchronized boolean go(Map<String, File> to) {
        List<Known> next = all();
        next.replaceAll(k -> {
            if (to.containsKey(k.id)) return k.in(to.get(k.id), false);
            // A vault that was there before was replaced. If it is still there, the next look finds it.
            return to.values().stream().anyMatch(f -> isPath(f, k.folder)) ? k.in(k.folder, true) : k;
        });
        keep(next);
        return true;
    }

    private static File along(File folder, File from, File to) {
        return new File(to.getPath() + folder.getPath().substring(from.getPath().length()));
    }

    /** Whether it is the folder itself or something in it. */
    static boolean isIn(File folder, File f) {
        String a = folder.getPath().toLowerCase(Locale.ROOT), b = f.getPath().toLowerCase(Locale.ROOT);
        return b.equals(a) || b.startsWith(a + "/");
    }

    /** Whether the app's own trash is around it. */
    static boolean isInTrash(File folder) {
        return folder.getPath().toLowerCase(Locale.ROOT).contains("/.thorfiles/trash/");
    }

    /** Whether another vault lies in the same folder, after somebody has copied the one over the other. */
    boolean isShared(Known k) {
        for (Known o : known()) if (!o.id.equals(k.id) && !o.gone && !k.gone && isPath(o.folder, k.folder)) return true;
        return false;
    }

    /** For a vault that seems to be gone: whether another entry stands for the one that is in its folder. */
    private boolean isTaken(Known k) {
        for (Known o : known()) {
            if (k.gone && !o.gone && same(o.key, k.key) && VaultSource.isSame(o.folder, k.folder)) return true;
        }
        return false;
    }

    /** The key files that the app has for the vault in this folder: its own first, then those of vaults that were there before. */
    List<KeyFile> keys(Known k) {
        List<KeyFile> keys = new ArrayList<>();
        keys.add(k.key);
        for (Known o : known()) if (!o.id.equals(k.id) && VaultSource.isSame(o.folder, k.folder)) keys.add(o.key);
        return keys;
    }

    /**
     * A password has opened the vault with this key file. Only that proves that a key file is the right one, so this is
     * when the app takes it over. Returns the vault's entry, or null if the user took it off the list meanwhile. It is
     * another entry if two vaults share the folder and it was the password of the other one.
     */
    Known opened(String id, KeyFile key) {
        synchronized (search) {
            Known asked = get(id);
            if (asked == null) return null;
            if (same(asked.key, key)) return take(id, asked.folder, key);
            Known other = known().stream().filter(o -> same(o.key, key) && (o.gone || VaultSource.isSame(o.folder, asked.folder)))
                    .min(Comparator.comparing(o -> o.gone)).orElse(null);
            return other == null ? add(asked.folder, key) : take(other.id, asked.folder, key);
        }
    }

    private synchronized Known take(String id, File folder, KeyFile key) {
        Known k = get(id);
        if (k == null) return null;
        k = k.in(folder, false).with(key);
        keep(changed(k));
        return k;
    }

    private Known place(Known k, File folder) {
        return place(k, folder, false);
    }

    private synchronized Known place(Known k, File folder, boolean gone) {
        Known now = get(k.id);
        // The user can have taken it off the list in the meantime.
        if (now == null || now.folder.equals(folder) && now.gone == gone) return now == null ? k : now;
        now = now.in(folder, gone);
        keep(changed(now));
        return now;
    }

    /** Whether the vault with this key file is in the folder. Key files that nobody can read can be its own. */
    private static boolean isHere(File folder, KeyFile key) throws IOException {
        if (!folder.isDirectory()) return false;
        try {
            return holds(folder, key);
        } catch (SourceException e) {
            if (e.kind == Kind.OFFLINE || e.kind == Kind.DENIED) throw e;
            return new File(folder, Vault.DATA).isDirectory();
        }
    }

    private static boolean isHereNow(File folder, KeyFile key) {
        try {
            return holds(folder, key);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean holds(File folder, KeyFile key) throws IOException {
        return VaultSource.ids(folder).stream().anyMatch(id -> Arrays.equals(id, key.vault));
    }

    private static boolean same(KeyFile a, KeyFile b) {
        return Arrays.equals(a.vault, b.vault);
    }

    private List<Known> read() {
        List<Known> found = new ArrayList<>();
        if (!file.exists()) return found;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(Files.readAllBytes(file.toPath())))) {
            if (in.readInt() != VERSION) return found;
            for (int n = in.readInt(); n > 0; n--) {
                String id = in.readUTF();
                File folder = new File(in.readUTF());
                boolean gone = in.readBoolean();
                KeyFile key = KeyFile.read(bytes(in));
                byte[] sealed = bytes(in);
                found.add(new Known(id, folder, key, sealed.length == 0 ? null : sealed, gone));
            }
        } catch (IOException e) {
            // What could be read is better than nothing, and the vaults themselves don't depend on it.
        }
        return found;
    }

    private static byte[] bytes(DataInputStream in) throws IOException {
        byte[] b = new byte[in.readUnsignedShort()];
        in.readFully(b);
        return b;
    }

    /** What can't be stored counts until the app ends. A full device is no reason to keep a vault closed. */
    private synchronized void keep(List<Known> next) {
        try {
            write(next);
        } catch (IOException e) {
            // The next change stores it along.
        }
    }

    private void write(List<Known> next) throws IOException {
        all = next;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(b);
        out.writeInt(VERSION);
        out.writeInt(next.size());
        for (Known k : next) {
            out.writeUTF(k.id);
            out.writeUTF(k.folder.getPath());
            out.writeBoolean(k.gone);
            for (byte[] part : new byte[][] {k.key.bytes(), k.sealed == null ? new byte[0] : k.sealed}) {
                out.writeShort(part.length);
                out.write(part);
            }
        }
        try {
            NewFile.write(file, b.toByteArray());
        } catch (IOException e) {
            throw new SourceException(Kind.NO_SPACE, "The list of vaults couldn't be stored. Is the device full?", e);
        }
    }
}
