package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Brings what was begun and not finished to a state in which nothing is half done: after a failure, a stop or a crash. */
abstract class Repair extends Desk {
    private static final int BUFFER = 256 << 10;

    final ThreadLocal<byte[]> buffers = ThreadLocal.withInitial(() -> new byte[BUFFER]);
    /** Folders that were looked through for unfinished files. */
    private final Set<String> swept = ConcurrentHashMap.newKeySet();
    /** The folders that were picked and whose files go into a private place one by one, each after the number of its source. */
    private final Set<String> vanishing = ConcurrentHashMap.newKeySet();
    private Set<String> picked;

    Repair(Job job, Access access, Ground ground, History history, Ops ops) {
        super(job, access, ground, history, ops);
    }

    /**
     * Everything that was begun. With "undo", a move to another place that is between its two halves goes back to its
     * original. One item that can't be dealt with doesn't keep the others from it.
     */
    void clean(boolean undo) throws IOException {
        halt = new Halt();
        IOException first = null;
        for (History.Open o : history.unfinished()) {
            try {
                settle(o);
                if (undo && !history.done(o.entry)) back(o);
            } catch (IOException e) {
                if (first == null) first = e;
            } catch (RuntimeException e) {
                if (first == null) first = new IOException(e.toString(), e);
            }
        }
        for (History.Folder f : history.folders()) {
            // It is in the log before it is made, and a stop can come between the two.
            if (f.created && stat(access.get(f.source), f.path) == null) log(new Record(Record.Type.VOID, f.entry));
        }
        for (Record r : history.tries()) {
            FileSource s = access.get(r.b);
            if (stat(s, r.to) != null) delete(s, r.to);
        }
        if (first != null) throw first;
    }

    /** All of the item's step has happened afterwards, or nothing. A move to another place can also be between its halves. */
    void settle(History.Open o) throws IOException {
        if (o.blank()) return;
        if (o.wrote) {
            if (o.deleting && stat(access.get(o.a), o.original) == null) log(new Record(Record.Type.GONE, o.entry).last());
            return;
        }
        FileSource b = access.get(o.b);
        if (o.deleting) {
            // A copy that is taken back.
            boolean gone = stat(b, o.copy) == null;
            Record r = new Record(gone ? Record.Type.UNCOPIED : Record.Type.VOID, o.entry).from(o.a, o.original).to(o.b, o.copy).code(o.code);
            log(gone ? r.last() : r);
            return;
        }
        if (o.copy != null) {
            String folder = FilePath.parent(o.copy);
            boolean there = copied(o, b);
            if (o.part != null && stat(b, o.part) != null) delete(b, o.part);
            if (swept.add(o.b + folder) || o.lost) sweep(b, folder, o.lost ? o.began : Long.MAX_VALUE);
            if (there) return;
        } else if (o.from != null ? o.to == null ? given(o) : moved(o, b) : o.to != null && restored(o, b)) {
            return;
        }
        putBack(o);
        log(new Record(Record.Type.VOID, o.entry));
    }

    /** Whether the item is in the trash of the place itself. */
    private boolean given(History.Open o) throws IOException {
        if (stat(access.get(o.a), o.from) != null) return false;
        if (o.twin == null) lostNote(o.a, o.from);
        log(new Record(Record.Type.TRASHED, o.entry).from(o.a, o.from).to(o.b, o.twin).code(o.code).last());
        return true;
    }

    /** Whether it is back from there. */
    private boolean restored(History.Open o, FileSource s) throws IOException {
        if (stat(s, o.to) == null) return false;
        log(new Record(Record.Type.RESTORED, o.entry).from(o.a, o.twin).to(o.b, o.to).text(o.note).code(o.code).last());
        return true;
    }

    /** Returns whether the copy is complete and has its name. Otherwise nothing of it is left. */
    private boolean copied(History.Open o, FileSource b) throws IOException {
        FileSource a = access.get(o.a);
        FileItem made = stat(b, o.copy), original = o.original == null ? null : stat(a, o.original);
        if (o.target == null) return made != null && named(o, a, original, b, made);
        FileItem there = o.from == null ? null : stat(b, o.target);
        if (made == null) return there != null && named(o, a, original, b, there);
        if (there != null && !there.folder && there.size == 0 && !o.refused) delete(b, there.path); // It only kept the name.
        if (original != null || o.wanted < 0 || made.size != o.wanted) {
            delete(b, o.copy);
            return false;
        }
        // The original went away by itself, and this is a complete copy of it.
        String to = o.target;
        for (int n = 1; stat(b, to) != null; n++) to = FilePath.join(FilePath.parent(to), Names.numbered(FilePath.name(o.target), n, false));
        move(b, o.copy, to);
        wrote(o, to, null);
        return true;
    }

    /** Whether the file that now has the free name is the copy, and not one of somebody else who was faster. */
    private boolean named(History.Open o, FileSource a, FileItem original, FileSource b, FileItem there) throws IOException {
        if (there.folder) return false;
        if (original == null ? o.wanted >= 0 && there.size == o.wanted : equal(a, original, b, there)) {
            wrote(o, there.path, original);
            return true;
        }
        // When a file gets its name, an empty one takes its place for a moment.
        if (there.size == 0 && (original == null || original.size != 0) && !o.refused) delete(b, there.path);
        return false;
    }

    private void wrote(History.Open o, String path, FileItem original) throws IOException {
        FileSource b = access.get(o.b);
        if (original != null && original.modified != stat(b, path).modified) keepTime(b, path, original.modified);
        FileItem made = stat(b, path);
        Record r = new Record(Record.Type.WROTE, o.entry).from(o.a, o.original).to(o.b, path)
                .times(made.size, made.modified, original == null ? -1 : original.modified).code(o.code);
        log(o.carry ? r : r.last());
    }

    /** Returns whether the item is at its new place. Otherwise it is at its old one. */
    private boolean moved(History.Open o, FileSource b) throws IOException {
        FileSource a = access.get(o.a);
        FileItem from = stat(a, o.from), to = stat(b, o.to);
        if (to == null) return false;
        boolean there = from == null;
        if (there && !to.folder && !to.link && to.size == 0 && o.wanted > 0) {
            if (!o.refused) delete(b, o.to); // It only kept the name, and somebody else has taken the original away.
            return false;
        }
        if (o.from.equalsIgnoreCase(o.to)) {
            boolean has = Ground.hasExactly(b, o.to, halt), had = Ground.hasExactly(a, o.from, halt);
            there |= has && !had;
            // Two names here are two files, so the new one only kept the name.
            if (has && had && !o.refused && hollow(b, to)) delete(b, o.to);
        } else if (from != null && !o.refused && hollow(b, to) && (!hollow(a, from) || !ground.one(a, FilePath.parent(o.from), b, FilePath.parent(o.to), halt))) {
            delete(b, o.to); // It only kept the name.
        }
        if (there) log(new Record(Record.Type.MOVED, o.entry).from(o.a, o.from).to(o.b, o.to).last());
        return there;
    }

    /** An empty file or folder: what a rename leaves for a moment to keep a name for itself. */
    private boolean hollow(FileSource s, FileItem i) throws IOException {
        return i.folder ? Trash.empty(s, i.path, halt) : !i.link && i.size == 0;
    }

    /** What made way for an item comes back from the trash. If its place is taken, it stays there, where the user can find it. */
    void putBack(History.Open o) throws IOException {
        if (o.old == null) return;
        FileSource b = access.get(o.b);
        if (o.bin == null) {
            if (stat(b, o.old) != null) return;
            if (o.note == null) lostNote(o.b, o.old);
            else Reach.restore(b, o.note, halt);
            return;
        }
        FileItem old = stat(b, o.bin), there = stat(b, o.old);
        if (old == null) return;
        if (there != null && hollow(b, old)) {
            delete(b, o.bin); // It never left.
        } else {
            if (there != null && !o.refused && hollow(b, there)) {
                delete(b, o.old);
                there = null;
            }
            if (there == null) move(b, o.bin, o.old);
        }
        tidy(b, o.bin);
    }

    /**
     * Takes back a complete copy whose original is still there, for a move that doesn't come to its end. Without the
     * original, the copy is the file, and stays.
     */
    void back(History.Open o) throws IOException {
        if (!o.wrote) return;
        FileSource a = access.get(o.a), b = access.get(o.b);
        FileItem original = stat(a, o.original);
        if (original == null) log(new Record(Record.Type.GONE, o.entry).last());
        else discard(o);
    }

    /** Deletes a copy whose original is there. If somebody has changed it since, it isn't ours any more and stays. */
    void discard(History.Open o) throws IOException {
        FileSource a = access.get(o.a), b = access.get(o.b);
        FileItem made = stat(b, o.copy);
        if (written(made, o)) {
            FileItem original = stat(a, o.original);
            if (original != null && unchanged(original, o) && (!o.broken || same(a, original, b, made))) delete(b, o.copy);
            else outdated(o.b, o.copy);
        }
        putBack(o);
        log(new Record(Record.Type.VOID, o.entry));
    }

    /**
     * Something else has the name of its original now, so this copy may be all that is left of it. It goes to the trash, or
     * stays where there is none.
     */
    abstract void outdated(int source, String copy) throws IOException;

    /** Whether the original is still what was copied, or gone by itself. */
    static boolean unchanged(FileItem now, History.Open o) {
        return now == null || (now.size < 0 || now.size == o.size) && now.modified == o.before;
    }

    /** Whether the copy is there, and as it was when it was complete. */
    static boolean written(FileItem made, History.Open o) {
        return made != null && !made.folder && (made.size < 0 || made.size == o.size) && made.modified == o.modified;
    }

    /** What goes into a private place leaves no trace behind, and only that place knows how. */
    static boolean vanishes(FileSource a, FileSource b) {
        return Ground.secret(b) && !Ground.secret(a);
    }

    /** Deletes the original of a copy that was checked. Returns what its place calls it in its own trash, if it says so. */
    String remove(int source, FileItem original, FileSource b) throws IOException {
        FileSource a = access.get(source);
        if (vanishes(a, b)) {
            try (Halt.Call call = halt.call()) {
                ops.remover().remove(a, original, call);
            }
            vanished(source, original.path);
        } else if (Ground.keeps(a)) {
            return giveOriginal(source, original.path);
        } else {
            delete(a, original.path);
        }
        return null;
    }

    /** It is private now, so nothing outside may know of it any more. The news is about what was picked, not about each file in it. */
    void vanished(int source, String path) throws IOException {
        FileSource a = access.get(source);
        if (Ground.keeps(a) && ground.leftovers(a, path)) tell(Problem.Why.STILL_IN_TRASH, source, null, source, null, null);
        String from = picked(source, path);
        if (from.equals(path) || vanishing.add(source + from)) ops.vanished(job, a, from);
    }

    /** Once more when the work is over, because somebody may have looked at a folder while its files went. */
    void vanished() {
        for (String s : vanishing) {
            int path = s.indexOf('/');
            try {
                ops.vanished(job, access.get(Integer.parseInt(s.substring(0, path))), s.substring(path));
            } catch (IOException e) {
                // Its place is closed for good, and so nobody shows anything of it.
            }
        }
        vanishing.clear();
    }

    private synchronized String picked(int source, String path) {
        if (picked == null) {
            picked = new HashSet<>();
            for (Order.Item i : job.order.items) if (i.from != null) picked.add(i.a + i.from);
        }
        for (String p = path; p != null; p = FilePath.parent(p)) if (picked.contains(source + p)) return p;
        return path;
    }

    /** After something left a trash: the folder that only held it goes as well. Nothing depends on that. */
    void tidy(FileSource s, String path) throws IOException {
        if (!Trash.holds(path) || history.damaged(access.number(s))) return;
        try {
            Trash.tidy(s, FilePath.parent(path), halt);
        } catch (IOException e) {
            halt.rest();
        }
    }

    /** What was prepared in a trash before a crash and never used, or emptied and not yet removed. */
    void unused() throws IOException {
        Set<String> seen = new HashSet<>();
        for (Order.Item i : job.order.items) {
            if (i.from != null) unused(i.a, i.from, seen);
            if (i.to != null) unused(i.b, i.to, seen);
        }
    }

    private void unused(int source, String path, Set<String> seen) throws IOException {
        FileSource s = access.get(source);
        if (Ground.keeps(s) || history.damaged(source)) return;
        String volume = s.volume(path);
        for (long maker : new long[] {job.id, job.order.undoes, Trash.maker(path)}) {
            if (maker > 0 && seen.add(source + volume + "\n" + maker)) Trash.sweep(s, volume, maker, halt);
        }
    }

    /** Places that can't keep times are still good enough for the files. */
    void keepTime(FileSource s, String path, long modified) throws IOException {
        if (modified < 0 || !s.can().contains(Can.SET_TIME)) return;
        try {
            Reach.setTime(s, path, modified, halt);
        } catch (IOException x) {
            halt.rest();
            IOException e = access.judge(x, s, halt);
            if (Problem.blocks(Problem.why(e))) throw e;
        }
    }

    void sweep(FileSource s, String folder) throws IOException {
        sweep(s, folder, Long.MAX_VALUE);
    }

    /**
     * Unfinished files from before this moment belong to nobody any more. On the device, those are the ones from before the
     * app's start. Another device may be writing to a server at this moment, so there they have to be a day old.
     */
    long abandoned(FileSource s) {
        return s.can().contains(Can.FAR) ? System.currentTimeMillis() - DAY : ops.started;
    }

    /**
     * Deletes unfinished files that nobody writes to any more and that the log doesn't know. From "since" on, when a place
     * went away while a file was made, it is an empty one that no job writes to.
     */
    private void sweep(FileSource s, String folder, long since) throws IOException {
        long old = abandoned(s), ours = s.can().contains(Can.FAR) || ops.writes(s, folder) ? Long.MAX_VALUE : since;
        List<FileItem> dead = new ArrayList<>();
        try (Halt.Call call = halt.call()) {
            if (s.stat(folder, call) == null) return;
            s.list(folder, i -> {
                if (!FileSink.isPart(i.name) || i.modified < 0) return;
                if (i.modified < old || i.modified >= ours && i.size == 0) dead.add(i);
            }, call);
        }
        for (FileItem i : dead) if (!i.folder || Trash.empty(s, i.path, halt)) delete(s, i.path);
    }

    static MessageDigest sha() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    interface Count {
        void bytes(int n);
    }

    byte[] sum(FileSource s, String path, Count count) throws IOException {
        MessageDigest sum = sha();
        byte[] buffer = buffers.get();
        ByteBuffer to = ByteBuffer.wrap(buffer);
        try (Halt.Call call = halt.call(); Reading in = read(s, path, call)) {
            while (true) {
                halt.rest();
                to.clear();
                int n = in.read(to);
                if (n < 0) return sum.digest();
                sum.update(buffer, 0, n);
                count.bytes(n);
            }
        }
    }

    /** Whether two files have the same content for sure. What can't be read hasn't. For big ones, the progress shows how far that is. */
    boolean same(FileSource a, FileItem x, FileSource b, FileItem y) throws IOException {
        boolean big = y.size > ops.options.compared;
        if (big) {
            progress.counted(0, 0, 2 * y.size);
            progress.checking(true);
        }
        try {
            return big ? equal(a, x, b, y, progress::check) : equal(a, x, b, y);
        } catch (IOException e) {
            halt.rest();
            IOException why = access.judge(e, null, halt);
            if (Problem.blocks(Problem.why(why))) throw why;
            return false;
        }
    }

    boolean equal(FileSource a, FileItem x, FileSource b, FileItem y) throws IOException {
        return equal(a, x, b, y, n -> { });
    }

    private boolean equal(FileSource a, FileItem x, FileSource b, FileItem y, Count count) throws IOException {
        if (x.folder || !x.link && x.size >= 0 && y.size >= 0 && x.size != y.size) return false;
        return Arrays.equals(sum(a, x.path, count), sum(b, y.path, count));
    }
}
