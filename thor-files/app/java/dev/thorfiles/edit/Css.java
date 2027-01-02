package dev.thorfiles.edit;

/** CSS, SCSS and Less. */
final class Css extends Syntax {
    private static final int COMMENT = 1, RULE = 2;

    private final boolean more;

    /** more: with // comments, variables and rules inside of rules. */
    Css(String name, boolean more) {
        super(name);
        this.more = more;
        open = "/*";
        close = "*/";
        if (more) comment = "//";
    }

    @Override
    State run(String s, int from, int to, State state, boolean cut, Tokens out) {
        State st = state == null ? State.CLEAR : state;
        int i = from;
        boolean value = st.kind == RULE && st.end != null;
        while (i < to) {
            if (st.kind == COMMENT) {
                int end = s.indexOf("*/", i);
                boolean over = end >= 0 && end + 2 <= to;
                end = over ? end + 2 : to;
                out.add(i, end, Tokens.COMMENT);
                i = end;
                if (over) st = st.up;
                continue;
            }
            int depth = st.kind == RULE ? st.n : 0;
            char c = s.charAt(i);
            if (at(s, i, to, "/*")) {
                out.add(i, i + 2, Tokens.COMMENT);
                i += 2;
                st = new State(COMMENT, 0, null, null, st);
            } else if (more && at(s, i, to, "//") && (i == 0 || s.charAt(i - 1) != ':')) {
                out.add(i, to, Tokens.COMMENT);
                i = to;
            } else if (c == '{') {
                st = new State(RULE, Math.min(depth + 1, 99), null, null, null);
                value = false;
                i++;
            } else if (c == '}') {
                st = depth > 1 ? new State(RULE, depth - 1, null, null, null) : State.CLEAR;
                value = false;
                i++;
            } else if (c == ';') {
                if (depth > 0) st = new State(RULE, depth, null, null, null);
                value = false;
                i++;
            } else if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < to && s.charAt(end) != c) end += s.charAt(end) == '\\' ? 2 : 1;
                end = Math.min(to, end + 1);
                out.add(i, end, Tokens.STRING);
                i = end;
            } else if (c == '@' || c == '$') {
                int end = word(s, i + 1, to);
                boolean variable = c == '$' || !value && depth > 0 && end < to && s.charAt(end) == ':' || value;
                out.add(i, end, variable ? Tokens.VARIABLE : Tokens.KEYWORD);
                i = end;
                if (c == '$' && end < to && s.charAt(end) == ':') value = true;
            } else if (c == '#' && value || digit(c) || (c == '.' || c == '-' || c == '+') && i + 1 < to && digit(s.charAt(i + 1))) {
                int end = i + 1;
                while (end < to && (letter(s.charAt(end)) || digit(s.charAt(end)) || s.charAt(end) == '.' || s.charAt(end) == '%')) end++;
                out.add(i, end, Tokens.NUMBER);
                i = end;
            } else if (c == '!' && value) {
                int end = word(s, i + 1, to);
                out.add(i, end, Tokens.KEYWORD);
                i = end;
            } else if (letter(c) || c == '-' || c == '.' || c == '#' || c == '&' || c == '%') {
                int end = word(s, i + 1, to);
                if (value) {
                    out.add(i, end, end < to && s.charAt(end) == '(' ? Tokens.FUNCTION : at(s, i, end, "--") ? Tokens.VARIABLE : Tokens.CONSTANT);
                } else if (depth > 0 && property(s, end, to)) {
                    out.add(i, end, at(s, i, end, "--") ? Tokens.VARIABLE : Tokens.KEY);
                    value = true;
                    st = new State(RULE, depth, ":", null, null);
                } else {
                    out.add(i, end, c == '.' || c == '#' || c == '%' ? Tokens.TYPE : Tokens.TAG);
                    if (out.nameFrom < 0 && from == 0 && i == spaces(s, 0, to)) {
                        int brace = s.indexOf('{', i);
                        if (brace > i && brace < to) out.name(i, brace, "{");
                    }
                }
                i = end;
            } else if (c == ':' && !value) {
                int end = i + 1;
                while (end < to && s.charAt(end) == ':') end++;
                end = word(s, end, to);
                out.add(i, end, Tokens.FUNCTION);
                i = end;
            } else {
                i++;
            }
        }
        return st;
    }

    /** name: value, and not a selector such as a:hover { */
    private boolean property(String s, int i, int to) {
        i = spaces(s, i, to);
        if (i >= to || s.charAt(i) != ':') return false;
        if (!more) return true;
        for (int k = i + 1; k < to; k++) {
            if (s.charAt(k) == ';') return true;
            if (s.charAt(k) == '{') return s.charAt(k - 1) == '#';
        }
        return true;
    }

    private static int word(String s, int i, int to) {
        while (i < to && (letter(s.charAt(i)) || digit(s.charAt(i)) || s.charAt(i) == '-')) i++;
        return i;
    }
}
