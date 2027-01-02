package dev.thorfiles.scan;

/** The order of names that the panes have as well, for folded ones: "file 2" comes before "file 10". */
final class Natural {
    /** For a sign, its place among the signs. They come before the digits, and the digits before the letters. */
    private static final int[] CODES = new int[128];
    private static final int DIGITS = 67, LETTERS = 101, OTHERS = 127;

    static {
        int signs = 1;
        for (int c = 0; c < 128; c++) if (!Character.isLetterOrDigit(c)) CODES[c] = c == ' ' ? 1 : ++signs;
        for (int c = 'a'; c <= 'z'; c++) CODES[c] = LETTERS + c - 'a';
    }

    private Natural() {
    }

    static int compare(char[] a, int n, char[] b, int m) {
        return compare(a, 0, n, b, 0, m);
    }

    private static int compare(char[] a, int i, int n, char[] b, int j, int m) {
        while (i < n && j < m) {
            char c = a[i], d = b[j];
            if (!isDigit(c) || !isDigit(d)) {
                if (c != d) return weight(c) - weight(d);
                i++;
                j++;
                continue;
            }
            int zi = i, zj = j;
            while (i < n && a[i] == '0') i++;
            while (j < m && b[j] == '0') j++;
            int si = i, sj = j;
            while (i < n && isDigit(a[i])) i++;
            while (j < m && isDigit(b[j])) j++;
            if (i - si != j - sj) return i - si - (j - sj);
            for (int k = 0; k < i - si; k++) if (a[si + k] != b[sj + k]) return a[si + k] - b[sj + k];
            if (si - zi == sj - zj) continue;
            // The same number with more zeros in front comes later, but only if nothing else differs.
            int rest = compare(a, i, n, b, j, m);
            return rest != 0 ? rest : si - zi - (sj - zj);
        }
        return n - i - (m - j);
    }

    /**
     * A number for the first few characters. Of two names, the one with the smaller number comes first. Only if both have
     * the same number, somebody has to compare the names.
     */
    static long start(char[] a, int n) {
        long key = 0;
        int room = 64;
        for (int i = 0; i < n && room > 0; ) {
            char c = a[i];
            if (isDigit(c)) {
                while (i < n && a[i] == '0') i++;
                int from = i;
                while (i < n && isDigit(a[i])) i++;
                int many = Math.min(i - from, 30);
                key |= (long) (DIGITS + many) << (room -= 8);
                if (many == 30) break;
                for (int k = from; k < i && room > 0; k++) key |= (long) (a[k] - '0' + 1) << (room -= 8);
            } else {
                i++;
                key |= (long) (c < 128 ? CODES[c] : OTHERS + (c >> 9)) << (room -= 8);
                // Several of these have the same code. So what follows says nothing.
                if (c > 127) break;
            }
        }
        return key >>> 1;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int weight(char c) {
        if (c == ' ') return 0;
        return c < 128 && !Character.isLetterOrDigit(c) ? 1 + c : 200 + c;
    }
}
