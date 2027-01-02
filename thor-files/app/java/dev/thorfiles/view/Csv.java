package dev.thorfiles.view;

import dev.thorfiles.edit.Rope;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** A text with values between commas as a sheet. Only the rows on the screen are taken apart. */
final class Csv extends Sheet {
    /** A quote that isn't closed within this many letters is a letter like any other. */
    private static final int MOST_QUOTED = 1_000_000;
    private static final int MOST_ROWS = 20_000_000, KEPT = 400;

    private final Rope text;
    final char separator;
    private int[] starts = new int[1024];
    private int rows, columns;
    private final Map<Integer, String[]> kept = new LinkedHashMap<>(KEPT * 2, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, String[]> e) {
            return size() > KEPT;
        }
    };

    /** separator: 0 if it has to be found. */
    Csv(Rope text, char separator, Stop stop) throws IOException {
        this.text = text;
        int from = 0;
        String first = text.text(0, Math.min(text.length(), 40));
        if (first.regionMatches(true, 0, "sep=", 0, 4) && first.length() > 4) {
            // Excel writes its separator into a line of its own.
            if (separator == 0) separator = first.charAt(4);
            from = 5;
            while (from < first.length() && (first.charAt(from) == '\r' || first.charAt(from) == '\n')) from++;
        }
        this.separator = separator != 0 ? separator : find(text.text(0, Math.min(text.length(), 100_000)));
        rows(from, stop);
        if (rows > 1 && heads()) frozenRows = 1;
    }

    private static char find(String s) {
        char best = ',';
        double most = 0;
        for (char c : new char[]{',', ';', '\t', '|'}) {
            int lines = 0, inLine = 0, same = 0, last = -1;
            long all = 0;
            boolean quoted = false;
            for (int i = 0; i < s.length() && lines < 200; i++) {
                char x = s.charAt(i);
                if (x == '"') quoted = !quoted;
                else if (x == c && !quoted) inLine++;
                else if (x == '\n' && !quoted) {
                    if (last >= 0 && inLine == last && inLine > 0) same++;
                    last = inLine;
                    all += inLine;
                    lines++;
                    inLine = 0;
                }
            }
            if (lines == 0) all = inLine;
            // The true one is there equally often in each line.
            double score = (double) same / Math.max(1, lines - 1) * 1000 + Math.min(900, (double) all / Math.max(1, lines));
            if (all > 0 && score > most) {
                most = score;
                best = c;
            }
        }
        return best;
    }

    private void rows(int from, Stop stop) throws IOException {
        int n = text.length(), inRow = 1, quote = -1, opened = -1, closed = -1, at = from;
        boolean start = true;
        add(from);
        while (at < n) {
            stop.check();
            int end = Math.min(n, at + (1 << 16)), base = at;
            String s = text.text(at, end);
            int i = 0;
            for (; i < s.length(); i++) {
                char c = s.charAt(i);
                if (quote >= 0) {
                    if (c == '"') {
                        quote = -1;
                        closed = base + i + 1;
                    } else if (base + i - quote > MOST_QUOTED) break;
                } else if (c == '"' && start) {
                    quote = opened = base + i;
                    start = false;
                } else if (c == separator) {
                    inRow++;
                    start = true;
                } else if (c == '\n' || c == '\r' && !(i + 1 < s.length() ? s.charAt(i + 1) == '\n' : base + i + 1 < n && text.charAt(base + i + 1) == '\n')) {
                    columns = Math.max(columns, inRow);
                    inRow = 1;
                    start = true;
                    if (base + i + 1 < n) {
                        add(base + i + 1);
                        if (cut) return;
                    }
                } else if (c == '"' && base + i == closed) {
                    // Two quotes in a quoted value are one that belongs to it.
                    quote = opened;
                } else {
                    start = false;
                }
            }
            at = base + i;
            if (quote >= 0 && (i < s.length() || at >= n)) {
                // It never ends: back to it, as if it were a letter.
                at = quote + 1;
                quote = -1;
                closed = -1;
                start = false;
            }
        }
        columns = Math.min(MOST_COLUMNS, Math.max(columns, inRow));
    }

    private void add(int at) {
        if (rows >= MOST_ROWS) {
            cut = true;
            return;
        }
        if (rows == starts.length) starts = Arrays.copyOf(starts, rows * 2);
        starts[rows++] = at;
    }

    /** The first row names the columns if it has no number while the next ones do, or if all its values differ and are short. */
    private boolean heads() {
        int numbers = 0;
        for (String s : row(0)) {
            if (isNumber(s) || s.length() > 60) return false;
            if (s.isEmpty()) numbers++;
        }
        return numbers < Math.max(1, row(0).length / 2);
    }

    private String[] row(int row) {
        String[] r = kept.get(row);
        if (r != null) return r;
        int from = starts[row], to = row + 1 < rows ? starts[row + 1] : text.length();
        String s = text.text(from, Math.min(to, from + 4_000_000));
        int n = s.length();
        while (n > 0 && (s.charAt(n - 1) == '\n' || s.charAt(n - 1) == '\r')) n--;
        String[] out = new String[16];
        int count = 0, i = 0;
        while (i <= n && count < MOST_COLUMNS) {
            if (count == out.length) out = Arrays.copyOf(out, count * 2);
            int end = i < n && s.charAt(i) == '"' ? closing(s, i, n) : -1;
            if (end > 0) {
                int next = s.indexOf(separator, end);
                if (next < 0 || next > n) next = n;
                out[count++] = s.substring(i + 1, end - 1).replace("\"\"", "\"") + s.substring(end, next);
                i = next + 1;
            } else {
                int next = s.indexOf(separator, i);
                if (next < 0 || next > n) next = n;
                out[count++] = s.substring(i, next);
                i = next + 1;
            }
        }
        r = Arrays.copyOf(out, count);
        kept.put(row, r);
        return r;
    }

    /** Behind the quote that ends the value; -1 if there is none. */
    private static int closing(String s, int from, int n) {
        for (int i = from + 1; i < n; i++) {
            if (s.charAt(i) != '"') continue;
            if (i + 1 < n && s.charAt(i + 1) == '"') i++;
            else return i + 1;
        }
        return -1;
    }

    static boolean isNumber(String s) {
        int digits = 0, n = s.length();
        if (n == 0 || n > 40) return false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') digits++;
            else if ("+-.,%$\u20AC\u00A3 eE'\u00A0".indexOf(c) < 0) return false;
        }
        char first = s.charAt(0);
        return digits > 0 && first != 'e' && first != 'E' && first != ',';
    }

    @Override
    public int rows() {
        return rows;
    }

    @Override
    public int columns() {
        return columns;
    }

    @Override
    public String text(int row, int column) {
        String[] r = row(row);
        return column < r.length ? r[column] : "";
    }

    @Override
    public int look(int row, int column) {
        return (row < frozenRows ? BOLD : 0) | (isNumber(text(row, column).trim()) ? NUMBER : 0);
    }
}
