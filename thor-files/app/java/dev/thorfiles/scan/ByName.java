package dev.thorfiles.scan;

/** Puts the rows of a table in the order of their names, as in the panes. Each thread needs its own. */
final class ByName implements Ranking.Tie {
    private final FileTable table;
    private char[] one = new char[256], other = new char[256];

    ByName(FileTable table) {
        this.table = table;
    }

    /** What decides most comparisons, the smallest one first. */
    long start(int row) {
        return Natural.start(one, folded(row, true));
    }

    @Override
    public int compare(int a, int b) {
        int c = names(a, b);
        return c != 0 ? c : Integer.compare(a, b);
    }

    /** Whether both have the same name, except for case and accents. */
    boolean alike(int a, int b) {
        return Natural.compare(one, folded(a, true), other, folded(b, false)) == 0;
    }

    private int names(int a, int b) {
        int c = Natural.compare(one, folded(a, true), other, folded(b, false));
        return c != 0 ? c : table.name(a).compareTo(table.name(b));
    }

    /**
     * For two files with the same content: the one that looks more like the original comes first, which is "a.jpg" and not
     * "a (1).jpg". With the same name, it is the one that lies less deep.
     */
    int original(int a, int b) {
        int c = Integer.compare(table.length(a), table.length(b));
        if (c == 0) c = names(a, b);
        if (c == 0) c = Integer.compare(depth(a), depth(b));
        if (c != 0) return c;
        for (int x, y; (x = table.parent(a)) != (y = table.parent(b)); b = y) a = x;
        return compare(a, b);
    }

    private int depth(int row) {
        int deep = 0;
        while ((row = table.parent(row)) != FileTable.NONE) deep++;
        return deep;
    }

    private int folded(int row, boolean first) {
        char[] into = first ? one : other;
        if (into.length < table.longest()) {
            into = new char[table.longest() + 256];
            if (first) one = into;
            else other = into;
        }
        return table.folded(row, into);
    }
}
