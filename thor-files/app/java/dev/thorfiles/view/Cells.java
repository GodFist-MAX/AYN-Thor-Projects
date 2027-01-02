package dev.thorfiles.view;

import java.util.Arrays;
import java.util.BitSet;

/** Keeps the cells of a sheet close together in memory, because a million of them as single texts would fill it. */
final class Cells extends Sheet {
    /** More cells and more text than this aren't shown. */
    static final int MOST_CELLS = 2_500_000, MOST_ROWS = 1_100_000;
    static final long MOST_TEXT = 100_000_000;
    private static final int BLOCK = 1 << 18;

    /** Texts one behind the other, shared by all sheets of a file. */
    static final class Texts {
        private char[][] blocks = new char[4][];
        private int used;
        private int in = BLOCK;
        private long all;

        /** Where the text is now; -1 if there is no more room. */
        long put(String s) {
            int n = Math.min(s.length(), 32_767);
            if (n == 0) return 0;
            if (all + n > MOST_TEXT) return -1;
            if (in + n > BLOCK) {
                if (used == blocks.length) blocks = Arrays.copyOf(blocks, used * 2);
                blocks[used++] = new char[BLOCK];
                in = 0;
            }
            s.getChars(0, n, blocks[used - 1], in);
            long at = (long) (used - 1) << 34 | (long) in << 16 | n;
            in += n;
            all += n;
            return at;
        }

        String get(long at) {
            int n = (int) (at & 0xFFFF);
            return n == 0 ? "" : new String(blocks[(int) (at >> 34)], (int) (at >> 16) & BLOCK - 1, n);
        }
    }

    private final Texts texts;
    private int[] starts = new int[64], columnOf = new int[64];
    private long[] at = new long[64];
    private byte[] looks = new byte[64];
    private int count, rows, columns, lastColumn = -1;
    private final BitSet hiddenRows = new BitSet(), hiddenColumns = new BitSet();
    /** The rows and columns that are shown, if some are hidden. */
    private int[] shownRows, shownColumns;
    private float[] widths = {};
    boolean hides;

    Cells(Texts texts) {
        this.texts = texts;
    }

    /** Cells have to come from left to right and from top to bottom. Others are left out. False if there is no more room. */
    boolean put(int row, int column, String text, int look) {
        if (row < 0 || column < 0 || row < rows - 1 || row == rows - 1 && column <= lastColumn) return true;
        if (row >= MOST_ROWS || column >= MOST_COLUMNS) {
            cut = true;
            return true;
        }
        if (text.isEmpty()) return true;
        long where = count < MOST_CELLS ? texts.put(text) : -1;
        return put(row, column, where, look);
    }

    boolean put(int row, int column, long where, int look) {
        if (where == 0) return true;
        if (where < 0 || count >= MOST_CELLS) {
            cut = true;
            return false;
        }
        if (row < 0 || column < 0 || row < rows - 1 || row == rows - 1 && column <= lastColumn || row >= MOST_ROWS || column >= MOST_COLUMNS) return true;
        if (row >= rows) {
            if (row + 1 >= starts.length) starts = Arrays.copyOf(starts, Math.max(starts.length * 2, row + 2));
            while (rows <= row) starts[rows++] = count;
        }
        if (count == columnOf.length) {
            columnOf = Arrays.copyOf(columnOf, count * 2);
            at = Arrays.copyOf(at, count * 2);
            looks = Arrays.copyOf(looks, count * 2);
        }
        columnOf[count] = column;
        at[count] = where;
        looks[count++] = (byte) look;
        lastColumn = column;
        columns = Math.max(columns, column + 1);
        return true;
    }

    void width(int from, int to, float width) {
        to = Math.min(to, MOST_COLUMNS - 1);
        if (from < 0 || from > to) return;
        // A width for all columns to the right of the last one would only cost room.
        if (to >= widths.length) widths = Arrays.copyOf(widths, to + 1);
        Arrays.fill(widths, from, to + 1, width);
    }

    void hideColumns(int from, int to) {
        if (from >= 0 && from <= to) hiddenColumns.set(from, Math.min(to, MOST_COLUMNS - 1) + 1);
    }

    void hideRow(int row) {
        if (row >= 0 && row < MOST_ROWS) hiddenRows.set(row);
    }

    void join(int row, int column, int high, int wide) {
        if (high * (long) wide > 1 && joined.size() < 50_000) joined.add(new Joined(row, column, high, wide));
    }

    /** All cells are there. */
    void done() {
        starts = Arrays.copyOf(starts, rows + 1);
        starts[rows] = count;
        columnOf = Arrays.copyOf(columnOf, count);
        at = Arrays.copyOf(at, count);
        looks = Arrays.copyOf(looks, count);
        shownRows = shown(hiddenRows, rows);
        shownColumns = shown(hiddenColumns, columns);
        if (shownRows != null || shownColumns != null) {
            hides = true;
            frozenRows = place(shownRows, frozenRows);
            frozenColumns = place(shownColumns, frozenColumns);
            for (int i = 0; i < joined.size(); i++) {
                Joined j = joined.get(i);
                int r = place(shownRows, j.row), c = place(shownColumns, j.column);
                joined.set(i, new Joined(r, c, place(shownRows, j.row + j.high) - r, place(shownColumns, j.column + j.wide) - c));
            }
            joined.removeIf(j -> j.high <= 0 || j.wide <= 0);
        }
    }

    private static int[] shown(BitSet hidden, int n) {
        int gone = hidden.get(0, n).cardinality();
        if (gone == 0) return null;
        int[] out = new int[n - gone];
        for (int i = 0, k = 0; i < n; i++) if (!hidden.get(i)) out[k++] = i;
        return out;
    }

    /** How many of the shown ones are in front of this one. */
    private static int place(int[] shown, int at) {
        if (shown == null) return at;
        int i = Arrays.binarySearch(shown, at);
        return i < 0 ? -i - 1 : i;
    }

    private int find(int row, int column) {
        if (shownRows != null) row = shownRows[row];
        if (shownColumns != null) column = shownColumns[column];
        if (row >= rows) return -1;
        return Arrays.binarySearch(columnOf, starts[row], starts[row + 1], column);
    }

    @Override
    public int rows() {
        return shownRows == null ? rows : shownRows.length;
    }

    @Override
    public int columns() {
        return shownColumns == null ? columns : shownColumns.length;
    }

    @Override
    public int number(int row) {
        return (shownRows == null ? row : shownRows[row]) + 1;
    }

    @Override
    public String label(int column) {
        return letters(shownColumns == null ? column : shownColumns[column]);
    }

    @Override
    public String text(int row, int column) {
        int i = find(row, column);
        return i < 0 ? "" : texts.get(at[i]);
    }

    @Override
    public int look(int row, int column) {
        int i = find(row, column);
        return i < 0 ? 0 : looks[i];
    }

    @Override
    public float width(int column) {
        if (shownColumns != null) column = shownColumns[column];
        return column < widths.length ? widths[column] : 0;
    }
}
