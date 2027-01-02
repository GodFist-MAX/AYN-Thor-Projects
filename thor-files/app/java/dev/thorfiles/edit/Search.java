package dev.thorfiles.edit;

import dev.thorfiles.fs.Stop;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Finds and replaces text, as plain characters or as a regular expression. Works on a text that nobody changes. */
public final class Search {
    /** A place in the text. */
    public static final class Hit {
        public final int from, to;

        public Hit(int from, int to) {
            this.from = from;
            this.to = to;
        }
    }

    /** All places that were found, in order. */
    public static final class Hits {
        private int[] at = new int[64];
        private int count;
        /** There are more than were asked for. */
        public boolean more;

        void add(int from, int to) {
            if (2 * count == at.length) at = Arrays.copyOf(at, at.length * 2);
            at[2 * count] = from;
            at[2 * count++ + 1] = to;
        }

        public int count() {
            return count;
        }

        public int from(int i) {
            return at[2 * i];
        }

        public int to(int i) {
            return at[2 * i + 1];
        }

        /** The first one that doesn't start before a position; count() if there is none. */
        public int after(int position) {
            int low = 0, high = count;
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (at[2 * mid] < position) low = mid + 1;
                else high = mid;
            }
            return low;
        }
    }

    /** The expression is too complicated for this text. */
    public static final class TooHard extends RuntimeException {
        TooHard(Throwable cause) {
            super(cause);
        }
    }

    private interface Found {
        /** False to stop. */
        boolean at(int from, int to, Matcher m, int base);
    }

    /** Up to this length a regular expression sees the whole text, so that it can match any number of lines. */
    private static final int WHOLE = 1 << 20;
    /** In a larger text it sees this much at a time, and a bit more than the part in which a match may start. */
    private static final int WINDOW = 1 << 18, MORE = 1 << 15;

    private final boolean matchCase, words;
    private final String plain;
    private final char[] upper, lower;
    private final int[] skip;
    private final Pattern pattern;
    private final LineEnd end;

    private Search(String text, boolean matchCase, boolean words, boolean regex, LineEnd end) {
        this.matchCase = matchCase;
        this.words = words;
        this.end = end;
        if (regex) {
            pattern = Pattern.compile(words ? "\\b(?:" + breaks(text, end) + ")\\b" : breaks(text, end),
                    Pattern.MULTILINE | (matchCase ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
            plain = null;
            upper = lower = null;
            skip = null;
        } else {
            pattern = null;
            plain = end.in(text);
            int n = plain.length();
            upper = new char[n];
            lower = new char[n];
            skip = new int[256];
            Arrays.fill(skip, n);
            for (int i = 0; i < n; i++) {
                char c = plain.charAt(i);
                upper[i] = matchCase ? c : Character.toUpperCase(c);
                lower[i] = matchCase ? c : Character.toLowerCase(upper[i]);
                if (i < n - 1) {
                    // A few letters have more than two forms, such as the Kelvin sign; they count as their usual one.
                    skip[fold(c) & 255] = Math.min(skip[fold(c) & 255], n - 1 - i);
                }
            }
        }
    }

    /** Throws {@link PatternSyntaxException} for a wrong expression. text mustn't be empty. */
    public static Search of(String text, boolean matchCase, boolean words, boolean regex, LineEnd end) {
        if (text.isEmpty()) throw new IllegalArgumentException("nothing to look for");
        return new Search(text, matchCase, words, regex, end);
    }

    private char fold(char c) {
        return matchCase ? c : Character.toLowerCase(Character.toUpperCase(c));
    }

    /** In a file with Windows line breaks, \n in an expression stands for the whole break. */
    private static String breaks(String regex, LineEnd end) {
        if (end == LineEnd.LF) return regex;
        StringBuilder out = new StringBuilder();
        int set = 0;
        for (int i = 0; i < regex.length(); i++) {
            char c = regex.charAt(i);
            if (c == '\\' && i + 1 < regex.length()) {
                char d = regex.charAt(++i);
                if (d == 'Q') {
                    int to = regex.indexOf("\\E", i);
                    if (to < 0) to = regex.length();
                    out.append('\\').append(regex, i, to);
                    i = to - 1;
                } else if (d == 'n' && set == 0) {
                    out.append("(?:\\r\\n|\\n|\\r)");
                } else {
                    out.append(c).append(d);
                }
                continue;
            }
            if (c == '[') set++;
            if (c == ']' && set > 0) set--;
            out.append(c);
        }
        return out.toString();
    }

    // ---------- finding ----------

    /** The first hit that starts at a position or later; null if there is none. */
    public Hit next(Rope text, int from, Stop stop) {
        Hit[] hit = new Hit[1];
        run(text, from, text.length(), stop, (f, t, m, base) -> {
            hit[0] = new Hit(f, t);
            return false;
        });
        return hit[0];
    }

    /** The last hit that starts before a position; null if there is none. */
    public Hit previous(Rope text, int before, Stop stop) {
        Hit[] hit = new Hit[1];
        int step = WINDOW;
        for (int to = Math.min(before, text.length()); to > 0; ) {
            int from = Math.max(0, to - step);
            from = text.lineStart(text.lineAt(from));
            run(text, from, to, stop, (f, t, m, base) -> {
                hit[0] = new Hit(f, t);
                return true;
            });
            if (hit[0] != null || from == 0 || stop.stopped()) break;
            to = from;
            step = Math.min(step * 2, 1 << 23);
        }
        return hit[0];
    }

    public Hits all(Rope text, int most, Stop stop) {
        Hits hits = new Hits();
        run(text, 0, text.length() + 1, stop, (f, t, m, base) -> {
            if (hits.count == most) {
                hits.more = true;
                return false;
            }
            hits.add(f, t);
            return true;
        });
        return hits;
    }

    /** All hits in a short piece of text, such as the lines on the screen. */
    public Hits in(CharSequence piece) {
        Hits hits = new Hits();
        try {
            if (pattern == null) {
                char[] c = piece.toString().toCharArray();
                plain(c, c.length, 0, c.length, true, true, (f, t) -> {
                    hits.add(f, t);
                    return true;
                });
            } else {
                Matcher m = pattern.matcher(piece);
                while (m.find()) if (m.end() > m.start()) hits.add(m.start(), m.end());
            }
        } catch (StackOverflowError e) {
            return new Hits();
        }
        return hits;
    }

    /** Hands over the hits that start from a position up to, but not including, another one. */
    private void run(Rope text, int from, int to, Stop stop, Found out) {
        if (pattern == null) runPlain(text, from, to, stop, out);
        else runPattern(text, from, to, stop, out);
    }

    private interface PlainHit {
        boolean at(int from, int to);
    }

    private void runPlain(Rope text, int from, int to, Stop stop, Found out) {
        int n = plain.length(), length = text.length();
        // One more character on each side, to see where a word ends.
        char[] b = new char[WINDOW + n + 2];
        int start = Math.max(0, from - 1), have = 0, at = from;
        Rope.Walk walk = new Rope.Walk(text, start);
        Rope.Leaf leaf = walk.next();
        int in = start - walk.at;
        String s = leaf == null ? "" : leaf.once();
        boolean[] go = {true};
        while (go[0]) {
            if (stop.stopped()) return;
            while (leaf != null && have < b.length) {
                int k = Math.min(s.length() - in, b.length - have);
                s.getChars(in, in + k, b, have);
                have += k;
                in += k;
                if (in == s.length()) {
                    leaf = walk.next();
                    in = 0;
                    s = leaf == null ? "" : leaf.once();
                }
            }
            boolean last = start + have == length;
            int limit = Math.min(to - start, last ? have : have - n - 1);
            int base = start;
            int stopped = plain(b, have, at - start, limit, start == 0, last, (f, t) -> {
                if (!out.at(base + f, base + t, null, 0)) go[0] = false;
                return go[0];
            });
            if (last || start + limit >= to) return;
            at = Math.max(start + limit, start + stopped);
            int keep = Math.max(at - 1, start) - start;
            System.arraycopy(b, keep, b, 0, have - keep);
            have -= keep;
            start += keep;
        }
    }

    /** Looks for hits that start in b from a position up to limit. Gives the position behind the last one. */
    private int plain(char[] b, int have, int at, int limit, boolean first, boolean last, PlainHit out) {
        int n = plain.length();
        int i = at;
        while (i < limit && i + n <= have) {
            int k = n - 1;
            while (k >= 0 && (b[i + k] == lower[k] || b[i + k] == upper[k] || !matchCase && fold(b[i + k]) == lower[k])) k--;
            if (k < 0 && (!words || whole(b, have, i, i + n))) {
                if (!out.at(i, i + n)) return i + n;
                i += n;
            } else {
                i += skip[fold(b[i + n - 1]) & 255];
            }
        }
        return i;
    }

    private static boolean whole(char[] b, int have, int from, int to) {
        return !(from > 0 && word(b[from - 1]) && word(b[from])) && !(to < have && word(b[to]) && word(b[to - 1]));
    }

    static boolean word(char c) {
        return c == '_' || Character.isLetterOrDigit(c) || Character.isSurrogate(c);
    }

    private void runPattern(Rope text, int from, int to, Stop stop, Found out) {
        int length = text.length();
        if (length <= WHOLE) {
            pattern(text, 0, length, from, to, stop, out);
            return;
        }
        int at = from;
        while (at < to && at <= length) {
            if (stop.stopped()) return;
            int start = text.lineStart(text.lineAt(Math.max(0, at)));
            int mid = lineAfter(text, at + WINDOW);
            int finish = lineAfter(text, mid + MORE);
            at = pattern(text, start, finish, at, Math.min(to, mid == length ? length + 1 : mid), stop, out);
            if (at < 0 || mid == length) return;
            at = Math.max(at, mid);
        }
    }

    private static int lineAfter(Rope text, int at) {
        if (at >= text.length()) return text.length();
        int line = text.lineAt(at);
        if (line == text.breaks()) return text.length();
        int next = text.lineStart(line + 1);
        // One line can be as long as the file.
        return next - at > WINDOW ? TextDoc.snap(text, at) : next;
    }

    /** Gives the position behind the last hit, or -1 if it should stop. */
    private int pattern(Rope text, int start, int finish, int from, int to, Stop stop, Found out) {
        String s = text.text(start, finish);
        try {
            // On Android, every find(int) copies the whole text again, so the start is set once as a region.
            Matcher m = pattern.matcher(s).useTransparentBounds(true).useAnchoringBounds(false).region(from - start, s.length());
            int behind = from;
            while (m.find()) {
                int f = start + m.start(), t = start + m.end();
                if (f >= to) break;
                if (!out.at(f, t, m, start) || stop.stopped()) return -1;
                behind = t > f ? t : t + 1;
            }
            return Math.min(behind, finish + 1);
        } catch (StackOverflowError e) {
            throw new TooHard(e);
        }
    }

    // ---------- replacing ----------

    /** What one hit becomes. */
    public String replacement(Rope text, Hit hit, String with) {
        if (pattern == null) return end.in(with);
        int start = text.length() <= WHOLE ? 0 : text.lineStart(text.lineAt(hit.from));
        int finish = text.length() <= WHOLE ? text.length() : lineAfter(text, hit.to + MORE);
        Matcher m = pattern.matcher(text.text(start, finish));
        if (!m.find(hit.from - start) || m.start() != hit.from - start) return end.in(with);
        return expand(m, with);
    }

    /** All hits from one position to another, replaced. Hits that reach past the end stay as they are. */
    public Edits replaceAll(Rope text, int from, int to, String with, Stop stop) {
        Edits e = new Edits();
        String same = end.in(with);
        if (pattern != null) check(with);
        int[] last = {-1};
        run(text, from, to == text.length() ? to + 1 : to, stop, (f, t, m, base) -> {
            if (t > to || f == t && f == last[0]) return true;
            e.add(f, t, m == null ? same : expand(m, with));
            if ((e.count() & 4095) == 0) Room.check();
            last[0] = t;
            return true;
        });
        return e;
    }

    /** Throws {@link PatternSyntaxException} if the replacement names a group that isn't there. */
    public void check(String with) {
        if (pattern == null) return;
        int groups = pattern.matcher("").groupCount();
        for (int i = 0; i < with.length(); i++) {
            char c = with.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '$' && i + 1 < with.length() && digit(with.charAt(i + 1)) && with.charAt(i + 1) - '0' > groups) {
                throw new PatternSyntaxException("there is no group " + with.charAt(i + 1), with, i);
            }
        }
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    /** $1 and $0 stand for groups, \n and \t for a line break and a tab. */
    private String expand(Matcher m, String with) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < with.length(); i++) {
            char c = with.charAt(i);
            if (c == '\\' && i + 1 < with.length()) {
                char d = with.charAt(++i);
                if (d == 'n') out.append(end.text);
                else if (d == 't') out.append('\t');
                else if (d == '$' || d == '\\') out.append(d);
                else out.append(c).append(d);
            } else if (c == '$' && i + 1 < with.length() && digit(with.charAt(i + 1))) {
                int g = with.charAt(++i) - '0';
                // $12 is group 12 if there is one, else group 1 and a 2.
                while (i + 1 < with.length() && digit(with.charAt(i + 1)) && g * 10 + with.charAt(i + 1) - '0' <= m.groupCount()) {
                    g = g * 10 + with.charAt(++i) - '0';
                }
                if (m.group(g) != null) out.append(m.group(g));
            } else {
                out.append(c);
            }
        }
        return end.in(out);
    }
}
