package dev.thorfiles.view;

import java.util.ArrayList;
import java.util.List;

/** One table of values, as large as it is in the file. Only what is on the screen is asked for. */
public abstract class Sheet {
    /** What a cell is or how it looks. */
    public static final int NUMBER = 1, BOLD = 2, CENTER = 4, END = 8, START = 16, WRONG = 32;
    /** The most columns that are shown. */
    public static final int MOST_COLUMNS = 16_384;

    public static final class Joined {
        public final int row, column, high, wide;

        Joined(int row, int column, int high, int wide) {
            this.row = row;
            this.column = column;
            this.high = high;
            this.wide = wide;
        }
    }

    public String name = "";
    /** So many rows and columns stay where they are while the rest moves. */
    public int frozenRows, frozenColumns;
    /** The cells that are one. Only the first of them has a text. */
    public final List<Joined> joined = new ArrayList<>();
    /** The sheet goes on, but it is too long. */
    public boolean cut;

    public abstract int rows();

    public abstract int columns();

    /** What the file calls this row. They aren't counted through if some are hidden. */
    public int number(int row) {
        return row + 1;
    }

    public String label(int column) {
        return letters(column);
    }

    /** Never null. */
    public abstract String text(int row, int column);

    public abstract int look(int row, int column);

    /** In letters of the usual size; 0 if the file says nothing. */
    public float width(int column) {
        return 0;
    }

    /** A, B … Z, AA, AB. */
    public static String letters(int column) {
        StringBuilder b = new StringBuilder();
        for (int c = column; c >= 0; c = c / 26 - 1) b.insert(0, (char) ('A' + c % 26));
        return b.toString();
    }
}
