package dev.thorfiles.edit;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What the keys do in a text, apart from just adding characters: new lines start where they should, lines move, brackets match. */
public final class Typing {
    /** How far in a block starts: one tab, or some spaces. */
    public static final class Indent {
        public final boolean tabs;
        /** Columns that one step takes. */
        public final int size;

        public Indent(boolean tabs, int size) {
            this.tabs = tabs;
            this.size = size;
        }

        String one() {
            return tabs ? "\t" : " ".repeat(size);
        }

        /** Finds out what a text uses: most of its steps from one line to the next one further in. */
        public static Indent guess(Rope text) {
            Rope.Lines lines = new Rope.Lines(text, 0, 200);
            int tabs = 0, before = 0;
            int[] steps = new int[9];
            for (int i = 0; i < 2000; i++) {
                String l = lines.next();
                if (l == null) break;
                int n = Syntax.spaces(l, 0, l.length());
                if (n == l.length()) continue;
                if (l.charAt(0) == '\t') {
                    tabs++;
                    continue;
                }
                // The stars of a comment stand one column further in.
                if (l.charAt(n) != '*') {
                    int step = Math.abs(n - before);
                    if (step > 1 && step < 9) steps[step]++;
                    before = n;
                }
            }
            int best = 0, sum = 0;
            for (int i = 2; i < 9; i++) {
                sum += steps[i];
                if (steps[i] > steps[best]) best = i;
            }
            if (tabs > sum) return new Indent(true, 4);
            return new Indent(false, best == 0 ? 4 : best);
        }
    }

    private static final int MOST_LINES = 200_000;

    private final TextDoc doc;
    private final Syntax syntax;
    private Indent indent;
    private Runnable unreadable;

    public Typing(TextDoc doc, Syntax syntax) {
        this.doc = doc;
        this.syntax = syntax;
        indent = Indent.guess(doc.text());
    }

    public Indent indent() {
        return indent;
    }

    public void setIndent(Indent i) {
        indent = i;
    }

    // ---------- adding ----------

    /** What the user typed takes the place of the selection. A closing bracket at the start of a line moves out. */
    public void type(String s) {
        int from = doc.from(), to = doc.to();
        if (s.length() == 1 && "}])".contains(s)) {
            Rope t = doc.text();
            int line = t.lineAt(from), start = t.lineStart(line);
            if (from > start && from - start < 400) {
                String before = t.text(start, from);
                if (Syntax.spaces(before, 0, before.length()) == before.length()) {
                    String want = openLine(from, s.charAt(0));
                    if (want != null && !want.equals(before)) {
                        doc.replace(start, to, want + s, TextDoc.Kind.OTHER);
                        return;
                    }
                }
            }
        }
        doc.replace(from, to, s, TextDoc.Kind.TYPE);
    }

    /** How the line starts that has the opening bracket; null if it isn't near. */
    private String openLine(int at, char close) {
        char open = close == '}' ? '{' : close == ']' ? '[' : '(';
        Rope t = doc.text();
        int from = Math.max(0, at - 100_000), depth = 0;
        String s = t.text(from, at);
        for (int i = s.length() - 1; i >= 0; i--) {
            char c = s.charAt(i);
            if (c == close) depth++;
            if (c == open && depth-- == 0) return start(t, t.lineAt(from + i));
        }
        return null;
    }

    private static String start(Rope t, int line) {
        int from = t.lineStart(line);
        String s = t.text(from, Math.min(t.lineEnd(line), from + 400));
        return s.substring(0, Syntax.spaces(s, 0, s.length()));
    }

    /** A new line that starts as far in as it should. */
    public void newLine() {
        Rope t = doc.text();
        int from = doc.from(), to = doc.to(), line = t.lineAt(from), start = t.lineStart(line);
        if (from - start > 20_000) {
            doc.replace(from, to, "\n", TextDoc.Kind.OTHER);
            return;
        }
        String before = t.text(start, from);
        String lead = before.substring(0, Syntax.spaces(before, 0, before.length()));
        String said = before.trim();
        String more = "", behind = "";
        int end = to;
        String item = item(said);
        if (item != null) {
            if (item.equals(said + " ") || item.equals(said)) {
                // A second new line ends the list.
                doc.replace(start, to, "", TextDoc.Kind.OTHER);
                return;
            }
            more = next(item);
        } else if ("/*".equals(syntax.open) && said.startsWith("/*") && !said.contains("*/")) {
            more = " * ";
        } else if ("/*".equals(syntax.open) && (said.equals("*") || said.startsWith("* ") && !said.endsWith("*/"))) {
            more = "* ";
        } else if (goesDeeper(said)) {
            more = indent.one();
            char last = said.charAt(said.length() - 1), next = to < t.length() ? t.charAt(to) : 0;
            if (last == '{' && next == '}' || last == '(' && next == ')' || last == '[' && next == ']') behind = "\n" + lead;
        }
        if (behind.isEmpty() && !said.isEmpty()) {
            // Spaces behind the caret would stand in front of the text of the new line.
            int lineEnd = t.lineEnd(t.lineAt(to));
            while (end < lineEnd && (t.charAt(end) == ' ' || t.charAt(end) == '\t')) end++;
        }
        doc.replace(from, end, "\n" + lead + more + behind, TextDoc.Kind.OTHER);
        if (!behind.isEmpty()) doc.moveTo(doc.caret() - doc.end().text.length() - lead.length());
    }

    private boolean goesDeeper(String said) {
        if (said.isEmpty()) return false;
        String code = said;
        if (syntax.comment != null) {
            int c = code.indexOf(syntax.comment);
            if (c == 0) return false;
            if (c > 0 && !code.substring(0, c).contains("\"") && !code.substring(0, c).contains("'")) code = code.substring(0, c).trim();
        }
        for (String w : syntax.deeper.split(" ")) {
            if (w.isEmpty() || !code.endsWith(w)) continue;
            if (!Syntax.letter(w.charAt(0)) || code.length() == w.length() || !Syntax.letter(code.charAt(code.length() - w.length() - 1))) return true;
        }
        if (syntax.starters.isEmpty() || code.endsWith("end")) return false;
        int n = 0;
        while (n < code.length() && Syntax.letter(code.charAt(n))) n++;
        String first = code.substring(0, n);
        for (String w : syntax.starters.split(" ")) if (w.equals(first)) return !w.equals("local") || code.startsWith("local function");
        return false;
    }

    /** The start of an item in a list: "- ", "3. ". */
    private String item(String said) {
        if (!(syntax instanceof Markdown)) return null;
        int i = 0;
        while (i < said.length() && i < 9 && Character.isDigit(said.charAt(i))) i++;
        if (i == 0 && !said.isEmpty() && "-*+>".indexOf(said.charAt(0)) >= 0) i = 1;
        else if (i > 0 && i < said.length() && (said.charAt(i) == '.' || said.charAt(i) == ')')) i++;
        else return null;
        if (i == said.length()) return said.length() == 1 ? said : null;
        if (said.charAt(i) != ' ') return null;
        String box = said.startsWith("[ ] ", i + 1) || said.startsWith("[x] ", i + 1) ? said.substring(i + 1, i + 5) : "";
        return said.substring(0, i + 1) + box;
    }

    private static String next(String item) {
        int i = 0;
        while (i < item.length() && Character.isDigit(item.charAt(i))) i++;
        String rest = item.substring(i).replace("[x]", "[ ]");
        return i == 0 ? rest : Integer.parseInt(item.substring(0, i)) + 1 + rest;
    }

    /** Tab: lines move in if more than one is selected, otherwise the caret moves to the next step. */
    public void tab() {
        Rope t = doc.text();
        int first = t.lineAt(doc.from()), last = lastLine();
        if (first != last) {
            lines(first, last, (s, at, out) -> {
                if (!s.isEmpty()) out.add(at, at, indent.one());
            });
            return;
        }
        if (indent.tabs) {
            doc.replace(doc.from(), doc.to(), "\t", TextDoc.Kind.TYPE);
            return;
        }
        int start = t.lineStart(first), col = 0;
        String before = t.text(Math.max(start, doc.from() - 2000), doc.from());
        for (int i = 0; i < before.length(); i++) col += before.charAt(i) == '\t' ? indent.size - col % indent.size : 1;
        doc.replace(doc.from(), doc.to(), " ".repeat(indent.size - col % indent.size), TextDoc.Kind.TYPE);
    }

    /** The selected lines move out by one step. */
    public void untab() {
        lines(doc.text().lineAt(doc.from()), lastLine(), (s, at, out) -> {
            int n = 0;
            if (s.startsWith("\t")) n = 1;
            else while (n < indent.size && n < s.length() && s.charAt(n) == ' ') n++;
            if (n > 0) out.add(at, at + n, "");
        });
    }

    /** What to do instead of a change that would write bytes anew that can't be read, and so turn them into other ones. */
    public void onUnreadable(Runnable r) {
        unreadable = r;
    }

    /** Whether these characters can be written anew. */
    public boolean keeps(int from, int to) {
        if (!doc.text().unreadable(from, to)) return true;
        if (unreadable != null) unreadable.run();
        return false;
    }

    // ---------- whole lines ----------

    /** A selection that ends right at the start of a line doesn't mean that line. */
    private int lastLine() {
        Rope t = doc.text();
        int first = t.lineAt(doc.from()), last = t.lineAt(doc.to());
        return last > first && t.lineStart(last) == doc.to() ? last - 1 : last;
    }

    private interface Each {
        void line(String s, int at, Edits out);
    }

    private void lines(int first, int last, Each each) {
        Rope t = doc.text();
        last = Math.min(last, first + MOST_LINES);
        Edits e = new Edits();
        for (int i = first; i <= last; i++) {
            int at = t.lineStart(i);
            each.line(t.text(at, t.lineEnd(i)), at, e);
        }
        apply(e);
    }

    private void apply(Edits e) {
        if (e.count() == 0) return;
        boolean one = !doc.selected();
        int a = e.moved(doc.anchor(), one || doc.anchor() > doc.caret()), c = e.moved(doc.caret(), one || doc.caret() > doc.anchor());
        doc.edit(e, a, c);
    }

    /** Makes the selected lines a comment, or, if they all are one, text again. */
    public boolean comment() {
        Rope t = doc.text();
        int first = t.lineAt(doc.from()), last = Math.min(lastLine(), first + MOST_LINES);
        if (syntax.comment == null) {
            if (syntax.open == null) return false;
            return around(t, t.lineStart(first), t.lineEnd(last));
        }
        boolean all = true;
        int in = Integer.MAX_VALUE;
        boolean any = false;
        for (int i = first; i <= last; i++) {
            String s = t.text(t.lineStart(i), t.lineEnd(i));
            int n = Syntax.spaces(s, 0, s.length());
            if (n == s.length()) continue;
            any = true;
            in = Math.min(in, n);
            if (!s.startsWith(syntax.comment, n)) all = false;
        }
        boolean off = all && any, empty = !any;
        int col = empty ? 0 : in;
        lines(first, last, (s, at, out) -> {
            int n = Syntax.spaces(s, 0, s.length());
            if (off) {
                if (n == s.length()) return;
                int to = n + syntax.comment.length();
                if (to < s.length() && s.charAt(to) == ' ') to++;
                out.add(at + n, at + to, "");
            } else if (empty) {
                out.add(at + n, at + n, syntax.comment + " ");
            } else if (n < s.length()) {
                out.add(at + col, at + col, syntax.comment + " ");
            }
        });
        return true;
    }

    private boolean around(Rope t, int from, int to) {
        if (to - from > 1 << 20) return false;
        String s = t.text(from, to), in = s.trim();
        Edits e = new Edits();
        if (in.startsWith(syntax.open) && in.endsWith(syntax.close) && in.length() >= syntax.open.length() + syntax.close.length()) {
            int a = from + s.indexOf(syntax.open), b = from + s.lastIndexOf(syntax.close), n = syntax.open.length();
            e.add(a, a + n + (t.charAt(a + n) == ' ' && a + n < b ? 1 : 0), "");
            int c = b > e.to(0) && t.charAt(b - 1) == ' ' ? b - 1 : b;
            e.add(c, b + syntax.close.length(), "");
        } else {
            if (in.contains(syntax.close)) return false;
            int a = from + (in.isEmpty() ? 0 : s.indexOf(in)), b = a + in.length();
            e.add(a, a, syntax.open + " ");
            e.add(b, b, " " + syntax.close);
        }
        apply(e);
        return true;
    }

    /** Moves the selected lines over the one before or after them. */
    public boolean moveLines(boolean down) {
        Rope t = doc.text();
        int first = t.lineAt(doc.from()), last = lastLine();
        if (down ? last + 1 >= t.lines() : first == 0) return false;
        int from = t.lineStart(first), to = t.lineEnd(last);
        int other = down ? last + 1 : first - 1, a = t.lineStart(other), b = t.lineEnd(other);
        if (b - a > 1 << 20 || !keeps(a, b)) return false;
        String s = t.text(a, b);
        Edits e = new Edits();
        int by;
        if (down) {
            // The break in between goes along, so that a last line without one stays without one.
            String cut = t.text(to, a);
            e.add(from, from, s + cut);
            e.add(to, b, "");
            by = s.length() + cut.length();
        } else {
            String cut = t.text(b, from);
            e.add(a, from, "");
            e.add(to, to, cut + s);
            by = -(s.length() + cut.length());
        }
        doc.edit(e, doc.anchor() + by, doc.caret() + by);
        return true;
    }

    /** Puts the selected lines in once more, below themselves. */
    public void copyLines() {
        Rope t = doc.text();
        int first = t.lineAt(doc.from()), last = lastLine(), from = t.lineStart(first), to = t.lineEnd(last);
        if (!keeps(from, to)) return;
        String s = doc.end().text + t.text(from, to);
        doc.edit(new Edits().add(to, to, s), doc.anchor() + s.length(), doc.caret() + s.length());
    }

    public void deleteLines() {
        Rope t = doc.text();
        int first = t.lineAt(doc.from()), last = lastLine(), from = t.lineStart(first), to = last + 1 < t.lines() ? t.lineStart(last + 1) : t.length();
        if (to == t.length() && first > 0) from = t.lineEnd(first - 1);
        if (from == to) return;
        int col = doc.caret() - t.lineStart(t.lineAt(doc.caret()));
        doc.replace(from, to, "", TextDoc.Kind.OTHER);
        Rope after = doc.text();
        int line = Math.min(first, after.lines() - 1);
        doc.moveTo(Math.min(after.lineStart(line) + col, after.lineEnd(line)));
    }

    /** The whole lines of the selection, with the last break. Once more takes the next line too. */
    public void selectLines() {
        Rope t = doc.text();
        int first = t.lineAt(doc.from()), last = t.lineAt(doc.to());
        doc.select(t.lineStart(first), last + 1 < t.lines() ? t.lineStart(last + 1) : t.length());
    }

    /** Sorts the selected lines, or all of them if nothing is selected, by what they say. */
    public boolean sortLines() {
        int[] lines = toSort();
        if (!keeps(doc.text().lineStart(lines[0]), doc.text().lineEnd(lines[1]))) return false;
        Edits e = sorted(doc.text(), lines[0], lines[1], doc.end());
        if (e == null || e.count() == 0) return false;
        doc.edit(e, e.from(0), e.from(0) + e.with(0).length());
        return true;
    }

    /** The first and the last line that {@link #sortLines} is about. */
    public int[] toSort() {
        Rope t = doc.text();
        int last = t.lines() - 1;
        if (doc.selected()) return new int[]{t.lineAt(doc.from()), lastLine()};
        return new int[]{0, last > 0 && t.lineStart(last) == t.length() ? last - 1 : last};
    }

    /** Lines in order, as one change, or none if they are. Null if there are too many. Any thread may ask. */
    public static Edits sorted(Rope t, int first, int last, LineEnd end) {
        int from = t.lineStart(first), to = t.lineEnd(last);
        if (last - first > MOST_LINES || to - from > 32 << 20) return null;
        List<String> all = new ArrayList<>(last - first + 1);
        for (int i = first; i <= last; i++) all.add(t.text(t.lineStart(i), t.lineEnd(i)));
        List<String> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> {
            int c = a.compareToIgnoreCase(b);
            return c != 0 ? c : a.compareTo(b);
        });
        return sorted.equals(all) ? new Edits() : new Edits().add(from, to, String.join(end.text, sorted));
    }

    /** Takes away spaces and tabs at the ends of all lines. Gives how many lines had some. */
    public int trimEnds() {
        Edits e = trimmed(doc.text());
        apply(e);
        return e.count();
    }

    /** What {@link #trimEnds} changes. Any thread may ask. */
    public static Edits trimmed(Rope t) {
        Rope.Lines lines = new Rope.Lines(t, 0, Integer.MAX_VALUE);
        Edits e = new Edits();
        int i = 0;
        for (String s = lines.next(); s != null; s = lines.next()) {
            int n = s.length();
            while (n > 0 && (s.charAt(n - 1) == ' ' || s.charAt(n - 1) == '\t')) n--;
            if (n < s.length()) {
                int at = t.lineStart(i);
                e.add(at + n, at + s.length(), "");
            }
            i++;
        }
        return e;
    }

    /** Changes the letters of the selection, or of the word at the caret. */
    public void letters(boolean upper) {
        int from = doc.from(), to = doc.to();
        if (from == to) {
            int[] w = word(from);
            from = w[0];
            to = w[1];
        }
        if (from == to || to - from > 32 << 20) return;
        String s = doc.text().text(from, to), n = upper ? s.toUpperCase(Locale.getDefault()) : s.toLowerCase(Locale.getDefault());
        if (n.equals(s) || !keeps(from, to)) return;
        boolean back = doc.caret() < doc.anchor();
        int end = from + n.length();
        if (doc.selected()) doc.edit(new Edits().add(from, to, n), back ? end : from, back ? from : end);
        else doc.edit(new Edits().add(from, to, n), Math.min(doc.caret(), end), Math.min(doc.caret(), end));
    }

    // ---------- taking away ----------

    public void backspace(boolean word) {
        if (!doc.selected()) {
            int at = doc.caret(), from = word ? wordLeft(at) : back(at);
            if (from < at) doc.replace(from, at, "", TextDoc.Kind.DELETE);
        } else {
            doc.replace(doc.from(), doc.to(), "", TextDoc.Kind.OTHER);
        }
    }

    public void delete(boolean word) {
        if (!doc.selected()) {
            int at = doc.caret(), to = word ? wordRight(at) : right(at);
            if (to > at) doc.replace(at, to, "", TextDoc.Kind.DELETE);
        } else {
            doc.replace(doc.from(), doc.to(), "", TextDoc.Kind.OTHER);
        }
    }

    /** Backspace in the spaces that start a line goes back a whole step. */
    private int back(int at) {
        Rope t = doc.text();
        int start = t.lineStart(t.lineAt(at)), n = at - start;
        if (indent.tabs || n < indent.size || n > 400) return left(at);
        String s = t.text(start, at);
        for (int i = 0; i < n; i++) if (s.charAt(i) != ' ') return left(at);
        return at - (n % indent.size == 0 ? indent.size : n % indent.size);
    }

    // ---------- moving ----------

    private static final int AROUND = 64;

    /** One character to the left, as people see it: an emoji with its skin color is one. */
    public int left(int at) {
        Rope t = doc.text();
        if (at <= 0) return 0;
        char c = t.charAt(at - 1);
        if (c == '\n' || c == '\r') return TextDoc.snap(t, at - 1);
        int from = TextDoc.snap(t, Math.max(0, at - AROUND));
        String s = t.text(from, at);
        if (plain(s)) return at - 1;
        BreakIterator it = BreakIterator.getCharacterInstance();
        it.setText(s);
        int p = it.preceding(s.length());
        return p == BreakIterator.DONE ? from : from + p;
    }

    public int right(int at) {
        Rope t = doc.text();
        if (at >= t.length()) return t.length();
        if (t.charAt(at) == '\r' && at + 1 < t.length() && t.charAt(at + 1) == '\n') return at + 2;
        int to = TextDoc.snap(t, Math.min(t.length(), at + AROUND));
        String s = t.text(at, to);
        if (s.length() < 2 || s.charAt(0) < 0x300 && s.charAt(1) < 0x300) return at + 1;
        BreakIterator it = BreakIterator.getCharacterInstance();
        it.setText(s);
        int p = it.following(0);
        return p == BreakIterator.DONE ? to : at + p;
    }

    private static boolean plain(String s) {
        for (int i = Math.max(0, s.length() - 4); i < s.length(); i++) if (s.charAt(i) >= 0x300) return false;
        return true;
    }

    /** 0: space, 1: a break, 2: letters, 3: letters of a language without spaces, 4: the rest. */
    private static int type(char c) {
        if (c == '\n' || c == '\r') return 1;
        if (c == ' ' || c == '\t' || Character.isSpaceChar(c)) return 0;
        if (c < 0x80) return Syntax.letter(c) || c >= '0' && c <= '9' || c == '_' ? 2 : 4;
        if (c >= 0x0E00 && c < 0x0F00 || c >= 0x1000 && c < 0x10A0 || c >= 0x1780 && c < 0x1800 || c >= 0x3040 && c < 0xA000 && c != 0x30FB) return 3;
        return Character.isLetterOrDigit(c) || Character.getType(c) == Character.NON_SPACING_MARK || Character.getType(c) == Character.COMBINING_SPACING_MARK || Character.isSurrogate(c) ? 2 : 4;
    }

    public int wordLeft(int at) {
        Rope t = doc.text();
        if (at == 0) return 0;
        if (type(t.charAt(at - 1)) == 1) return TextDoc.snap(t, at - 1);
        int i = at, stop = Math.max(0, at - 10_000);
        while (i > stop && type(t.charAt(i - 1)) == 0) i--;
        if (i == stop || type(t.charAt(i - 1)) == 1) return i;
        return word(i - 1, i)[0];
    }

    public int wordRight(int at) {
        Rope t = doc.text();
        int n = t.length();
        if (at >= n) return n;
        if (type(t.charAt(at)) == 1) return right(at);
        int i = at, stop = Math.min(n, at + 10_000);
        if (type(t.charAt(at)) != 0) i = word(at, at)[1];
        while (i < stop && type(t.charAt(i)) == 0) i++;
        return i;
    }

    /** Where the word at a place starts and ends. Next to a word, it is that one; otherwise the signs or spaces there. */
    public int[] word(int at) {
        Rope t = doc.text();
        int right = at < t.length() ? type(t.charAt(at)) : 1, left = at > 0 ? type(t.charAt(at - 1)) : 1;
        if (right == 1 && left == 1) return new int[]{at, at};
        boolean takeLeft = right == 1 || right != 2 && right != 3 && (left == 2 || left == 3);
        return word(takeLeft ? at - 1 : at, at);
    }

    private int[] word(int i, int at) {
        Rope t = doc.text();
        int type = type(t.charAt(i)), from = i, to = i + 1, first = Math.max(0, i - 5000), last = Math.min(t.length(), i + 5000);
        while (from > first && type(t.charAt(from - 1)) == type) from--;
        while (to < last && type(t.charAt(to)) == type) to++;
        from = TextDoc.snap(t, from);
        if (type != 3) return new int[]{from, to};
        BreakIterator it = BreakIterator.getWordInstance();
        String s = t.text(from, to);
        it.setText(s);
        int b = it.following(i - from);
        if (b == BreakIterator.DONE) b = s.length();
        int a = it.previous();
        return new int[]{from + Math.max(0, a), from + b};
    }

    /** Home: first to where the text of the line starts, then to its very start. */
    public int home(int at) {
        Rope t = doc.text();
        int line = t.lineAt(at), start = t.lineStart(line), text = start + start(t, line).length();
        return at == text ? start : text;
    }

    // ---------- brackets ----------

    private static final String OPEN = "([{", CLOSE = ")]}";
    private static final int FAR_LINES = 3000, FAR = 60_000;

    /**
     * The bracket next to a place and the one that belongs to it; null if there is none near. What is in strings and
     * comments doesn't count.
     */
    public static int[] pair(Rope t, Highlighter colors, int at) {
        for (int i = at - 1; i <= at; i++) {
            if (i < 0 || i >= t.length()) continue;
            char c = t.charAt(i);
            int o = OPEN.indexOf(c), k = CLOSE.indexOf(c);
            if (o < 0 && k < 0) continue;
            int p = o >= 0 ? match(t, colors, i, c, CLOSE.charAt(o), 1) : match(t, colors, i, c, OPEN.charAt(k), -1);
            return p < 0 ? null : new int[]{i, p};
        }
        return null;
    }

    private static int match(Rope t, Highlighter colors, int at, char same, char other, int step) {
        int line = t.lineAt(at), depth = 0, seen = 0;
        Tokens k = new Tokens();
        boolean inText = false;
        for (int n = 0; n < FAR_LINES && line >= 0 && line < t.lines() && seen < FAR; n++, line += step) {
            int start = t.lineStart(line), end = t.lineEnd(line);
            if (end - start > Highlighter.LONG) return -1;
            String s = t.text(start, end);
            seen += s.length();
            boolean any = false;
            for (int i = 0; i < s.length() && !any; i++) any = s.charAt(i) == same || s.charAt(i) == other;
            if (!any) continue;
            colors.tokens(line, s, 0, true, k);
            int i = n == 0 ? at - start : step > 0 ? 0 : s.length() - 1;
            if (n == 0) inText = quoted(k.at(i));
            for (; i >= 0 && i < s.length(); i += step) {
                char c = s.charAt(i);
                if (c != same && c != other || quoted(k.at(i)) != inText) continue;
                depth += c == same ? 1 : -1;
                if (depth == 0) return start + i;
            }
            // A bracket in a string has its partner in the same line or none.
            if (inText) return -1;
        }
        return -1;
    }

    private static boolean quoted(int kind) {
        return kind == Tokens.STRING || kind == Tokens.COMMENT || kind == Tokens.ESCAPE;
    }
}
