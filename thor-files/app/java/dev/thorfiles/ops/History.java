package dev.thorfiles.ops;

import dev.thorfiles.fs.FilePath;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** What a job's log says: the answers, what is done, and what was begun but not finished. */
final class History {
    /** Conflicts that one answer can cover together. In the log by its number, so a new one only goes at the end. */
    enum Sort {
        FILES, FOLDERS, MIXED;

        static Sort of(Entry e) {
            return e.folder != e.thereFolder ? MIXED : e.folder ? FOLDERS : FILES;
        }
    }

    /** An entry between its first step and its last. */
    static final class Open {
        final int entry;
        /** Which of the job's sources the item comes from and goes to. */
        int a, b;
        /** A copy: of what, at which path so far, whether the original goes afterwards, and whether the copy is complete. */
        String original, copy;
        boolean carry, wrote;
        /** The path that the copy is going to have, if it has a hidden name at first, and its size. */
        String target;
        long wanted = -1;
        long size = -1, modified = -1, before = -1;
        /** The path of the unfinished file, when writing began, and whether there may be one although nobody knows its name. */
        String part;
        long began;
        boolean lost;
        /** The place has said no to the last try. Then nothing of it is there, and an empty file with its name is somebody else's. */
        boolean refused;
        /** What was at the target before, and where in our trash it goes. Without a "bin", it goes into the trash of the place itself. */
        String old, bin;
        /**
         * A new name for the item itself, or for its finished copy. Without a "to", it goes into the trash of the place
         * itself, and without a "from" it comes back from there.
         */
        String from, to;
        /** What the place calls it in its trash. */
        String note;
        /** For a move out of a place with a trash of its own: GIVEN or CARRIED, and where the copy of a whole folder is. */
        int code;
        String twin;
        /** The original is being deleted. */
        boolean deleting;
        /** There was a break since the copy was made. Files can change meanwhile and still have the same size and time. */
        boolean broken;
        /** What the bytes of the original add up to, and whether the place has compared them itself. Known only until the app ends. */
        byte[] hash;
        boolean checked;

        Open(int entry) {
            this.entry = entry;
        }

        void clear() {
            original = copy = target = part = old = bin = from = to = note = twin = null;
            wrote = deleting = broken = lost = checked = refused = false;
            hash = null;
            code = 0;
        }

        boolean blank() {
            return copy == null && old == null && from == null && to == null && !deleting;
        }
    }

    /** A folder that is being filled. */
    static final class Folder {
        final int entry, source;
        final String path;
        final boolean created;

        Folder(Record r) {
            entry = r.entry;
            source = r.b;
            path = r.to;
            created = r.code == 1;
        }
    }

    private final Map<Sort, Choice> rules = new EnumMap<>(Sort.class);
    private final Map<Integer, Choice> choices = new HashMap<>();
    /** Which of these answers were given to a question that said that nothing brings the old file back. */
    private static final int FOREVER = 1 << 16;
    private final Set<Sort> forever = EnumSet.noneOf(Sort.class);
    private final BitSet known = new BitSet();
    private final BitSet done = new BitSet();
    private final Map<Integer, Folder> folders = new HashMap<>();
    private final Map<Integer, Open> open = new HashMap<>();
    private final List<Record> tries = new ArrayList<>();
    /** Entries that have something to take back, those that did not work out, and those that were left out by choice. */
    private final BitSet effects = new BitSet(), failed = new BitSet(), skipped = new BitSet();
    private final Brought brought = new Brought();
    /** What came back from the trash of its place. */
    private final Set<String> restored = new HashSet<>();
    /** Folders in which something stays where it is. */
    private final BitSet kept = new BitSet();
    /** The sources that are damaged, and those of them whose folders stay, as the user knows. */
    private final BitSet damaged = new BitSet(), staying = new BitSet();
    /** The folder that was completed last. */
    private Folder closed;
    private boolean worked, started, ended;
    /** How many things are in a trash now because they were to go, and not to make way for others, and how many copies are gone. */
    private int binned, erased;

    /** Reads it from the log. What the log has to tell the user goes to the job. */
    static History of(Job job) throws IOException {
        History h = new History();
        job.clearProblems();
        job.log.read(h::add);
        for (Open o : h.open.values()) {
            o.lost = o.copy != null && !o.wrote && o.part == null;
            o.broken = o.wrote;
        }
        told(job, job::problem);
        return h;
    }

    /** Everything that the log has for the user to read. */
    static void told(Job job, Consumer<Problem> out) throws IOException {
        job.log.read(r -> {
            if (r.type != Record.Type.TOLD) return;
            int line = r.text.indexOf('\n');
            List<String> ids = job.order.sources;
            out.accept(new Problem(Problem.named(line < 0 ? r.text : r.text.substring(0, line)), ids.get(r.a), r.from,
                    r.to == null ? null : ids.get(r.b), r.to, line < 0 ? null : r.text.substring(line + 1)));
        });
    }

    synchronized void add(Record r) {
        switch (r.type) {
            case RULE: {
                Sort s = Sort.values()[r.code >> 8 & 255];
                rules.put(s, Choice.values()[r.code & 255]);
                if (r.code >= FOREVER) forever.add(s);
                else forever.remove(s);
                return;
            }
            case CHOICE:
                choices.put(r.entry, Choice.values()[r.code & 255]);
                if (r.code >= FOREVER) known.set(r.entry);
                return;
            case STARTED: started = true; return;
            case ENDED: ended = true; return;
            case TOLD:
                if (r.text.equals(Problem.Why.FOLDERS_STAY.name())) staying.set(r.a);
                return;
            case DAMAGED: damaged.set(r.a); return;
            case WILL_COPY: {
                Open o = open(r.entry);
                o.a = r.a;
                o.b = r.b;
                o.original = r.from;
                o.copy = r.to;
                o.carry = (r.code & 1) == 1;
                o.code = r.code >> 1;
                o.target = r.text;
                o.wanted = r.size;
                o.part = null;
                o.began = r.modified;
                o.lost = o.checked = o.refused = false;
                break;
            }
            case PART:
                if (r.entry < 0) tries.add(r);
                else open(r.entry).part = r.to;
                break;
            case WILL_MOVE: {
                Open o = open(r.entry);
                o.refused = false;
                if (r.code == Record.OLD) {
                    o.b = r.b;
                    o.old = r.from;
                    o.bin = r.to;
                } else {
                    if (r.code == Record.ITEM) {
                        o.a = r.a;
                        o.wanted = r.size;
                    }
                    o.b = r.b;
                    o.from = r.from;
                    o.to = r.to;
                }
                break;
            }
            case WILL_TRASH: {
                Open o = open(r.entry);
                if (r.code == Record.OLD) {
                    o.b = r.a;
                    o.old = r.from;
                    o.bin = o.note = null;
                } else {
                    o.a = r.a;
                    o.b = r.to == null ? r.a : r.b;
                    o.from = r.from;
                    o.to = null;
                    o.twin = r.to;
                    o.code = r.code;
                }
                break;
            }
            case TRASHED:
                if (r.code == Record.ITEM) binned++;
                if (r.text != null) effects.set(r.entry);
                if (r.code == Record.OLD) open(r.entry).note = r.text;
                break;
            case WILL_RESTORE: {
                Open o = open(r.entry);
                o.a = r.a;
                o.b = r.b;
                o.from = null;
                o.to = r.to;
                o.note = r.text;
                o.twin = r.from;
                o.code = r.code;
                break;
            }
            case WILL_DELETE: {
                Open o = open(r.entry);
                o.deleting = true;
                if (r.to == null) break;
                o.a = r.a;
                o.b = r.b;
                o.original = r.from;
                o.copy = r.to;
                o.code = r.code;
                break;
            }
            case MADE:
                folders.put(r.entry, new Folder(r));
                // What was in the way is in the trash, and the folder is there. Both stay, whatever happens to its contents.
                open.remove(r.entry);
                if (r.code == 1) effects.set(r.entry);
                break;
            case WROTE: {
                Open o = open(r.entry);
                o.copy = r.to;
                o.wrote = true;
                o.size = r.size;
                o.modified = r.modified;
                o.before = r.before;
                effects.set(r.entry);
                break;
            }
            case RESTORED:
                if (r.text == null) break; // It is going to be made from its copy.
                restored.add(r.b + r.to);
                effects.set(r.entry);
                break;
            case MOVED:
                if (r.code == Record.ITEM && Trash.holds(r.to)) binned++;
                effects.set(r.entry);
                break;
            case UNCOPIED:
                erased++;
                effects.set(r.entry);
                break;
            case GONE: effects.set(r.entry); break;
            case CHECKED: brought.add(r); break;
            case FAILED: failed.set(r.entry); break;
            case PASSED:
                if (r.code == 1) skipped.set(r.entry);
                break;
            case REMOVED:
                if (r.code == 1) effects.set(r.entry);
                break;
            case VOID:
                open(r.entry).clear();
                folders.remove(r.entry);
                effects.clear(r.entry);
                break;
            case CLOSED:
                closed = folders.remove(r.code);
                done.set(r.code);
                if (r.size == 1) kept.set(r.code);
                break;
            default: break;
        }
        if (r.last) {
            done.set(r.entry);
            open.remove(r.entry);
            boolean before = r.type == Record.Type.CHECKED && (r.code & Record.EARLIER) != 0;
            worked |= r.type != Record.Type.PASSED && r.type != Record.Type.FAILED && !before;
        }
    }

    synchronized Open open(int entry) {
        return open.computeIfAbsent(entry, Open::new);
    }

    /** Whether this entry was begun and may have left something half done. */
    synchronized boolean begun(int entry) {
        Open o = open.get(entry);
        return o != null && !o.blank();
    }

    synchronized List<Open> unfinished() {
        List<Open> all = new ArrayList<>();
        for (Open o : open.values()) if (!o.blank()) all.add(o);
        return all;
    }

    /** Folders that were only made to try something out. Most of them are gone. */
    synchronized List<Record> tries() {
        return new ArrayList<>(tries);
    }

    synchronized boolean done(int entry) {
        return done.get(entry);
    }

    synchronized Folder folder(int entry) {
        return folders.get(entry);
    }

    /** Folders that aren't complete yet. */
    synchronized List<Folder> folders() {
        return new ArrayList<>(folders.values());
    }

    synchronized Folder closed() {
        return closed;
    }

    /** Whether one of the entries from the first to before the last did not work out. */
    synchronized boolean failed(long first, int last) {
        int i = failed.nextSetBit((int) first);
        return i >= 0 && i < last;
    }

    /** The same for what was left out by choice. */
    synchronized boolean skipped(long first, int last) {
        int i = skipped.nextSetBit((int) first);
        return i >= 0 && i < last;
    }

    /** Whether this entry, which is done, has left something where it is. */
    synchronized boolean keeps(int entry) {
        return failed.get(entry) || skipped.get(entry) || kept.get(entry);
    }

    synchronized Brought.Part brought(long first) {
        return brought.since(first);
    }

    /** Whether this came back from the trash of its place, by itself or in its folder. */
    synchronized boolean restored(int source, String path) {
        for (String p = path; p != null; p = FilePath.parent(p)) if (restored.contains(source + p)) return true;
        return false;
    }

    synchronized boolean damaged(int source) {
        return source >= 0 && damaged.get(source);
    }

    /** Whether the user knows that the folders of this source stay. */
    synchronized boolean staying(int source) {
        return staying.get(source);
    }

    /** A job that goes on from this one works with the same places. */
    void after(Job job, Job earlier) throws IOException {
        earlier.log.read(r -> {
            int i = r.type == Record.Type.DAMAGED ? job.order.sources.indexOf(earlier.order.sources.get(r.a)) : -1;
            if (i >= 0) add(new Record(Record.Type.DAMAGED, -1).from(i, null));
        });
    }

    /** Whether anything in the log can be taken back. */
    synchronized boolean effects() {
        return !effects.isEmpty();
    }

    synchronized int binned() {
        return binned;
    }

    synchronized int erased() {
        return erased;
    }

    /** Whether anything was done at all. */
    synchronized boolean worked() {
        return worked;
    }

    /** Whether the log has anything that belongs to the plan of this job. */
    synchronized boolean started() {
        return started;
    }

    /** Whether the user ended the job. */
    synchronized boolean ended() {
        return ended;
    }

    /** The answer for this entry, or null if nobody was asked about it. */
    synchronized Choice choice(int entry, Entry e) {
        Choice c = choices.get(entry);
        return c != null ? c : rules.get(Sort.of(e));
    }

    synchronized Choice rule(Sort s) {
        return rules.get(s);
    }

    /** Whether the user has read that what this entry replaces is gone for good. */
    synchronized boolean forever(int entry, Entry e) {
        return choices.containsKey(entry) ? known.get(entry) : forever.contains(Sort.of(e));
    }

    static Record rule(Sort s, Choice c, boolean forever) {
        return new Record(Record.Type.RULE, -1).code((forever ? FOREVER : 0) | s.ordinal() << 8 | c.ordinal());
    }

    static Record choice(int entry, Choice c, boolean forever) {
        return new Record(Record.Type.CHOICE, entry).code((forever ? FOREVER : 0) | c.ordinal());
    }

    /**
     * NEWER and DIFFERENT come down to REPLACE or SKIP. SD cards keep times in steps of two seconds. A time that nobody
     * knows is never newer, and always different.
     */
    static Choice settle(Choice c, long size, long modified, long thereSize, long thereModified) {
        boolean known = modified >= 0 && thereModified >= 0;
        boolean sameTime = known && Math.abs(modified - thereModified) <= 2000;
        switch (c) {
            case NEWER: return known && modified > thereModified && !sameTime ? Choice.REPLACE : Choice.SKIP;
            case DIFFERENT: return size != thereSize || !sameTime ? Choice.REPLACE : Choice.SKIP;
            default: return c;
        }
    }
}
