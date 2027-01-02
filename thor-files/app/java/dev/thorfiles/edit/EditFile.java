package dev.thorfiles.edit;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

/**
 * A text file that is open in the editor: its text, the draft that keeps what isn't saved, and the way back into the
 * file. Opening, restoring and {@link Saving#run} take time and belong on a thread of their own. All else belongs on
 * the thread that shows the text.
 */
public final class EditFile {
    /** Up to this size a file stays in memory. A larger one is copied into an encrypted file of the app. */
    static final int SMALL = 4 << 20;
    public static final long LARGEST = 512L << 20;
    private static final long SPARE = 64L << 20;

    public static final class NotText extends IOException {
        NotText() {
            super("not a text file");
        }
    }

    public static final class TooLarge extends IOException {
        /** There would be enough space on the device for it, but it's larger than the editor takes. */
        public final boolean always;

        TooLarge(boolean always) {
            super(always ? "too large for the editor" : "not enough free space to open it");
            this.always = always;
        }
    }

    /** What happened to the file since it was opened or saved last. */
    public enum Now { SAME, CHANGED, GONE }

    private volatile FileSource source;
    public final TextDoc doc;
    public final Load.Result loaded;
    /** It came back from a draft. */
    public final boolean restored;
    private final Draft draft;
    private volatile Draft.About about;

    private EditFile(FileSource source, TextDoc doc, Load.Result loaded, Draft draft, boolean restored) {
        this.source = source;
        this.doc = doc;
        this.loaded = loaded;
        this.draft = draft;
        this.restored = restored;
        about = draft.about();
    }

    public FileSource source() {
        return source;
    }

    public String path() {
        return about.path;
    }

    public String name() {
        return about.name;
    }

    /** The size of the file when it was opened or saved last, or -1. */
    public long size() {
        return about.size;
    }

    /** The file has another path now, and that is where it is saved. */
    public void moved(Spot to) {
        draft.moved(to);
        source = to.source;
        about = draft.about();
    }

    // ---------- opening ----------

    /** Opens a file. as: the encoding that the user picked, or null to find it out. */
    public static EditFile open(FileSource source, String path, File drafts, Draft.Keys keys, Encoding as, Encoding.Guess guess,
            Load.Progress progress, Stop stop) throws IOException {
        // Its size and time are taken first. If it changes while it's being read, that shows before it is saved.
        FileItem item = source.stat(path, stop);
        if (item == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "This file isn't there any more.");
        Draft draft = null;
        try (SeekableByteChannel in = source.open(path, stop)) {
            long size = Math.max(0, in.size());
            Load.Result r;
            if (size <= SMALL) {
                Bytes bytes = small(in, (int) size, stop);
                draft = Draft.inMemory(drafts, keys, bytes);
                r = as != null ? Load.as(bytes, as, false, progress, stop) : Load.load(bytes, guess, progress, stop);
            } else {
                if (size > LARGEST) throw new TooLarge(true);
                if (size + SPARE > space(drafts)) throw new TooLarge(false);
                draft = Draft.onDisk(drafts, keys);
                Sealed copy = draft.sealed();
                r = as != null ? copied(copy, in, size, as, progress, stop)
                        : Load.load(copy, feed(copy, in, size), size, guess, progress, stop);
                copy.finish();
            }
            if (r == null) throw new NotText();
            TextDoc doc = new TextDoc(r.text, r.encoding, r.end);
            draft.follow(doc, r, new Draft.About(new Spot(source, path), item.name, item.size, item.modified));
            EditFile f = new EditFile(source, doc, r, draft, false);
            draft = null;
            return f;
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            if (draft != null) draft.delete();
        }
    }

    private static long space(File folder) {
        File f = folder;
        while (f != null && !f.exists()) f = f.getParentFile();
        return f == null ? 0 : f.getUsableSpace();
    }

    /** Some files of the system say that they are empty although they aren't, so those are read up to their end. */
    private static Bytes small(SeekableByteChannel in, int size, Stop stop) throws IOException {
        byte[] b = new byte[size > 0 ? size : 8192];
        int n = 0;
        while (true) {
            if (n == b.length) {
                if (size > 0) break;
                if (n >= SMALL) throw new TooLarge(true);
                b = Arrays.copyOf(b, n * 2);
            }
            int k = in.read(ByteBuffer.wrap(b, n, Math.min(1 << 16, b.length - n)));
            if (k < 0) break;
            n += k;
            stop.check();
        }
        return new Bytes.InMemory(b, n);
    }

    private static Load.Feed feed(Sealed copy, SeekableByteChannel in, long size) {
        long[] left = {size};
        return into -> {
            if (left[0] == 0) return -1;
            int n = in.read(ByteBuffer.wrap(into, 0, (int) Math.min(into.length, left[0])));
            if (n < 0) throw new SourceException(SourceException.Kind.DAMAGED, "The file got shorter while it was read.");
            copy.add(into, 0, n);
            left[0] -= n;
            return n;
        };
    }

    private static Load.Result copied(Sealed copy, SeekableByteChannel in, long size, Encoding as, Load.Progress progress, Stop stop) throws IOException {
        Load.Feed feed = feed(copy, in, size);
        byte[] b = new byte[1 << 18];
        long done = 0;
        for (int n = feed.next(b); n >= 0; n = feed.next(b)) {
            stop.check();
            done += n;
            if (progress != null) progress.at(done / 2, size, null);
        }
        return Load.as(copy, as, false, progress, stop);
    }

    // ---------- drafts from before ----------

    /** The id of what is kept of it on the disk, see {@link Left#id}; null if nothing is kept there. */
    public String draft() {
        return draft.folder == null ? null : draft.folder.getName();
    }

    /** Unsaved text that an earlier run of the app left. */
    public static final class Left {
        final File folder;
        private final Draft.Keys keys;
        public final String source, path, name;
        /** When the last change was written. */
        public final long changed;
        /** It is from a private place. Neither its name nor its text may show while that is locked. */
        public final boolean hidden;
        private final long size, modified;

        private Left(File folder, Draft.Keys keys, Draft.Look look) {
            this.folder = folder;
            this.keys = keys;
            source = look.about.source;
            path = look.about.path;
            name = look.about.name;
            hidden = look.about.hidden;
            size = look.about.size;
            modified = look.about.modified;
            changed = look.changed;
        }

        public String id() {
            return folder.getName();
        }

        public void discard() {
            Draft.discard(folder, keys);
        }

        /** Its file has another path now. */
        public void moved(Spot to) throws IOException {
            Draft.moved(folder, keys, to);
        }

        /** Its file went to a private place. Until {@link #moved} says where that is, nothing of it may show. */
        public void hide() throws IOException {
            Draft.moved(folder, keys, null);
        }

        /** Whether this can be its file in another place. Some storages only keep every second second. */
        public boolean isOf(FileItem file) {
            return file.name.equals(name) && file.size == size && size >= 0 && modified >= 0 && Math.abs(file.modified - modified) <= 2000;
        }
    }

    /** Finds the drafts with unsaved text, newest first, and clears away those that have none. */
    public static List<Left> left(File drafts, Draft.Keys keys) {
        List<Left> out = new ArrayList<>();
        synchronized (Draft.LEFT) {
            Set<File> all = new HashSet<>();
            for (String name : keys.drafts()) all.add(new File(drafts, name));
            File[] folders = drafts.listFiles(File::isDirectory);
            if (folders != null) for (File f : folders) if (!all.contains(f)) Draft.discard(f, keys);
            for (File f : all) {
                if (Draft.isOpen(f)) continue;
                try {
                    Draft.Look look = Draft.peek(f, keys);
                    if (look != null && look.unsaved) out.add(new Left(f, keys, look));
                    else Draft.discard(f, keys);
                } catch (IOException e) {
                    // It can't be read now, which may be different next time. So it stays.
                }
            }
        }
        out.sort((a, b) -> Long.compare(b.changed, a.changed));
        return out;
    }

    /**
     * Brings the unsaved text back, with the steps to undo. Null if every step was undone already, so that the file
     * itself is what to open. Without a source, which means that the file can't be reached, the text comes back anyway.
     */
    public static EditFile restore(FileSource source, Left left, Stop stop) throws IOException {
        Draft draft = Draft.reopen(left.folder, left.keys);
        boolean fine = false;
        try {
            TextDoc doc = draft.restore(stop);
            if (source != null && !doc.unsaved()) {
                draft.delete();
                fine = true;
                return null;
            }
            EditFile f = new EditFile(source, doc, draft.loaded(), draft, true);
            fine = true;
            return f;
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            if (!fine) draft.leave();
        }
    }

    /** Writes down all that isn't saved. Call it before Android may end the app. */
    public void keep() {
        draft.flush();
    }

    /** Why unsaved text can't be kept right now, such as a full storage; null if all is well. */
    public IOException problem() {
        return draft.problem();
    }

    public void onProblem(Runnable r) {
        draft.onProblem(r);
    }

    /** Closes the file. keep: what isn't saved stays as a draft and comes back later. */
    public void close(boolean keep) {
        if (keep && doc.unsaved()) draft.close();
        else draft.delete();
    }

    // ---------- saving ----------

    /** Looks whether somebody else changed the file. */
    public Now now(Stop stop) throws IOException {
        FileItem item = source.stat(about.path, stop);
        if (item == null) return Now.GONE;
        boolean same = (about.size < 0 || item.size == about.size) && (about.modified < 0 || item.modified == about.modified);
        return same ? Now.SAME : Now.CHANGED;
    }

    /** The text as it is now, ready to be saved on another thread while the user types on. */
    public Saving saving() {
        doc.split();
        return new Saving();
    }

    public final class Saving {
        private final Rope text = doc.text();
        private final Encoding encoding = doc.encoding();
        private final int number = draft.now();
        private Draft.About written;
        private FileSource target;

        private Saving() {
        }

        /** Writes the file it came from. The old one stays until the new one is whole. */
        public void run(Stop stop) throws IOException {
            run(source, about.path, about.name, true, stop);
        }

        /** Writes another file. Throws {@link Save.Unknown} before it writes anything if a character doesn't fit in. */
        public void run(FileSource to, String path, String name, boolean replace, Stop stop) throws IOException {
            try {
                long size = Save.size(text, encoding, stop);
                try (FileSink sink = to.write(path, size, replace, stop)) {
                    OutputStream out = new BufferedOutputStream(sink, 1 << 16);
                    Save.write(text, encoding, out, stop);
                    out.flush();
                    sink.commit();
                }
                FileItem item = to.stat(path, stop);
                if (item == null || item.size >= 0 && item.size != size) {
                    throw new SourceException(SourceException.Kind.DAMAGED, "The saved file doesn't have the size that was written.");
                }
                target = to;
                written = new Draft.About(new Spot(to, path), name, item.size, item.modified);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }

        /** Tells the document that it is saved. After saving under another name, the editor goes on with that file. */
        public void done() {
            if (written == null) throw new IllegalStateException("not written");
            source = target;
            about = written;
            doc.markSaved(text, encoding);
            draft.saved(written, number);
        }

        public long size() {
            return written.size;
        }
    }
}
