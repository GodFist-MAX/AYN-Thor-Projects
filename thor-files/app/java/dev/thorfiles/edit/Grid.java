package dev.thorfiles.edit;

import java.util.Arrays;

/**
 * How one line stands in columns of equal width, cut into rows if it is longer than the view is wide. A row is cut
 * behind a space or a sign if there is one, and the rows after the first one start as far in as the line does.
 */
final class Grid {
    private static final String SIGNS = ",;:)]}>/\\|&?=+-";

    private final int length, in;
    private final int[] starts;
    /** The column of each character, and the one behind the last. Null if there are no tabs. */
    private final int[] columns;

    private Grid(int length, int in, int[] starts, int[] columns) {
        this.length = length;
        this.in = in;
        this.starts = starts;
        this.columns = columns;
    }

    /** width: so many columns fit next to each other; 0 for no limit. tab: a tab goes on to the next multiple of it. */
    static Grid of(String s, int width, int tab) {
        int n = s.length();
        boolean tabs = s.indexOf('\t') >= 0;
        if (!tabs && (width == 0 || n <= width)) return new Grid(n, 0, new int[1], null);
        int[] columns = tabs ? new int[n + 1] : null, starts = new int[4];
        int rows = 1, in = 0;
        if (width > 0) {
            for (int i = 0; i < n && Syntax.space(s.charAt(i)); i++) in += s.charAt(i) == '\t' ? tab - in % tab : 1;
            // Far-in text would leave too little room.
            if (in > width / 2) in = 0;
        }
        int start = 0, cut = -1, col = 0;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            int w = c == '\t' ? tab - col % tab : 1;
            // Spaces at the end may stick out. Nobody sees them, and the next row starts with text.
            if (width > 0 && col + w > width && !Syntax.space(c) && i > start) {
                start = cut > start ? cut : i;
                if (rows == starts.length) starts = Arrays.copyOf(starts, rows * 2);
                starts[rows++] = start;
                col = in;
                cut = -1;
                i = start - 1;
                continue;
            }
            if (tabs) columns[i] = col;
            col += w;
            if (Syntax.space(c) || SIGNS.indexOf(c) >= 0) cut = i + 1;
        }
        if (tabs) columns[n] = col;
        return new Grid(n, in, Arrays.copyOf(starts, rows), columns);
    }

    int rows() {
        return starts.length;
    }

    int start(int row) {
        return starts[row];
    }

    int end(int row) {
        return row + 1 < starts.length ? starts[row + 1] : length;
    }

    /** The row that a place is in. Where a row is cut, it is the later one. */
    int row(int at) {
        int i = Arrays.binarySearch(starts, at);
        return i >= 0 ? i : -i - 2;
    }

    /** The column of a place within its row, or of the end of the row if the place is right behind it. */
    int column(int at, int row) {
        int start = starts[row];
        if (at == end(row) && at > start) return columns == null || row + 1 < starts.length ? column(at - 1, row) + 1 : columns[at];
        return columns != null ? columns[at] : at - start + (row > 0 ? in : 0);
    }

    /** The place that is nearest to a column, which may lie between two. */
    int at(int row, float column) {
        int low = starts[row], high = end(row);
        // At the end of a row that goes on, the caret stands in front of its last character.
        if (row + 1 < starts.length) high--;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if ((column(mid, row) + column(mid + 1, row)) / 2f <= column) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    /** The columns that a row takes. */
    int width(int row) {
        return column(end(row), row);
    }
}
