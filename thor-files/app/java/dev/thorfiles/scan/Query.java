package dev.thorfiles.scan;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** What somebody looks for. It never changes: each choice makes a new one. */
public final class Query {
    public enum What {
        ALL, FILES, FOLDERS
    }

    public enum By {
        /** What fits best comes first, and the newest of what fits equally well. */
        BEST,
        NAME,
        /** The newest first. */
        TIME,
        /** The largest first. */
        SIZE
    }

    public static final long NO_END = Long.MAX_VALUE;
    public static final Query ALL = new Query();

    private String name = "", inside = "";
    private boolean expression, hidden, unfinished, turned;
    private What what = What.ALL;
    private By by = By.BEST;
    private Set<Group> groups = Collections.emptySet();
    private long min, max = NO_END, from, until = NO_END;

    private Query() {
    }

    private Query change(Consumer<Query> how) {
        Query q = new Query();
        q.name = name;
        q.inside = inside;
        q.expression = expression;
        q.hidden = hidden;
        q.unfinished = unfinished;
        q.turned = turned;
        q.what = what;
        q.by = by;
        q.groups = groups;
        q.min = min;
        q.max = max;
        q.from = from;
        q.until = until;
        how.accept(q);
        return q;
    }

    /** Words that are all in the name, or a pattern with * and ? for the whole name. */
    public Query name(String text) {
        return change(q -> q.name = text);
    }

    /** Whether the name is asked for with a regular expression. */
    public Query expression(boolean is) {
        return change(q -> q.expression = is);
    }

    /** A text that is in the file. Folders and files without text don't count then. */
    public Query inside(String text) {
        return change(q -> q.inside = text);
    }

    public Query hidden(boolean too) {
        return change(q -> q.hidden = too);
    }

    /** Only files that were never finished. Otherwise they are always left out. All of them are hidden. */
    public Query unfinished(boolean is) {
        return change(q -> q.unfinished = is);
    }

    public Query what(What w) {
        return change(q -> q.what = w);
    }

    /** Only files of these groups, or none for all. */
    public Query groups(Collection<Group> g) {
        return change(q -> q.groups = g.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(EnumSet.copyOf(g)));
    }

    /** In bytes, both included. Folders have no size, so they only count with (0, NO_END). */
    public Query size(long least, long most) {
        return change(q -> {
            q.min = least;
            q.max = most;
        });
    }

    /** When it was changed last, both included. (0, NO_END) is any time, also one that isn't known. */
    public Query time(long first, long last) {
        return change(q -> {
            q.from = first;
            q.until = last;
        });
    }

    /** "turned" is the other way round. */
    public Query by(By order, boolean turned) {
        return change(q -> {
            q.by = order;
            q.turned = turned;
        });
    }

    public String name() {
        return name;
    }

    public boolean isExpression() {
        return expression;
    }

    public String inside() {
        return inside;
    }

    public boolean hidden() {
        return hidden;
    }

    public boolean unfinished() {
        return unfinished;
    }

    public What what() {
        return what;
    }

    public Set<Group> groups() {
        return groups;
    }

    public long min() {
        return min;
    }

    public long max() {
        return max;
    }

    public long from() {
        return from;
    }

    public long until() {
        return until;
    }

    public By by() {
        return by;
    }

    public boolean turned() {
        return turned;
    }

    /** Whether everything fits that isn't hidden. */
    public boolean isOpen() {
        return name.trim().isEmpty() && inside.trim().isEmpty() && what == What.ALL && groups.isEmpty() && !hasSize() && !hasTime() && !unfinished;
    }

    public boolean hasSize() {
        return min > 0 || max != NO_END;
    }

    public boolean hasTime() {
        return from > 0 || until != NO_END;
    }

    /** What is wrong with the expression, for the user, or null. */
    public String wrong() {
        try {
            if (expression) new Expression(name);
            return null;
        } catch (Expression.Bad e) {
            return e.getMessage();
        }
    }

    /** Where in this name is what was asked for, as pairs of places, from and to. Empty if it isn't in one place, as with "*.jpg". */
    public int[] marks(String name) {
        try {
            return new Sieve(null).marks(name);
        } catch (Expression.Bad e) {
            return new int[0];
        }
    }

    /** In a short text, and {@link #parse} reads it again. */
    public String save() {
        StringBuilder g = new StringBuilder();
        for (Group x : groups) g.append(g.length() == 0 ? "" : ",").append(x.name());
        String[] all = {
                "name", name, "expression", expression ? "1" : "", "inside", inside, "hidden", hidden ? "1" : "", "what", what.name(), "groups", g.toString(),
                "min", "" + min, "max", "" + max, "from", "" + from, "until", "" + until, "unfinished", unfinished ? "1" : "", "by", by.name(),
                "turned", turned ? "1" : ""
        };
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < all.length; i += 2) {
            s.append(i == 0 ? "" : "&").append(all[i]).append('=').append(URLEncoder.encode(all[i + 1], StandardCharsets.UTF_8));
        }
        return s.toString();
    }

    /** What can't be read is as in {@link #ALL}. */
    public static Query parse(String s) {
        Map<String, String> all = new HashMap<>();
        Query q = new Query();
        try {
            for (String pair : s == null ? new String[0] : s.split("&")) {
                int is = pair.indexOf('=');
                if (is > 0) all.put(pair.substring(0, is), URLDecoder.decode(pair.substring(is + 1), StandardCharsets.UTF_8));
            }
            if (!all.containsKey("turned")) return ALL;
            q.name = all.get("name");
            q.inside = all.get("inside");
            q.expression = !all.get("expression").isEmpty();
            q.hidden = !all.get("hidden").isEmpty();
            q.unfinished = !all.get("unfinished").isEmpty();
            q.turned = !all.get("turned").isEmpty();
            q.what = What.valueOf(all.get("what"));
            q.by = By.valueOf(all.get("by"));
            q.min = Long.parseLong(all.get("min"));
            q.max = Long.parseLong(all.get("max"));
            q.from = Long.parseLong(all.get("from"));
            q.until = Long.parseLong(all.get("until"));
            List<Group> g = new ArrayList<>();
            for (String x : all.get("groups").split(",")) if (!x.isEmpty()) g.add(Group.valueOf(x));
            return q.groups(g);
        } catch (IllegalArgumentException | NullPointerException e) {
            return ALL;
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Query && ((Query) o).save().equals(save());
    }

    @Override
    public int hashCode() {
        return save().hashCode();
    }

    @Override
    public String toString() {
        return save();
    }

    // Using it.

    /** How well a name fits. */
    private interface Names {
        /** 0 is best, and -1 means that it doesn't fit. */
        int rank(int row);

        /** Pairs of places in a name, from and to, with what was asked for. */
        int[] marks(String name);
    }

    /** Looks at one row after the other. Each thread needs its own. */
    final class Sieve {
        private final FileTable table;
        private final int never;
        private final Names names;
        private char[] s = new char[256];

        Sieve(FileTable table) throws Expression.Bad {
            this.table = table;
            never = FileTable.GONE | FileTable.TRASH | (hidden ? 0 : FileTable.HIDDEN);
            String t = Fold.of(name.trim());
            if (expression ? name.isEmpty() : t.isEmpty()) names = null;
            else if (expression) names = new ByExpression();
            else if (t.indexOf('*') >= 0 || t.indexOf('?') >= 0) names = new ByPattern(t.toCharArray());
            else names = new ByWords(t);
        }

        /** How well the row fits: 0 is best, and -1 means that it doesn't. Look at the table's rows() first. */
        int rank(int row) {
            int f = table.flags(row);
            if ((f & never) != 0 || (f & FileTable.PART) != 0 != unfinished || table.parent(row) == FileTable.NONE) return -1;
            boolean folder = (f & FileTable.FOLDER) != 0;
            if (what == What.FILES && folder || what == What.FOLDERS && !folder) return -1;
            if (!groups.isEmpty() && (folder || !groups.contains(Group.of(table.kind(row), (f & FileTable.GAMES) != 0)))) return -1;
            if (hasSize() && !(table.size(row) >= min && table.size(row) <= max)) return -1;
            if (hasTime() && !(table.time(row) >= from && table.time(row) <= until)) return -1;
            return names == null ? 0 : names.rank(row);
        }

        /** Where in this name is what was asked for, as pairs of places, in order. */
        int[] marks(String name) {
            return names == null ? new int[0] : names.marks(name);
        }

        private char[] room() {
            if (s.length < table.longest()) s = new char[table.longest() + 256];
            return s;
        }

        private final class ByWords implements Names {
            private final char[] all;
            private final List<char[]> words = new ArrayList<>();

            ByWords(String t) {
                String[] each = t.split("\\s+");
                all = String.join(" ", each).toCharArray();
                for (String w : each) words.add(w.toCharArray());
            }

            @Override
            public int rank(int row) {
                char[] s = room();
                int n = table.folded(row, s), at = best(s, n, all), k = all.length;
                if (at == 0) return n == k || s[k] == '.' && find(s, n, DOT, k + 1) < 0 ? 0 : 1;
                if (at > 0) return isStart(s, at) ? 2 : 3;
                if (words.size() == 1) return -1;
                int rank = 4;
                for (char[] w : words) {
                    at = best(s, n, w);
                    if (at < 0) return -1;
                    if (!isStart(s, at)) rank = 5;
                }
                return rank;
            }

            @Override
            public int[] marks(String name) {
                char[] s = Fold.of(name).toCharArray();
                int[] from = Fold.from(name);
                boolean[] on = new boolean[name.length() + 1];
                boolean whole = best(s, s.length, all) >= 0;
                for (char[] w : whole ? Collections.singletonList(all) : words) {
                    int at = best(s, s.length, w);
                    // A letter can become two. Then it is marked as well if only one of them fits.
                    if (at >= 0) for (int i = from[at]; i < Math.max(from[at + w.length], from[at + w.length - 1] + 1); i++) on[i] = true;
                }
                List<Integer> out = new ArrayList<>();
                for (int i = 0; i < on.length; i++) if (on[i] != (i > 0 && on[i - 1])) out.add(i);
                return out.stream().mapToInt(i -> i).toArray();
            }

            /** Where a word is: if possible at the start of one, else the first place. */
            private int best(char[] s, int n, char[] w) {
                int first = find(s, n, w, 0);
                for (int at = first; at >= 0; at = find(s, n, w, at + 1)) if (isStart(s, at)) return at;
                return first;
            }
        }

        private final class ByPattern implements Names {
            private final char[] p;

            ByPattern(char[] p) {
                this.p = p;
            }

            @Override
            public int rank(int row) {
                char[] s = room();
                int n = table.folded(row, s), star = -1, back = 0, at = 0, i = 0;
                while (i < n) {
                    char c = at < p.length ? p[at] : 0;
                    if (c == '*') {
                        star = at++;
                        back = i;
                    } else if (at < p.length && (c == '?' || c == s[i])) {
                        at++;
                        i++;
                    } else if (star >= 0) {
                        // The star takes one more character, and the rest is tried again.
                        at = star + 1;
                        i = ++back;
                    } else {
                        return -1;
                    }
                }
                while (at < p.length && p[at] == '*') at++;
                return at == p.length ? 0 : -1;
            }

            @Override
            public int[] marks(String name) {
                return new int[0];
            }
        }

        private final class ByExpression implements Names {
            private final Expression.Finder finder;

            ByExpression() throws Expression.Bad {
                finder = new Expression(Normalizer.normalize(name, Normalizer.Form.NFC)).new Finder();
            }

            @Override
            public int rank(int row) {
                char[] s = room();
                int n = table.letters(row, s);
                // A letter and its accent can be two characters. They have to look the same as one.
                for (int i = 0; i < n; i++) {
                    if (s[i] < 0x300) continue;
                    String one = Normalizer.normalize(new String(s, 0, n), Normalizer.Form.NFC);
                    return finder.in(one.toCharArray(), one.length()) ? 0 : -1;
                }
                return finder.in(s, n) ? 0 : -1;
            }

            @Override
            public int[] marks(String name) {
                int[] at = finder.where(name);
                return at == null ? new int[0] : at;
            }
        }
    }

    private static final char[] DOT = {'.'};

    private static int find(char[] s, int n, char[] w, int from) {
        int last = n - w.length;
        for (int i = from; i <= last; i++) {
            if (s[i] != w[0]) continue;
            int k = 1;
            while (k < w.length && s[i + k] == w[k]) k++;
            if (k == w.length) return i;
        }
        return -1;
    }

    /** Whether a word starts here. In "mario64", the number is one as well. */
    private static boolean isStart(char[] s, int i) {
        return i == 0 || !Character.isLetterOrDigit(s[i - 1]) || Character.isDigit(s[i - 1]) != Character.isDigit(s[i]);
    }
}
