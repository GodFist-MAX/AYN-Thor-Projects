package dev.thorfiles.vault;

import dev.thorfiles.app.Remover;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Deletes the original of a file that is in a vault now. */
final class Original implements Remover {
    /**
     * Keeps a list of folders for when the app is ended, where nobody else can read it: the name of a folder that goes
     * into a vault is private too.
     */
    interface Memory {
        List<String> read() throws IOException;

        void write(List<String> folders) throws IOException;
    }

    /** From more folders than that, no jobs take their files at the same time. */
    private static final int MOST = 16;

    /** Whose key files lie in a folder. A server is slow, so this counts for a moment. */
    private static final class Seen {
        private static final long MOMENT = 5_000_000_000L;

        final FileSource source;
        final String folder;
        final List<byte[]> vaults;
        private final long at = System.nanoTime();

        Seen(FileSource source, String folder, List<byte[]> vaults) {
            this.source = source;
            this.folder = folder;
            this.vaults = vaults;
        }

        boolean counts(FileSource s, String f) {
            return source == s && folder.equals(f) && System.nanoTime() - at < MOMENT;
        }
    }

    private final Predicate<File> onCard;
    private final Memory memory;
    /** Folders where files are written over in this run of the app, the one of the newest file last. */
    private final Set<String> now = new LinkedHashSet<>();
    /** Those where one may be left that is only half done. Null until they are known. */
    private Set<String> half;
    private volatile Seen last;

    Original(Predicate<File> onCard) {
        this(onCard, null);
    }

    Original(Predicate<File> onCard, Memory memory) {
        this.onCard = onCard;
        this.memory = memory;
    }

    @Override
    public void remove(FileSource from, FileItem item, Stop stop) throws IOException {
        // Whoever moves the folder of an open vault into that vault would lose all of it here.
        VaultSource open = ownerOf(from, item.path, stop);
        if (open != null) {
            throw new SourceException(Kind.DENIED, "“" + item.name + "” belongs to the vault “" + open.name() + "”, which is open. So it stays where it is.");
        }
        File f = item.folder || item.link ? null : from.file(item.path);
        // Android encrypts the internal storage itself, so nobody can look there for what was deleted. A card has nothing like that.
        if (f != null && onCard.test(f)) wipe(f, stop);
        else from.delete(item.path, stop);
    }

    private void wipe(File f, Stop stop) throws IOException {
        String folder = f.getParent();
        if (begins(folder)) finish(folder, stop);
        try {
            Wiped.delete(f, stop);
        } catch (SourceException e) {
            failed(folder);
            throw e;
        }
    }

    /**
     * For the start of the app, and for when a card comes in: does the rest where a crash or a card that was pulled out
     * has left an original half written over. In the background.
     */
    void finish(Stop stop) {
        for (String folder : half()) finish(folder, stop);
    }

    private void finish(String folder, Stop stop) {
        File f = new File(folder);
        // Its card can be out.
        if (!f.isDirectory()) return;
        try {
            Wiped.finish(f, stop);
            done(folder);
        } catch (IOException e) {
            failed(folder);
        }
    }

    private synchronized List<String> half() {
        if (half == null) {
            half = new LinkedHashSet<>();
            try {
                if (memory != null) half.addAll(memory.read());
            } catch (IOException e) {
                // Then the next file that is taken out of such a folder brings it up.
            }
        }
        return new ArrayList<>(half);
    }

    /** Whether nothing was taken out of this folder yet, so that something from before can be in there. */
    private synchronized boolean begins(String folder) {
        half();
        boolean first = !now.remove(folder);
        now.add(folder);
        if (!first) return false;
        if (now.size() > MOST) now.remove(now.iterator().next());
        write();
        return true;
    }

    private synchronized void done(String folder) {
        if (half.remove(folder)) write();
    }

    private synchronized void failed(String folder) {
        now.remove(folder);
        half.add(folder);
        write();
    }

    private void write() {
        List<String> all = new ArrayList<>(half);
        for (String f : now) if (!half.contains(f)) all.add(f);
        try {
            // A card that never comes back must not keep its folders in the list for ever.
            if (memory != null) memory.write(all.subList(Math.max(0, all.size() - 2 * MOST), all.size()));
        } catch (IOException e) {
            // That only matters if the app ends before this file is gone.
        }
    }

    /** The open vault that this file is a piece of, or null. */
    private VaultSource ownerOf(FileSource from, String path, Stop stop) throws IOException {
        // What is in an archive or in another vault is a copy of its own.
        String home = from.inside() != null || from instanceof VaultSource ? null : Vault.home(path);
        if (home == null) return null;
        Seen s = last;
        // The same folder can be reached by other ways than its path, such as root or a server on this device. Its key files say whose it is.
        if (s == null || !s.counts(from, home)) last = s = new Seen(from, home, vaultsIn(from, home, stop));
        for (FileSource v : Sources.open()) {
            if (v instanceof VaultSource && ((VaultSource) v).needs(from.file(home), s.vaults)) return (VaultSource) v;
        }
        return null;
    }

    private static List<byte[]> vaultsIn(FileSource from, String folder, Stop stop) throws IOException {
        List<String> keys = new ArrayList<>();
        from.list(folder, i -> {
            if (!i.folder && !i.link && Vault.isKey(i.name)) keys.add(i.path);
        }, stop);
        List<byte[]> vaults = new ArrayList<>();
        for (String k : keys) {
            try (SeekableByteChannel in = from.open(k, stop)) {
                ByteBuffer b = ByteBuffer.allocate(KeyFile.SIZE);
                while (b.hasRemaining() && in.read(b) >= 0) stop.check();
                vaults.add(KeyFile.read(b.array()).vault);
            } catch (SourceException e) {
                if (e.kind != Kind.NOT_FOUND && e.kind != Kind.DAMAGED && e.kind != Kind.UNSUPPORTED) throw e;
            }
        }
        return vaults;
    }
}
