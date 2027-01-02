package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Space;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Does one step of a plan. The rules that keep every file safe:
 *
 * <ul>
 * <li>Each step is in the log before it happens, so after a crash {@link Repair} knows where to look.
 * <li>A file gets its name only when it is complete, and nothing is ever written over: what is in the way goes to the
 *     trash first. Only where there is no trash, and the user said so, the place itself replaces the old file.
 * <li>An original is deleted only after its copy was compared with it, and if neither has changed since.
 * <li>What nobody expected at a target, because it came after the plan was made, is kept. The new file gets a number.
 * </ul>
 */
class Steps extends Repair {
    private final Map<String, Trash.Bundle> bundles = new HashMap<>();
    private final Map<Integer, Long> biggest = new HashMap<>();
    /** The names that the step on this thread is about to use, each after its source. */
    private final ThreadLocal<Set<String>> mine = ThreadLocal.withInitial(HashSet::new);
    /** What the progress already has of the file that a thread is working on: bytes sent, and bytes compared. */
    private final ThreadLocal<long[]> counted = ThreadLocal.withInitial(() -> new long[2]);

    Steps(Job job, Access access, Ground ground, History history, Ops ops) {
        super(job, access, ground, history, ops);
    }

    void step(int i, Entry e, OpenFolder up) throws IOException {
        progress.begin(e.from == null ? e.to : e.from, e.copies() ? e.size : 0);
        // A copy can be taken back while nobody can look at its original. Everything else needs both of its places.
        if (e.to != null) access.needs(e.b, true);
        if (e.from != null && (e.act != Entry.Act.UNCOPY || e.code != Record.ITEM)) access.needs(e.a, true);
        switch (e.act) {
            case COPY: copy(i, e, up, false); break;
            case CARRY: case BRING: copy(i, e, up, true); break;
            case GIVE: give(i, e, up); break;
            case SAME: same(i, e); break;
            case MOVE: move(i, e, up); break;
            case TRASH: trash(i, e); break;
            case DROP: drop(i, e); break;
            case DELETE: delete(i, e, up); break;
            case UNCOPY: uncopy(i, e); break;
            case RESTORE: restore(i, e); break;
            case MAKE: make(i, e); break;
            case EMPTY: empty(i, e); break;
            case UNMAKE: unmake(i, e); break;
            case TIME:
                if (!history.restored(e.b, e.to)) keepTime(access.get(e.b), e.to, e.modified);
                pass(i);
                break;
            default: throw new IllegalStateException(e.act.name());
        }
    }

    // Progress

    /** The item is done, whether it worked or not. */
    void count(Entry e) {
        count(e, 1);
    }

    private void count(Entry e, int items) {
        long[] n = counted.get();
        progress.done(items, e.bytes() - n[0], e.checked() - n[1]);
        n[0] = n[1] = 0;
    }

    /** The file is done again from its start. */
    private void uncount() {
        long[] n = counted.get();
        progress.take(n[0], n[1]);
        n[0] = n[1] = 0;
    }

    private void sent(long n) {
        progress.add(n);
        counted.get()[0] += n;
    }

    private void compared(long n) {
        progress.check(n);
        counted.get()[1] += n;
    }

    // Folders

    /** Makes the folder that the contents of "from" go into. Null if all of it stays away, by choice. */
    OpenFolder open(int i, Entry e, OpenFolder up) throws IOException {
        if (e.to == null) return new OpenFolder(up, i, e, null, false);
        FileSource b = access.get(e.b);
        History.Folder known = history.folder(i);
        if (known != null) {
            if (stat(b, known.path) == null) makeFolder(b, known.path);
            return new OpenFolder(up, i, e, known.path, known.created);
        }
        String name = FilePath.name(e.to), parent = up == null ? FilePath.parent(e.to) : up.path;
        for (int tries = 1; ; tries++) {
            String to = FilePath.join(parent, name);
            FileItem there = null;
            if (itself(e, to)) {
                to = free(e.b, to, true);
            } else if ((there = stat(b, to)) != null) {
                Choice c = e.there ? history.choice(i, e) : null;
                if (c == null) c = Choice.MERGE;
                // A server can have "Saves" and "saves" side by side, which a card takes for one. They stay two.
                if (c == Choice.MERGE && (!there.folder || up != null && up.names.contains(fold(to)))) c = Choice.KEEP_BOTH;
                if (c == Choice.SKIP) {
                    skip(i);
                    return null;
                }
                if (c == Choice.REPLACE && !makeWay(i, e, up, to)) {
                    oneFile(i, e, to);
                    return null;
                }
                if (c != Choice.MERGE) {
                    if (c != Choice.REPLACE) to = free(e.b, to, true);
                    there = null;
                }
            }
            History.Open way = history.open(i);
            log(record(Record.Type.MADE, i, up).from(e.a, e.from).to(e.b, to).times(-1, e.modified, -1).code(there == null ? 1 : 0));
            if (there == null) {
                try {
                    makeFolder(b, to);
                } catch (IOException x) {
                    Problem.Why why = Problem.why(x);
                    // If it was still made, the next try finds it in the log and takes it as its own.
                    if (Problem.unknown(x)) throw x;
                    untake(e.b, to);
                    putBack(way);
                    log(new Record(Record.Type.VOID, i));
                    String safe = Names.safe(name);
                    if (why == Problem.Why.BAD_NAME && !safe.equals(name)) {
                        name = safe;
                        note(Problem.Why.NEW_NAME, e, FilePath.join(parent, safe));
                        continue;
                    }
                    if (why == Problem.Why.EXISTS && tries < 5) continue;
                    throw x;
                }
                ops.changed(b, parent);
            }
            if (up != null) up.names.add(fold(to));
            return new OpenFolder(up, i, e, to, there == null);
        }
    }

    /** Everything in the folder is done. */
    void leave(OpenFolder f) throws IOException {
        Entry e = f.e;
        FileSource a = access.get(e.a);
        if (e.remove && stat(a, e.from) != null) {
            if (e.to != null) sweep(a, e.from);
            if (!Trash.empty(a, e.from, halt)) {
                if (!f.kept()) note(Problem.Why.NOT_EMPTY, e, f.path);
            } else if (e.to != null && stays(e.a)) {
                f.keep();
            } else {
                log(record(Record.Type.REMOVED, f.end, f.up).from(e.a, e.from).times(-1, e.modified, -1).code(e.to == null ? 0 : 1));
                delete(a, e.from);
                ops.changed(a, FilePath.parent(e.from));
                if (e.to == null) ops.gone(a, e.from);
                else ops.moved(a, e.from, access.get(e.b), f.path);
            }
            if (e.root) tidy(a, e.from);
        }
        if (f.created && e.modified >= 0) keepTime(access.get(e.b), f.path, e.modified);
        log(new Record(Record.Type.CLOSED, f.end).code(f.entry).times(f.kept() ? 1 : -1, -1, -1).last());
    }

    /** An undo or a restore can go to a folder that was deleted in the meantime. */
    private void parents(int source, String folder) throws IOException {
        FileSource s = access.get(source);
        if (stat(s, folder) == null) Trash.ensure(s, folder, halt);
    }

    // Where something goes

    /** The path that an item gets, and what has to make way for it. */
    private static final class Target {
        final String path;
        /** Something is there and gets replaced: after it went to the trash, or for good. */
        boolean replace, forever;
        /** What is replaced, as it was when that was decided. */
        FileItem old;

        Target(String path) {
            this.path = path;
        }

        boolean swap() {
            return replace && !forever;
        }
    }

    /** Null: this one is left out, by choice. */
    private Target target(int i, Entry e, OpenFolder up, FileItem from, String name) throws IOException {
        FileSource b = access.get(e.b);
        String to = FilePath.join(up == null ? FilePath.parent(e.to) : up.path, name);
        if (up == null) parents(e.b, FilePath.parent(to));
        if (itself(e, to)) return new Target(free(e.b, to, from.folder));
        while (!take(e.b, to)) {
            // Another thread of this job: what it makes is looked at like anything else. Another job can take long, and may
            // itself wait for its turn.
            if (ops.names.get(name(e.b, to)) == job) {
                halt.rest();
                halt.sleep(10);
                continue;
            }
            if (job.order.fixed == Choice.SKIP) return null;
            Target t = new Target(free(e.b, to, from.folder));
            if (job.order.fixed != Choice.KEEP_BOTH) note(Problem.Why.KEPT_BOTH, e, t.path);
            return t;
        }
        FileItem there = stat(b, to);
        if (there == null) return new Target(to);
        if (e.act == Entry.Act.MOVE && e.from.equalsIgnoreCase(to) && !Ground.hasExactly(b, to, halt)) return new Target(to);
        boolean known = name.equals(FilePath.name(e.to)) && e.there && there.folder == e.thereFolder && there.size == e.thereSize
                && asListed(b, there.modified, e.thereModified);
        Choice c = job.quiet() ? job.order.fixed : known ? history.choice(i, e) : null;
        if (c != null) c = History.settle(c, from.size, from.modified, there.size, there.modified);
        if (c == Choice.SKIP) return null;
        if (c == Choice.REPLACE) {
            Target t = new Target(to);
            t.replace = true;
            t.old = there;
            t.forever = !ground.trash(b, FilePath.parent(to), halt);
            if (!t.forever || !there.folder && history.forever(i, e)) return t;
            c = null; // The question spoke of the trash.
        }
        untake(e.b, to);
        Target t = new Target(free(e.b, to, from.folder));
        if (c == null) note(Problem.Why.KEPT_BOTH, e, t.path);
        return t;
    }

    /** A copy onto itself is a second copy beside it. What is in a copied folder already has another path. */
    private static boolean itself(Entry e, String to) {
        return e.a == e.b && to.equals(e.from);
    }

    /** The first name with a number that nobody has, and that no other thread is about to use. */
    private String free(int source, String path, boolean folder) throws IOException {
        FileSource s = access.get(source);
        for (int n = 1; ; n++) {
            String p = FilePath.join(FilePath.parent(path), Names.numbered(FilePath.name(path), n, folder));
            if (!take(source, p)) continue;
            try {
                if (stat(s, p) == null) return p;
            } catch (IOException x) {
                untake(source, p);
                throw x;
            }
        }
    }

    /** Keeps a name for this step, which runs on this thread. False: another file is about to get it. */
    private boolean take(int source, String path) throws IOException {
        String name = name(source, path);
        if (mine.get().contains(name)) return true;
        return ops.names.putIfAbsent(name, job) == null && mine.get().add(name);
    }

    private String name(int source, String path) throws IOException {
        return access.get(source).id() + "\n" + fold(path);
    }

    private void untake(int source, String path) throws IOException {
        String name = name(source, path);
        if (mine.get().remove(name)) ops.names.remove(name);
    }

    /** The step is over. What it made has its name now. */
    void untake() {
        ops.names.keySet().removeAll(mine.get());
        mine.get().clear();
    }

    private String bin(FileSource s, String path) throws IOException {
        String volume = s.volume(path);
        Trash.Bundle b;
        synchronized (bundles) {
            b = bundles.computeIfAbsent(s.id() + "\n" + volume, k -> new Trash.Bundle(s, volume, job.id, halt));
        }
        return b.place(path);
    }

    @Override
    void outdated(int source, String copy) throws IOException {
        FileSource s = access.get(source);
        if (!ground.trash(s, FilePath.parent(copy), halt)) return;
        if (Ground.keeps(s)) giveAway(source, copy, false);
        else move(s, copy, bin(s, copy));
        tell(Problem.Why.NOT_SAME, source, copy, source, null, null);
        ops.changed(s, FilePath.parent(copy));
    }

    /** The folder that held it in the trash may be gone with it. */
    @Override
    void putBack(History.Open o) throws IOException {
        String bin = o.bin;
        super.putBack(o);
        if (bin == null) return;
        synchronized (bundles) {
            for (Trash.Bundle b : bundles.values()) b.forget(FilePath.parent(bin));
        }
    }

    /** Puts what is at the target into the trash. Returns false if that was the very item that is to come, which then is back. */
    private boolean makeWay(int i, Entry e, OpenFolder up, String old) throws IOException {
        FileSource b = access.get(e.b);
        if (Ground.keeps(b)) {
            log(record(Record.Type.WILL_TRASH, i, up).from(e.b, old).code(Record.OLD));
            log(record(Record.Type.TRASHED, i, up).from(e.b, old).text(giveAway(e.b, old, e.thereFolder)).code(Record.OLD));
        } else {
            String bin = bin(b, old);
            log(record(Record.Type.WILL_MOVE, i, up).from(e.b, old).to(e.b, bin).code(Record.OLD));
            try {
                move(b, old, bin);
            } catch (IOException x) {
                halt.rest();
                if (stat(b, old) != null) throw x;
                return true; // It went away by itself.
            }
            log(record(Record.Type.MOVED, i, up).from(e.b, old).to(e.b, bin).code(Record.OLD));
        }
        if (stat(access.get(e.a), e.from) != null) return true;
        putBack(history.open(i));
        log(new Record(Record.Type.VOID, i));
        return false;
    }

    /** Where nothing can go to a trash: whether replacing would destroy the very file that is to come. */
    private boolean destroys(Entry e, String to) throws IOException {
        return fold(FilePath.name(e.from)).equals(fold(FilePath.name(to)))
                && ground.one(access.get(e.a), FilePath.parent(e.from), access.get(e.b), FilePath.parent(to), halt);
    }

    private void oneFile(int i, Entry e, String to) throws IOException {
        note(Problem.Why.SAME_FILE, e, to);
        skip(i);
    }

    /** A name that this place takes, or null if the name is not what it minds. */
    private String better(Entry e, String name, String folder, IOException x) throws IOException {
        String safe = Names.safe(name);
        if (Problem.why(x) != Problem.Why.BAD_NAME || safe.equals(name) || job.kind == Job.Kind.RENAME) return null;
        note(Problem.Why.NEW_NAME, e, FilePath.join(folder, safe));
        return safe;
    }

    // Copy and move

    private void copy(int i, Entry e, OpenFolder up, boolean carry) throws IOException {
        String name = FilePath.name(e.to);
        for (int tries = 1; ; tries++) {
            if (!history.open(i).wrote) {
                FileItem from = stat(access.get(e.a), e.from);
                if (from == null) throw trouble(Problem.Why.NOT_FOUND);
                if (from.folder) throw trouble(Problem.Why.CHANGED);
                if (from.link && carry) throw trouble(Problem.Why.LINK);
                Target t = target(i, e, up, from, name);
                if (t == null) {
                    if (carry && up != null) up.keep();
                    skip(i);
                    return;
                }
                try {
                    if (!write(i, e, up, from, t, carry, tries)) continue;
                } catch (IOException x) {
                    untake(e.b, t.path);
                    halt.rest();
                    String better = better(e, name, FilePath.parent(t.path), x);
                    // EXISTS: somebody else took the name in the meantime. The next look finds it.
                    if (better == null && (Problem.why(x) != Problem.Why.EXISTS || tries >= 5)) throw x;
                    history.open(i).refused = true;
                    settle(history.open(i));
                    if (history.done(i)) return;
                    if (better != null) name = better;
                    continue;
                }
            }
            if (history.done(i) || carried(i, e, up, tries)) return;
        }
    }

    private long biggest(int source, String folder) throws IOException {
        synchronized (biggest) {
            Long known = biggest.get(source);
            if (known == null) {
                FileSource s = access.get(source);
                Space space = s.can().contains(Can.SPACE) ? Reach.space(s, s.volume(folder), halt) : null;
                known = space == null ? -1 : space.biggestFile;
                biggest.put(source, known);
            }
            return known;
        }
    }

    /**
     * Writes the copy, complete and under its own name. Returns false if it has to be tried again, because something
     * changed meanwhile.
     */
    private boolean write(int i, Entry e, OpenFolder up, FileItem from, Target t, boolean carry, int tries) throws IOException {
        FileSource a = access.get(e.a), b = access.get(e.b);
        String folder = FilePath.parent(t.path);
        long size = from.link ? -1 : from.size, most = biggest(e.b, folder);
        if (most >= 0 && size > most) throw trouble(Problem.Why.TOO_BIG);
        if (t.forever && destroys(e, t.path)) {
            oneFile(i, e, t.path);
            return true;
        }
        // With something in the way, the copy is finished under a hidden name first, and only then the old file moves.
        // A place that copies by itself may show the file while it grows, so that gets a hidden name as well.
        boolean inside = a == b && !t.forever && !from.link && a.can().contains(Can.COPY_INSIDE) && Ground.moves(a);
        String into = t.swap() || inside ? FilePath.join(folder, FileSink.partName()) : t.path;
        log(record(Record.Type.WILL_COPY, i, up).from(e.a, e.from).to(e.b, into).code(e.code << 1 | (carry ? 1 : 0))
                .times(size, System.currentTimeMillis() - 2000, -1).text(into.equals(t.path) ? null : t.path));
        uncount();
        progress.begin(e.from, size);
        // A move that is taken back gives a file the time that it had, also where the other place could not keep it.
        boolean known = e.before >= 0 && from.size == e.size && from.modified == e.modified;
        long time = known ? e.before : from.modified;
        long sent = inside ? inside(a, e.from, into, from.size) : -1;
        byte[] hash = new byte[0];
        boolean mixed = false;
        if (sent < 0) {
            Sent s = send(history.open(i), from, b, into, size, time, t.forever ? t.old : null, carry, tries);
            if (s == null) {
                settle(history.open(i));
                return history.done(i);
            }
            sent = s.bytes;
            hash = s.hash;
            mixed = s.mixed;
        }
        FileItem made = stat(b, into);
        if (made == null || made.folder || made.size >= 0 && made.size != sent) {
            if (made != null && !made.folder) delete(b, into);
            throw trouble(Problem.Why.CHECK_FAILED);
        }
        boolean timed = time < 0 || sameTime(made.modified, time);
        if (!timed) keepTime(b, into, time);
        if (t.swap() && !makeWay(i, e, up, t.path)) {
            delete(b, into);
            oneFile(i, e, t.path);
            return true;
        }
        if (!into.equals(t.path)) {
            log(record(Record.Type.WILL_MOVE, i, up).from(e.b, into).to(e.b, t.path).code(Record.NEW));
            move(b, into, t.path);
        }
        if (!timed || !into.equals(t.path)) made = stat(b, t.path);
        Record r = record(Record.Type.WROTE, i, up).from(e.a, e.from).to(e.b, t.path)
                .times(sent, made == null ? -1 : made.modified, from.modified).code(e.code);
        history.open(i).hash = hash;
        if (mixed) note(Problem.Why.WAS_CHANGING, e, t.path);
        log(carry ? r : r.last());
        ops.changed(b, folder);
        return true;
    }

    /** Has the place copy the file by itself. Returns the number of bytes, or -1 if it can't. */
    private long inside(FileSource s, String from, String into, long size) throws IOException {
        try (Halt.Call call = halt.call()) {
            if (!s.copyInside(from, into, call)) return -1;
        }
        size = Math.max(0, size);
        sent(size);
        return size;
    }

    private static final class Sent {
        final long bytes;
        /** What they add up to. Empty if nobody is going to compare them. */
        final byte[] hash;
        /** It was written to all the time, so this may be a mix of several states. */
        final boolean mixed;

        Sent(long bytes, byte[] hash, boolean mixed) {
            this.bytes = bytes;
            this.hash = hash;
            this.mixed = mixed;
        }
    }

    /** In case the place goes away before the file is finished, the log says where it is. */
    private void part(int i, int source, FileSink out) throws IOException {
        if (out.part() != null) log(new Record(Record.Type.PART, i).to(source, out.part()));
    }

    /** Sends the bytes through the app, in the place of "old" if that isn't null. Null if the original changed while it was read. */
    private Sent send(History.Open o, FileItem from, FileSource b, String into, long size, long time, FileItem old, boolean carry, int tries)
            throws IOException {
        FileSource a = access.get(o.a);
        // A file that never stands still, such as a log, is copied as it is at the third try. It is never moved.
        boolean loose = tries >= 3 && !carry;
        MessageDigest sum = carry && checks(b) ? sha() : null;
        byte[] buffer = buffers.get();
        ByteBuffer to = ByteBuffer.wrap(buffer);
        long sent = 0;
        boolean mixed;
        String folder = FilePath.parent(into);
        o.lost = true;
        ops.writing(b, folder, 1);
        try (Halt.Call call = halt.call();
             Reading in = read(a, from.path, call);
             FileSink out = b.write(into, loose ? -1 : size, old != null, call)) {
            o.lost = false;
            part(o.entry, o.b, out);
            if (time >= 0) out.setTime(time);
            while (true) {
                halt.rest();
                to.clear();
                int n = in.read(to);
                if (n < 0) break;
                out.write(buffer, 0, n);
                if (sum != null) sum.update(buffer, 0, n);
                sent += n;
                sent(n);
                if (size >= 0 && sent > size && !loose) break;
            }
            FileItem now = stat(a, from.path);
            mixed = now != null && (now.size != from.size || now.modified != from.modified);
            if (mixed && !loose) {
                if (tries >= 3) throw trouble(Problem.Why.CHANGED);
                return null;
            }
            if (size >= 0 && sent != size && !loose) throw access.judge(trouble(Problem.Why.DAMAGED), a, halt);
            FileItem there = old == null ? null : stat(b, into);
            if (there != null && (there.size != old.size || there.modified != old.modified)) throw trouble(Problem.Why.EXISTS);
            out.commit();
            o.checked = out.checked();
        } catch (IOException | RuntimeException x) {
            // Only a place that went away in this moment can have made a file without saying so.
            o.lost &= Problem.unknown(x);
            throw x;
        } finally {
            ops.writing(b, folder, -1);
        }
        return new Sent(sent, sum == null ? new byte[0] : sum.digest(), mixed);
    }

    private boolean checks(FileSource b) {
        return ops.options.checkContent || Ground.secret(b);
    }

    /** The second half of a move to another place. Returns false when the copy has to be made again. */
    private boolean carried(int i, Entry e, OpenFolder up, int tries) throws IOException {
        FileSource a = access.get(e.a), b = access.get(e.b);
        History.Open o = history.open(i);
        boolean brings = e.act == Entry.Act.BRING;
        Problem.Why wrong = null;
        if (!o.deleting || o.broken) {
            if (!unchanged(stat(a, e.from), o)) wrong = Problem.Why.CHANGED;
            else if ((o.broken || !o.checked && checks(b)) && !matches(a, b, o)) wrong = Problem.Why.CHECK_FAILED;
            else if (!brings && !o.deleting) log(new Record(Record.Type.WILL_DELETE, i));
        }
        // The last look comes right before the deletion, so that there is hardly any time for a change that nobody sees. The
        // copy is looked at as well, because it may have been compared long ago, before a break.
        FileItem made = stat(b, o.copy), from = stat(a, e.from);
        if (wrong == null && !unchanged(from, o)) wrong = Problem.Why.CHANGED;
        if (wrong == null && (brings || from != null) && !written(made, o)) wrong = Problem.Why.CHECK_FAILED;
        if (wrong != null) {
            if (from == null) {
                // A bad copy is still better than nothing.
                note(wrong, e, o.copy);
                log(new Record(Record.Type.FAILED, i).last());
                return true;
            }
            discard(o);
            if (tries >= 3) throw trouble(wrong);
            return false;
        }
        if (brings) {
            int code = (from != null && from.size < 0 ? Record.FROM_UNSIZED : 0) | (made.size < 0 ? Record.TO_UNSIZED : 0);
            log(record(Record.Type.CHECKED, i, up).from(e.a, e.from).to(e.b, o.copy).times(o.size, made.modified, o.before).code(code).last());
            return true;
        }
        String note = null;
        if (from != null) {
            try {
                note = remove(e.a, from, b);
            } catch (IOException y) {
                halt.rest();
                // What goes into a private place is deleted by that place, so the error can come from either.
                IOException x = access.judge(y, vanishes(a, b) ? null : a, halt);
                if (Problem.blocks(Problem.why(x))) throw x;
                if (stat(a, e.from) != null) {
                    tell(Problem.Why.ORIGINAL_STAYS, e, o.copy, Problem.detail(x));
                    if (up != null) up.keep();
                    log(new Record(Record.Type.FAILED, i).last());
                    return true;
                }
            }
        }
        log(new Record(Record.Type.GONE, i).from(e.a, e.from).text(note).last());
        if (e.root) tidy(a, e.from);
        ops.changed(a, FilePath.parent(e.from));
        ops.moved(a, e.from, b, o.copy);
        return true;
    }

    /** Whether the copy, read back, has the same bytes as the original. */
    private boolean matches(FileSource a, FileSource b, History.Open o) throws IOException {
        // After a restart nobody knows any more what was read. A place that copied by itself never said it.
        if (o.hash == null || o.hash.length == 0) {
            if (stat(a, o.original) == null) return true;
            o.hash = sum(a, o.original, n -> { });
        }
        progress.checking(true);
        return Arrays.equals(o.hash, sum(b, o.copy, this::compared));
    }

    /**
     * Everything in the folder was copied, and now it goes into the trash of its place with a single call. File by file, a
     * folder that somebody else shares would lose its files for that person as well. So all of it goes, or nothing.
     */
    private void give(int i, Entry e, OpenFolder up) throws IOException {
        FileSource a = access.get(e.a), b = access.get(e.b);
        String to = e.to;
        if (e.folder) {
            History.Folder f = history.closed();
            if (f == null || f.entry != e.before) {
                // The folder itself was left out by choice, or could not be made. The user knows about that.
                if (up != null) up.keep();
                skip(i);
                return;
            }
            to = f.path;
        }
        String note = null;
        if (stat(a, e.from) != null) {
            progress.checking(true);
            Problem.Why stays = !e.remove || history.failed(e.before, i) ? Problem.Why.NOT_WHOLE
                    : history.skipped(e.before, i) ? Problem.Why.LEFT_OUT : brought(e) ? null : Problem.Why.ORIGINAL_STAYS;
            String detail = null;
            if (stays == null) {
                log(record(Record.Type.WILL_TRASH, i, up).from(e.a, e.from).to(e.b, to).code(Record.GIVEN));
                try {
                    note = giveOriginal(e.a, e.from);
                } catch (IOException y) {
                    halt.rest();
                    IOException x = access.judge(y, a, halt);
                    if (Problem.blocks(Problem.why(x)) || stat(a, e.from) == null) throw x;
                    stays = Problem.Why.ORIGINAL_STAYS;
                    detail = Problem.detail(x);
                }
            }
            if (stays != null) {
                tell(stays, e, to, detail);
                if (up != null) up.keep();
                if (stays.note()) skip(i);
                else log(new Record(Record.Type.FAILED, i).last());
                return;
            }
        }
        log(record(Record.Type.TRASHED, i, up).from(e.a, e.from).to(e.b, to).text(note).code(Record.GIVEN).last());
        ops.changed(a, FilePath.parent(e.from));
        if (vanishes(a, b)) vanished(e.a, e.from);
        ops.moved(a, e.from, b, to);
    }

    /** Whether everything that is in the folder now was copied as it is, and every copy is still there. */
    private boolean brought(Entry e) throws IOException {
        Brought.Part all = history.brought(e.before);
        FileSource b = access.get(e.b);
        if (!brought(access.get(e.a), e.from, all)) return false;
        for (String f : all.folders) {
            if (stat(b, f) == null) return false;
            for (FileItem x : Reach.all(b, f, halt)) if (!x.folder) all.found(x);
        }
        return all.allFound();
    }

    private boolean brought(FileSource a, String folder, Brought.Part all) throws IOException {
        for (FileItem x : Reach.all(a, folder, halt)) {
            if (FileSink.isPart(x.name) && x.modified >= 0 && x.modified < abandoned(a)) continue;
            if (x.folder ? !brought(a, x.path, all) : !all.has(x)) return false;
        }
        return true;
    }

    /**
     * The copy that an earlier job has made counts like one of this job. Whether it is still there shows before the folder
     * goes. When the move is taken back and the original didn't come back with its folder, it is made from the copy.
     */
    private void same(int i, Entry e) throws IOException {
        if (job.kind == Job.Kind.UNDO && !job.redo() && !history.restored(e.a, e.from) && stat(access.get(e.a), e.from) == null) {
            goBack(i, e, Entry.Act.COPY);
            return;
        }
        log(new Record(Record.Type.CHECKED, i).from(e.a, e.from).to(e.b, e.to).times(e.size, e.modified, e.before).code(e.code | Record.EARLIER).last());
    }

    /** From the copy to its original. The plan had hoped for the trash, and nobody has counted these bytes yet. */
    private void goBack(int i, Entry e, Entry.Act act) throws IOException {
        Entry back = new Entry(act).from(e.b, e.to).to(e.a, e.from).times(e.size, e.modified, e.before).code(act == Entry.Act.CARRY ? e.code : 0);
        progress.counted(0, back.bytes(), back.checked());
        try {
            copy(i, back, null, back.checks());
        } finally {
            count(back, 0);
        }
    }

    /** An undo put this copy into the trash, and the trash was emptied since. So it is made once more. */
    private void copyAgain(int i, Entry e) throws IOException {
        int path = e.note.indexOf('/');
        copy(i, new Entry(Entry.Act.COPY).from(Integer.parseInt(e.note.substring(0, path)), e.note.substring(path)).to(e.b, e.to), null, false);
    }

    private void move(int i, Entry e, OpenFolder up) throws IOException {
        FileSource s = access.get(e.a);
        String name = FilePath.name(e.to);
        for (int tries = 1; ; tries++) {
            FileItem from = stat(s, e.from);
            if (from == null && e.note != null) {
                copyAgain(i, e);
                return;
            }
            if (from == null) throw trouble(Problem.Why.NOT_FOUND);
            Target t = target(i, e, up, from, name);
            if (t == null) {
                if (up != null) up.keep();
                skip(i);
                return;
            }
            if (t.forever && destroys(e, t.path) || t.swap() && !makeWay(i, e, up, t.path)) {
                oneFile(i, e, t.path);
                return;
            }
            String aside = t.forever ? aside(i, e, up, t.path) : null;
            log(record(Record.Type.WILL_MOVE, i, up).from(e.a, e.from).to(e.b, t.path).times(from.link ? -1 : from.size, -1, -1));
            try {
                move(s, e.from, t.path);
            } catch (IOException x) {
                untake(e.b, t.path);
                halt.rest();
                Problem.Why why = Problem.why(x);
                boolean apart = why == Problem.Why.UNSUPPORTED;
                if (apart) Ground.apart(s, FilePath.parent(e.from), FilePath.parent(t.path));
                String better = better(e, name, FilePath.parent(t.path), x);
                // A folder in a place with a trash of its own never loses its files one by one, so a second try copies all of it.
                boolean longWay = apart && !from.folder && !from.link && (up == null || !Ground.keeps(s));
                if (better == null && (why != Problem.Why.EXISTS || tries >= 5) && !longWay) throw x;
                history.open(i).refused = true;
                settle(history.open(i));
                if (history.done(i)) return;
                if (longWay) {
                    // Two disks that look like one. The file goes the long way: it is copied, compared and then deleted.
                    copy(i, e, up, true);
                    return;
                }
                if (better != null) name = better;
                continue;
            }
            log(record(Record.Type.MOVED, i, up).from(e.a, e.from).to(e.b, t.path).last());
            if (aside != null) away(s, aside);
            if (up == null) tidy(s, e.from);
            ops.changed(s, FilePath.parent(e.from));
            ops.changed(s, FilePath.parent(t.path));
            ops.moved(s, e.from, s, t.path);
            return;
        }
    }

    /**
     * Where there is no trash, what gets replaced has a hidden name until the new one is there. The log doesn't say that it
     * was moved, because an undo can't bring it back.
     */
    private String aside(int i, Entry e, OpenFolder up, String old) throws IOException {
        String aside = FilePath.join(FilePath.parent(old), FileSink.partName());
        log(record(Record.Type.WILL_MOVE, i, up).from(e.b, old).to(e.b, aside).code(Record.OLD));
        move(access.get(e.b), old, aside);
        return aside;
    }

    private void away(FileSource s, String part) throws IOException {
        try {
            delete(s, part);
        } catch (IOException x) {
            halt.rest(); // The next job in this folder deletes it.
        }
    }

    // Delete

    private void trash(int i, Entry e) throws IOException {
        FileSource s = access.get(e.a);
        FileItem item = stat(s, e.from);
        if (item == null) {
            note(Problem.Why.ALREADY_GONE, e, null);
            pass(i);
            return;
        }
        boolean same = item.folder == e.folder && asListed(s, item.modified, e.modified) && (item.link || item.size == e.size);
        if (job.quiet() && !same) throw trouble(Problem.Why.CHANGED);
        throwAway(i, e, e.a, e.from, item.folder);
        ops.gone(s, e.from);
    }

    /** To the trash. What is thrown away as a copy comes back at once if its other copies went away together with it. */
    private void throwAway(int i, Entry e, int source, String path, boolean folder) throws IOException {
        FileSource s = access.get(source);
        boolean copy = e.act == Entry.Act.DROP;
        if (Ground.keeps(s)) {
            log(new Record(Record.Type.WILL_TRASH, i).from(source, path));
            String note = giveAway(source, path, folder);
            if (copy && note != null && !kept(e)) {
                Reach.restore(s, note, halt);
                throw trouble(Problem.Why.LAST_COPY);
            }
            log(new Record(Record.Type.TRASHED, i).from(source, path).text(note).last());
            ops.changed(s, FilePath.parent(path));
            return;
        }
        String bin = bin(s, path);
        FileItem item = stat(s, path);
        log(new Record(Record.Type.WILL_MOVE, i).from(source, path).to(source, bin).times(item == null || item.link ? -1 : item.size, -1, -1));
        try {
            move(s, path, bin);
        } catch (IOException x) {
            if (Problem.why(x) == Problem.Why.UNSUPPORTED) Ground.apart(s, FilePath.parent(path), Trash.home(s.volume(path)));
            throw x;
        }
        if (copy && !kept(e)) {
            move(s, bin, path);
            throw trouble(Problem.Why.LAST_COPY);
        }
        String original = e.act == Entry.Act.UNCOPY && e.from != null ? e.a + e.from : null;
        log(new Record(Record.Type.MOVED, i).from(source, path).to(source, bin).text(original).last());
        ops.changed(s, FilePath.parent(path));
    }

    /**
     * Back from the trash of the place itself. If that doesn't work, for example because its name has gone to something
     * else since, it stays there. The original of a move is then made from its copy, which comes next.
     */
    private void restore(int i, Entry e) throws IOException {
        FileSource s = access.get(e.b);
        String note = e.note;
        try {
            if (note != null) {
                if (stat(s, e.to) != null) throw trouble(Problem.Why.EXISTS);
                log(new Record(Record.Type.WILL_RESTORE, i).from(e.a, e.from).to(e.b, e.to).text(note).code(e.code));
                Reach.restore(s, note, halt);
            }
        } catch (IOException y) {
            halt.rest();
            IOException x = access.judge(y, s, halt);
            // It is still in the trash then.
            if (Problem.why(x) == Problem.Why.NOT_FOUND && stat(s, FilePath.parent(e.to)) == null) x = trouble(Problem.Why.NO_FOLDER);
            if (e.code == Record.ITEM || Problem.blocks(Problem.why(x))) throw x;
            note = null;
        }
        if (note == null && e.code == Record.CARRIED) {
            pass(i);
            return;
        }
        log(new Record(Record.Type.RESTORED, i).from(e.a, e.from).to(e.b, e.to).text(note).code(e.code).last());
        if (note != null) ops.changed(s, FilePath.parent(e.to));
    }

    /** One of several copies of the same content goes, but never the last one. */
    private void drop(int i, Entry e) throws IOException {
        FileSource s = access.get(e.a);
        FileItem item = stat(s, e.from);
        if (item == null) {
            note(Problem.Why.ALREADY_GONE, e, null);
            pass(i);
            return;
        }
        if (item.folder || item.size != e.size || !asListed(s, item.modified, e.modified)) throw trouble(Problem.Why.CHANGED);
        // The search can be long ago, and a file can change and keep its size and date.
        if (!kept(e, e.remove ? item : null)) throw trouble(Problem.Why.LAST_COPY);
        if (e.remove) {
            FileItem now = stat(s, e.from);
            if (now == null || now.size != item.size || now.modified != item.modified) throw trouble(Problem.Why.CHANGED);
            delete(s, e.from);
            log(new Record(Record.Type.REMOVED, i).from(e.a, e.from).last());
            ops.changed(s, FilePath.parent(e.from));
        } else {
            throwAway(i, e, e.a, e.from, false);
        }
        ops.gone(s, e.from);
    }

    /** Whether another copy is there that isn't the same file under a second name. */
    private boolean kept(Entry e) throws IOException {
        return kept(e, null);
    }

    /** With a file, its content has to be the same as well, and not only the size and the date from the search. */
    private boolean kept(Entry e, FileItem same) throws IOException {
        FileSource s = access.get(e.a);
        for (Entry.Keeper k : e.keepers) {
            FileSource t = access.get(k.source);
            FileItem item = stat(t, k.path);
            if (item == null || item.folder || item.size != k.size || !asListed(t, item.modified, k.modified)) continue;
            if (fold(FilePath.name(k.path)).equals(fold(FilePath.name(e.from)))
                    && ground.one(s, FilePath.parent(e.from), t, FilePath.parent(k.path), halt)) continue;
            if (same == null || same(s, same, t, item)) return true;
        }
        return false;
    }

    private void delete(int i, Entry e, OpenFolder up) throws IOException {
        FileSource s = access.get(e.a);
        FileItem item = stat(s, e.from);
        if (item != null) {
            if (item.folder || !item.link && item.size != e.size || !asListed(s, item.modified, e.modified)) throw trouble(Problem.Why.CHANGED);
            delete(s, e.from);
        }
        log(record(Record.Type.REMOVED, i, up).from(e.a, e.from).last());
        if (e.root) tidy(s, e.from);
        ops.changed(s, FilePath.parent(e.from));
        ops.gone(s, e.from);
    }

    // New things, and undo

    private void make(int i, Entry e) throws IOException {
        if (history.restored(e.b, e.to)) {
            pass(i); // It came back with the folder that it is in.
            return;
        }
        FileSource b = access.get(e.b);
        if (job.kind == Job.Kind.UNDO) parents(e.b, FilePath.parent(e.to));
        FileItem there = stat(b, e.to);
        if (history.folder(i) == null) {
            if (there != null && (e.root || !there.folder && !there.link)) throw trouble(Problem.Why.EXISTS);
            log(new Record(Record.Type.MADE, i).from(e.a, e.from).to(e.b, e.to).times(-1, e.before, -1).code(there == null ? 1 : 0));
        }
        try {
            if (there == null) makeFolder(b, e.to);
        } catch (IOException x) {
            if (!Problem.unknown(x)) log(new Record(Record.Type.VOID, i));
            throw x;
        }
        log(new Record(Record.Type.CLOSED, i).code(i).last());
        ops.changed(b, FilePath.parent(e.to));
    }

    private void empty(int i, Entry e) throws IOException {
        FileSource b = access.get(e.b);
        if (stat(b, e.to) != null) throw trouble(Problem.Why.EXISTS);
        log(new Record(Record.Type.WILL_COPY, i).to(e.b, e.to).times(0, System.currentTimeMillis() - 2000, -1));
        History.Open o = history.open(i);
        o.lost = true;
        try (Halt.Call call = halt.call(); FileSink out = b.write(e.to, 0, false, call)) {
            o.lost = false;
            part(i, e.b, out);
            out.commit();
        }
        FileItem made = stat(b, e.to);
        log(new Record(Record.Type.WROTE, i).to(e.b, e.to).times(0, made == null ? -1 : made.modified, -1).last());
        ops.changed(b, FilePath.parent(e.to));
    }

    /**
     * Takes a copy back. What was changed since stays, and where the original may not be the same any more, the copy goes
     * to the trash instead. If it was a move and the original didn't come back from its trash, the copy moves back.
     */
    private void uncopy(int i, Entry e) throws IOException {
        if (e.code != Record.ITEM && (history.open(i).wrote || lost(e))) {
            goBack(i, e, Entry.Act.CARRY);
            return;
        }
        FileSource b = access.get(e.b);
        FileItem copy = stat(b, e.to);
        if (copy == null) {
            pass(i);
            return;
        }
        boolean same = !copy.folder && (copy.size < 0 || copy.size == e.size) && sameTime(copy.modified, e.modified);
        Problem.Why needed = same ? needed(e, copy) : null;
        if (same && needed == null) {
            // Comparing takes its time, and an app can have saved into the copy meanwhile.
            FileItem now = stat(b, e.to);
            same = now != null && now.size == copy.size && now.modified == copy.modified;
        }
        if (same && needed == null) {
            log(new Record(Record.Type.WILL_DELETE, i).from(e.a, e.from).to(e.b, e.to).code(e.code));
            delete(b, e.to);
            log(new Record(Record.Type.UNCOPIED, i).from(e.a, e.from).to(e.b, e.to).code(e.code).last());
            ops.changed(b, FilePath.parent(e.to));
        } else if (same && ground.trash(b, FilePath.parent(e.to), halt)) {
            note(needed, e, e.to);
            throwAway(i, e, e.b, e.to, false);
        } else {
            note(Problem.Why.KEPT_CHANGED, e, e.to);
            pass(i);
            return;
        }
        ops.gone(b, e.to);
    }

    /** Whether the original of a move is still gone. Some places give another time to what comes back from their trash. */
    private boolean lost(Entry e) throws IOException {
        FileItem original = stat(access.get(e.a), e.from);
        if (original == null || original.folder || original.size >= 0 && original.size != e.size) return true;
        if (sameTime(original.modified, e.before)) return false;
        // With another time it can be something else that came to this name since.
        FileItem copy = history.restored(e.a, e.from) ? stat(access.get(e.b), e.to) : null;
        return copy == null || !equal(access.get(e.a), original, access.get(e.b), copy);
    }

    /** Whether the original of a copy is there and the same. If nobody can tell, such as for a server that is off, it isn't. */
    private boolean intact(Entry e) throws IOException {
        try {
            FileItem original = stat(access.get(e.a), e.from);
            return original != null && !original.folder && (original.size < 0 || original.size == e.size) && sameTime(original.modified, e.before);
        } catch (IOException x) {
            halt.rest();
            if (e.a != e.b && Problem.why(x) == Problem.Why.OFFLINE) access.needs(e.a, false);
            return false;
        }
    }

    /**
     * Why something could be lost with the copy, or null. On the device its size and time don't tell: when an app saves into
     * a second file and gives that one the name of the first, Android puts the old file's time on it. So the two are compared.
     * Only what takes long isn't, if there is a trash for it, and if it doesn't come out of a private place.
     */
    private Problem.Why needed(Entry e, FileItem copy) throws IOException {
        if (e.from == null ? copy.size != 0 : e.code == Record.ITEM && !intact(e)) return Problem.Why.NOT_SAME;
        FileSource a = access.get(e.a), b = access.get(e.b);
        if (e.from == null || b.can().contains(Can.FAR)) return null;
        boolean slow = e.size > ops.options.compared || !a.can().contains(Can.MOVE) || a.can().contains(Can.FAR);
        if (slow && !Ground.secret(a) && ground.trash(b, FilePath.parent(e.to), halt)) return Problem.Why.UNREAD;
        FileItem original = stat(a, e.from);
        if (original == null || !same(a, original, b, copy)) return Problem.Why.NOT_SAME;
        FileItem still = stat(a, e.from);
        return still != null && still.size == original.size && still.modified == original.modified ? null : Problem.Why.NOT_SAME;
    }

    private void unmake(int i, Entry e) throws IOException {
        FileSource s = access.get(e.a);
        FileItem folder = stat(s, e.from);
        if (folder != null && folder.folder) {
            sweep(s, e.from);
            if (Trash.empty(s, e.from, halt) && !stays(e.a)) {
                log(new Record(Record.Type.REMOVED, i).from(e.a, e.from).to(e.b, e.to).times(-1, folder.modified, e.before).code(1));
                delete(s, e.from);
                tidy(s, e.from);
                ops.changed(s, FilePath.parent(e.from));
                ops.gone(s, e.from);
            }
        }
        pass(i);
    }
}
