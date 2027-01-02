package dev.thorfiles.scan;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.ops.Trash;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;

/**
 * Which files and folders of two places belong together, in the order of the tree: of each folder first the folders that
 * can only be taken as a whole, then the files, and after that what is in its other folders. It never changes.
 */
final class Pairs {
    private static final int NONE = FileTable.NONE;
    /** Where the app keeps its trash. It belongs to its place, so nobody compares it. */
    private static final String OWN = FilePath.name(FilePath.parent(Trash.home("/")));

    private final long[] pairs, folders;
    private final int[] starts;
    /** What is in the folders that are taken as a whole. Nobody knows it if somebody only looks at what is right there. */
    private final Map<Integer, Analysis.Sum> sums;
    /** Those of them that are a vault or have one in them, and those with something in them that can't be read. */
    private final Set<Integer> vaults, closed;

    private Pairs(Maker m) {
        pairs = m.pairs.longs();
        folders = m.folders.longs();
        starts = m.starts.ints();
        sums = m.sums;
        vaults = m.vaults;
        closed = m.closed;
    }

    /** Two rows in one number. Where a side has nothing, its row is NONE. */
    static long of(int left, int right) {
        return (long) left << 32 | right & 0xffffffffL;
    }

    static int left(long pair) {
        return (int) (pair >> 32);
    }

    static int right(long pair) {
        return (int) pair;
    }

    int size() {
        return pairs.length;
    }

    long get(int i) {
        return pairs[i];
    }

    /** So many folders belong together and have something to show. */
    int folders() {
        return folders.length;
    }

    long folder(int f) {
        return folders[f];
    }

    /** The first pair in a folder. Its last one comes right before the start of the next folder. */
    int start(int folder) {
        return starts[folder];
    }

    /** The folder that a pair is in. */
    int folderOf(int pair) {
        int at = Arrays.binarySearch(starts, pair);
        return at < 0 ? -at - 2 : at;
    }

    Analysis.Sum sum(int row) {
        return sums.get(row);
    }

    boolean hasVault(int row) {
        return vaults.contains(row);
    }

    boolean hasClosed(int row) {
        return closed.contains(row);
    }

    /** Finds them. It is for one thread, which uses it again and again. */
    static final class Maker {
        private final FileTable table;
        private final Wholes wholes;
        private final ByName names;
        private final Ranking order;
        private final Numbers pairs = new Numbers(), folders = new Numbers(), starts = new Numbers();
        /** Of the folder that it is at: what comes first, what comes then, and where to go on. */
        private final Numbers first = new Numbers(), then = new Numbers(), deeper = new Numbers(), waiting = new Numbers();
        private Map<Integer, Analysis.Sum> sums;
        private Set<Integer> vaults, closed;
        private boolean hidden;

        Maker(FileTable table, Wholes wholes) {
            this.table = table;
            this.wholes = wholes;
            names = new ByName(table);
            order = new Ranking(names);
        }

        /** What is known so far. A folder only counts once both sides of it are read, so nothing is missing by mistake. */
        Pairs make(int left, int right, boolean hidden) {
            this.hidden = hidden;
            for (Numbers n : new Numbers[]{pairs, folders, starts, waiting}) n.cut(0);
            sums = new HashMap<>();
            vaults = new HashSet<>();
            closed = new HashSet<>();
            if (left != NONE && right != NONE && isOpen(left, right)) waiting.add(of(left, right));
            while (waiting.size() > 0) {
                long p = waiting.get(waiting.size() - 1);
                waiting.cut(waiting.size() - 1);
                both(left(p), right(p));
            }
            starts.add(pairs.size());
            return new Pairs(this);
        }

        private boolean isOpen(int l, int r) {
            int both = table.flags(l) & table.flags(r), any = table.flags(l) | table.flags(r);
            return (both & FileTable.READ) != 0 && (any & (FileTable.CLOSED | FileTable.WHOLE | FileTable.GONE)) == 0;
        }

        private void both(int l, int r) {
            order.clear();
            for (Numbers n : new Numbers[]{first, then, deeper}) n.cut(0);
            IntConsumer add = row -> {
                if (!isLeftOut(row)) order.add(names.start(row), row);
            };
            table.each(l, add);
            table.each(r, add);
            order.sort();
            for (int i = 0, end; i < order.size(); i = end) {
                end = i + 1;
                while (end < order.size() && order.key(end) == order.key(i) && names.alike(order.row(i), order.row(end))) end++;
                match(l, i, end);
            }
            if (first.size() + then.size() > 0) {
                folders.add(of(l, r));
                starts.add(pairs.size());
                for (int i = 0; i < first.size(); i++) pairs.add(first.get(i));
                for (int i = 0; i < then.size(); i++) pairs.add(then.get(i));
            }
            for (int i = deeper.size() - 1; i >= 0; i--) waiting.add(deeper.get(i));
        }

        private boolean isLeftOut(int row) {
            int f = table.flags(row);
            if ((f & FileTable.TRASH) != 0 || !hidden && (f & FileTable.HIDDEN) != 0) return true;
            return (f & (FileTable.FOLDER | FileTable.HIDDEN)) == (FileTable.FOLDER | FileTable.HIDDEN) && table.isNamed(row, OWN);
        }

        /**
         * These names only differ in case and accents, if at all. Exactly the same ones belong together, and then those that
         * most storage takes for the same: a copy of one would replace the other.
         */
        private void match(int left, int from, int to) {
            boolean[] done = new boolean[to - from];
            for (int pass = 0; pass < 2 && to - from > 1; pass++) {
                for (int i = from; i < to; i++) {
                    for (int k = i + 1; k < to && !done[i - from]; k++) {
                        int a = order.row(i), b = order.row(k);
                        boolean isLeft = table.parent(a) == left;
                        if (done[k - from] || isLeft == (table.parent(b) == left)) continue;
                        if (!table.isSame(a, b) && (pass == 0 || !key(a).equals(key(b)))) continue;
                        done[i - from] = done[k - from] = true;
                        pair(isLeft ? a : b, isLeft ? b : a);
                    }
                }
            }
            for (int i = from; i < to; i++) if (!done[i - from]) one(order.row(i), table.parent(order.row(i)) == left);
        }

        private String key(int row) {
            return Normalizer.normalize(table.name(row), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        }

        private void pair(int l, int r) {
            boolean folder = table.is(l, FileTable.FOLDER);
            if (!folder && !table.is(r, FileTable.FOLDER)) {
                then.add(of(l, r));
            } else if (folder != table.is(r, FileTable.FOLDER) || ((table.flags(l) | table.flags(r)) & (FileTable.CLOSED | FileTable.WHOLE)) != 0) {
                first.add(of(l, r));
                sum(l);
                sum(r);
            } else if (isOpen(l, r)) {
                deeper.add(of(l, r));
            }
        }

        private void one(int row, boolean left) {
            (table.is(row, FileTable.FOLDER) ? first : then).add(left ? of(row, NONE) : of(NONE, row));
            sum(row);
        }

        private void sum(int folder) {
            if (!table.is(folder, FileTable.FOLDER) || !table.is(folder, FileTable.READ | FileTable.CLOSED)) return;
            long bytes = 0, files = 0;
            for (int r = folder; r != NONE; ) {
                int f = table.flags(r), next = NONE;
                if ((f & FileTable.GONE) != 0) {
                    // Nobody goes into it.
                } else if ((f & FileTable.CLOSED) != 0) {
                    closed.add(folder);
                } else if ((f & FileTable.WHOLE) != 0) {
                    bytes += wholes.bytes(r);
                    files += wholes.files(r);
                    vaults.add(folder);
                } else if ((f & FileTable.FOLDER) != 0) {
                    next = table.first(r);
                } else {
                    files++;
                    if ((f & FileTable.LINK) == 0) bytes += Math.max(0, table.size(r));
                }
                while (next == NONE && r != folder && r != NONE) {
                    next = table.next(r);
                    if (next == NONE) r = table.parent(r);
                }
                r = next;
            }
            sums.put(folder, new Analysis.Sum(bytes, files));
        }
    }
}
