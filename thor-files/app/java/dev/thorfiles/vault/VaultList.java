package dev.thorfiles.vault;

import dev.thorfiles.fs.NewFile;
import dev.thorfiles.fs.SourceException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The vaults that the app knows. It is only for comfort: a vault that isn't in this list any more opens from its folder
 * as before, and then it is in the list again.
 */
final class VaultList {
    private static final int VERSION = 1;

    static final class Known {
        /** The id of its source. */
        final String id;
        final File folder;
        /** The key file as it was when a password opened it last. */
        final KeyFile key;
        /** The vault's key, which only a fingerprint can open. Null if the fingerprint isn't set up. */
        final byte[] sealed;

        private Known(String id, File folder, KeyFile key, byte[] sealed) {
            this.id = id;
            this.folder = folder;
            this.key = key;
            this.sealed = sealed;
        }

        Known in(File folder) {
            return new Known(id, folder, key, sealed);
        }

        Known with(KeyFile key) {
            return new Known(id, folder, key, sealed);
        }

        Known with(byte[] sealed) {
            return new Known(id, folder, key, sealed);
        }
    }

    private final File file;
    private List<Known> all;
    /** Whoever looks into folders holds this, so that the others don't have to wait for a slow card. */
    private final Object search = new Object();

    VaultList(File file) {
        this.file = file;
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

    /** By the name of the folder alone. Nothing is read from it. */
    Known at(File folder) {
        for (Known k : known()) if (k.folder.equals(folder)) return k;
        return null;
    }

    /** Adds it, or takes the place of the one with the same id. */
    synchronized void put(Known k) throws IOException {
        List<Known> next = all();
        for (int i = 0; ; i++) {
            if (i == next.size()) next.add(k);
            else if (next.get(i).id.equals(k.id)) next.set(i, k);
            else continue;
            break;
        }
        write(next);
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
            KeyFile key;
            try {
                key = VaultSource.look(folder);
            } catch (SourceException e) {
                if (here == null || e.kind == SourceException.Kind.OFFLINE) throw e;
                // Without its key files, a vault still opens with the app's copy of them.
                if (new File(folder, Vault.DATA).isDirectory()) return here;
                remove(here.id);
                throw new SourceException(SourceException.Kind.NOT_FOUND, "There is no vault in this folder any more. From now on it opens like any other.", e);
            }
            if (here != null && same(here.key, key)) return here;
            for (Known k : known()) {
                // The same vault in two folders is a copy, and each of them gets an entry of its own.
                if (same(k.key, key) && !isIn(k.folder, key)) return moved(k, folder);
            }
            if (here != null) remove(here.id);
            Known added = new Known(VaultSource.PREFIX + "-" + Crypto.base32(Crypto.random(10), 10), folder, key, null);
            put(added);
            return added;
        }
    }

    /** Looks for a vault whose folder has another name now. Returns the entry as it is after that. */
    Known again(Known k) throws IOException {
        synchronized (search) {
            File[] near = k.folder.exists() ? null : k.folder.getParentFile().listFiles(File::isDirectory);
            if (near == null) return k;
            for (File f : near) {
                if (at(f) == null && isIn(f, k.key)) return moved(k, f);
            }
            return k;
        }
    }

    private Known moved(Known k, File folder) throws IOException {
        Known old = at(folder);
        if (old != null) remove(old.id);
        Known now = k.in(folder);
        put(now);
        return now;
    }

    private static boolean isIn(File folder, KeyFile key) {
        try {
            return same(VaultSource.look(folder), key);
        } catch (IOException e) {
            return false;
        }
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
                KeyFile key = KeyFile.read(bytes(in));
                byte[] sealed = bytes(in);
                found.add(new Known(id, folder, key, sealed.length == 0 ? null : sealed));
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

    private void write(List<Known> next) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(b);
        out.writeInt(VERSION);
        out.writeInt(next.size());
        for (Known k : next) {
            out.writeUTF(k.id);
            out.writeUTF(k.folder.getPath());
            for (byte[] part : new byte[][] {k.key.bytes(), k.sealed == null ? new byte[0] : k.sealed}) {
                out.writeShort(part.length);
                out.write(part);
            }
        }
        try {
            NewFile.write(file, b.toByteArray());
        } catch (IOException e) {
            throw new SourceException(SourceException.Kind.NO_SPACE, "The list of vaults couldn't be stored. Is the device full?", e);
        }
        all = next;
    }
}
