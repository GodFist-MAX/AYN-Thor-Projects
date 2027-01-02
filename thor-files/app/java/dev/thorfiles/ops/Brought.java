package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The files that a job has copied and checked while their originals wait for their whole folder to go. */
final class Brought {
    private int[] entries = new int[64];
    private long[] originals = new long[64], copies = new long[64];
    private int count;
    /** The folders that the copies are in, with the last entry that put one there. */
    private final Map<String, Integer> folders = new HashMap<>();

    /** The size of the original as its place tells it. */
    static long size(Record r) {
        return (r.code & Record.FROM_UNSIZED) != 0 ? -1 : r.size;
    }

    static long copySize(Record r) {
        return (r.code & Record.TO_UNSIZED) != 0 ? -1 : r.size;
    }

    void add(Record r) {
        if (count == entries.length) {
            entries = Arrays.copyOf(entries, count * 2);
            originals = Arrays.copyOf(originals, count * 2);
            copies = Arrays.copyOf(copies, count * 2);
        }
        entries[count] = r.entry;
        originals[count] = Sums.of(r.from, size(r), r.before);
        copies[count++] = Sums.of(r.to, copySize(r), r.modified);
        folders.merge(FilePath.parent(r.to), r.entry, Math::max);
    }

    /** What was brought from this entry on. */
    Part since(long entry) {
        Part p = new Part();
        for (int i = 0; i < count; i++) {
            if (entries[i] < entry) continue;
            p.originals.add(originals[i]);
            p.copies.add(copies[i]);
        }
        for (Map.Entry<String, Integer> f : folders.entrySet()) if (f.getValue() >= entry) p.folders.add(f.getKey());
        return p;
    }

    /** Some of it, to compare it with what is there now. */
    static final class Part {
        private final Sums originals = new Sums(), copies = new Sums();
        private final BitSet found = new BitSet();
        /** Where to look for the copies. */
        final Set<String> folders = new TreeSet<>();

        boolean has(FileItem original) {
            return originals.has(Sums.of(original.path, original.size, original.modified));
        }

        /** Something that is in one of the folders now. */
        void found(FileItem i) {
            int at = copies.find(Sums.of(i.path, i.size, i.modified));
            if (at >= 0) found.set(at);
        }

        /** Whether every copy was found as it was made. */
        boolean allFound() {
            return found.cardinality() == copies.count();
        }
    }
}
