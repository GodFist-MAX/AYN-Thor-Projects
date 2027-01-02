package dev.thorfiles.edit;

/** Markdown, with the colors of the language in its code blocks. */
final class Markdown extends Syntax {
    private static final int FENCE = 1, COMMENT = 2, FRONT = 3;

    Markdown() {
        super("Markdown");
        open = "<!--";
        close = "-->";
        deeper = "";
    }

    @Override
    State run(String s, int from, int to, State state, boolean more, Tokens out) {
        State st = state == null ? State.CLEAR : state;
        int i = spaces(s, from, to);
        if (st.kind == FENCE || st.kind == FRONT) {
            String t = s.substring(from, to).trim();
            if (from == 0 && t.startsWith(st.end) && t.replace(st.end.substring(0, 1), "").isEmpty()) {
                out.add(i, to, Tokens.META);
                return State.CLEAR;
            }
            if (st.inner == null) {
                out.add(from, to, Tokens.STRING);
                return st;
            }
            return new State(st.kind, 0, st.end, st.inner, st.inner.run(s, from, to, st.up, more, out));
        }
        if (st.kind == COMMENT) {
            int end = s.indexOf("-->", from);
            out.add(from, end < 0 ? to : end + 3, Tokens.COMMENT);
            if (end < 0) return st;
            inline(s, end + 3, to, out);
            return State.CLEAR;
        }
        if (from > 0) {
            inline(s, from, to, out);
            return State.CLEAR;
        }
        if (state == null && s.substring(0, to).trim().equals("---")) {
            out.add(0, to, Tokens.META);
            return new State(FRONT, 0, "---", Languages.named("YAML"), State.CLEAR);
        }
        if (at(s, i, to, "```") || at(s, i, to, "~~~")) {
            char c = s.charAt(i);
            int k = i;
            while (k < to && s.charAt(k) == c) k++;
            if (c == '~' || s.indexOf('`', k) < 0) {
                out.add(i, to, Tokens.META);
                String lang = s.substring(k, to).trim();
                int end = 0;
                while (end < lang.length() && !space(lang.charAt(end)) && lang.charAt(end) != '{' && lang.charAt(end) != ',') end++;
                Syntax in = Languages.byWord(lang.substring(0, end));
                return new State(FENCE, 0, s.substring(i, i + 3), in, State.CLEAR);
            }
        }
        if (i < to && s.charAt(i) == '#') {
            int k = i;
            while (k < to && s.charAt(k) == '#') k++;
            if (k - i <= 6 && (k == to || space(s.charAt(k)))) {
                out.add(i, to, Tokens.HEADING);
                int start = spaces(s, k, to), end = to;
                while (end > start && (s.charAt(end - 1) == '#' || space(s.charAt(end - 1)))) end--;
                if (end > start) out.name(start, end, s.substring(i, k));
                return State.CLEAR;
            }
        }
        if (at(s, i, to, "<!--")) {
            int end = s.indexOf("-->", i);
            out.add(i, end < 0 ? to : end + 3, Tokens.COMMENT);
            if (end < 0) return new State(COMMENT, 0, null, null, null);
            i = end + 3;
        }
        if (i < to && s.charAt(i) == '>') {
            out.add(i, i + 1, Tokens.KEYWORD);
            i++;
        }
        int k = spaces(s, i, to);
        if (k < to && "-*+".indexOf(s.charAt(k)) >= 0) {
            String t = s.substring(k, to).replace(" ", "");
            if (t.length() > 2 && t.replace(t.substring(0, 1), "").isEmpty()) {
                out.add(k, to, Tokens.META);
                return State.CLEAR;
            }
            if (k + 1 < to && space(s.charAt(k + 1))) {
                out.add(k, k + 1, Tokens.KEYWORD);
                i = k + 1;
                k = spaces(s, i, to);
                if (k + 2 < to && s.charAt(k) == '[' && s.charAt(k + 2) == ']') {
                    out.add(k, k + 3, Tokens.CONSTANT);
                    i = k + 3;
                }
            }
        } else {
            int d = k;
            while (d < to && digit(s.charAt(d))) d++;
            if (d > k && d + 1 < to && (s.charAt(d) == '.' || s.charAt(d) == ')') && space(s.charAt(d + 1))) {
                out.add(k, d + 1, Tokens.KEYWORD);
                i = d + 1;
            }
        }
        inline(s, i, to, out);
        return State.CLEAR;
    }

    private static void inline(String s, int i, int to, Tokens out) {
        while (i < to) {
            char c = s.charAt(i);
            int end;
            if (c == '\\') {
                i += 2;
            } else if (c == '`') {
                int n = 1;
                while (i + n < to && s.charAt(i + n) == '`') n++;
                end = s.indexOf(s.substring(i, i + n), i + n);
                if (end < 0 || end + n > to) {
                    i += n;
                    continue;
                }
                out.add(i, end + n, Tokens.STRING);
                i = end + n;
            } else if ((c == '*' || c == '_') && (c == '*' || i == 0 || !letter(s.charAt(i - 1)))) {
                int n = i + 1 < to && s.charAt(i + 1) == c ? 2 : 1;
                end = i + n < to && !space(s.charAt(i + n)) ? s.indexOf(s.substring(i, i + n), i + n + 1) : -1;
                if (end < 0 || end + n > to || space(s.charAt(end - 1))) {
                    i += n;
                    continue;
                }
                out.add(i, end + n, n == 2 ? Tokens.STRONG : Tokens.EMPHASIS);
                i = end + n;
            } else if (c == '[' || c == '!' && i + 1 < to && s.charAt(i + 1) == '[') {
                int close = s.indexOf(']', i);
                if (close < 0 || close + 1 >= to || s.charAt(close + 1) != '(' && s.charAt(close + 1) != '[' && s.charAt(close + 1) != ':') {
                    i++;
                    continue;
                }
                end = s.charAt(close + 1) == ':' ? to : s.indexOf(s.charAt(close + 1) == '(' ? ')' : ']', close + 2);
                if (end < 0 || end >= to) end = to - 1;
                out.add(i, close + 1, Tokens.STRONG);
                out.add(close + 1, end + 1, Tokens.LINK);
                i = end + 1;
            } else if (at(s, i, to, "https://") || at(s, i, to, "http://")) {
                end = i;
                while (end < to && !space(s.charAt(end)) && ")>]\"".indexOf(s.charAt(end)) < 0) end++;
                out.add(i, end, Tokens.LINK);
                i = end;
            } else if (c == '<' && i + 1 < to && (letter(s.charAt(i + 1)) || s.charAt(i + 1) == '/')) {
                end = s.indexOf('>', i);
                if (end < 0 || end >= to) {
                    i++;
                    continue;
                }
                out.add(i, end + 1, Tokens.TAG);
                i = end + 1;
            } else {
                i++;
            }
        }
    }
}
