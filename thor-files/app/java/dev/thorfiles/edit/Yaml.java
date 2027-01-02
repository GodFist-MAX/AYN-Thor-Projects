package dev.thorfiles.edit;

/** YAML: keys, values, comments, and texts that go on as long as their lines start further in. */
final class Yaml extends Syntax {
    private static final int BLOCK = 1, QUOTE = 2;

    Yaml() {
        super("YAML");
        comment = "#";
        deeper = ": -";
    }

    @Override
    State run(String s, int from, int to, State state, boolean more, Tokens out) {
        State st = state == null ? State.CLEAR : state;
        int i = spaces(s, from, to);
        if (st.kind == BLOCK) {
            if (from > 0 || i == to) {
                out.add(from, to, Tokens.STRING);
                return st;
            }
            if (i > st.n) {
                out.add(from, to, Tokens.STRING);
                return st;
            }
            st = State.CLEAR;
        }
        int indent = i;
        if (st.kind == QUOTE) {
            i = quote(s, from, to, st.end.charAt(0), out);
            if (i < 0) return st;
            st = State.CLEAR;
        } else if (at(s, i, to, "---") || at(s, i, to, "...")) {
            out.add(i, i + 3, Tokens.META);
            i += 3;
        } else if (i < to && s.charAt(i) == '%') {
            out.add(i, to, Tokens.META);
            return st;
        }
        boolean fresh = true;
        while (i < to) {
            char c = s.charAt(i);
            if (space(c)) {
                i++;
            } else if (c == '#' && (i == from || space(s.charAt(i - 1)))) {
                out.add(i, to, Tokens.COMMENT);
                return st;
            } else if (fresh && (c == '-' || c == '?') && (i + 1 == to || space(s.charAt(i + 1)))) {
                out.add(i, i + 1, Tokens.KEYWORD);
                i++;
                indent = i;
            } else if (c == '{' || c == '}' || c == '[' || c == ']' || c == ',') {
                i++;
                fresh = true;
            } else if (c == ':' ) {
                i++;
                fresh = true;
            } else if (c == '&' || c == '*') {
                int end = plain(s, i, to);
                out.add(i, end, Tokens.VARIABLE);
                i = end;
            } else if (c == '!') {
                int end = plain(s, i, to);
                out.add(i, end, Tokens.TYPE);
                i = end;
            } else if ((c == '|' || c == '>') && block(s, i, to)) {
                out.add(i, i + 1, Tokens.KEYWORD);
                int k = s.indexOf('#', i);
                if (k > 0 && k < to) out.add(k, to, Tokens.COMMENT);
                return new State(BLOCK, spaces(s, 0, to), null, null, null);
            } else if (c == '"' || c == '\'') {
                int end = closing(s, i + 1, to, c);
                if (end > 0 && key(s, end, to)) {
                    out.add(i, end, Tokens.KEY);
                    i = end;
                    continue;
                }
                out.add(i, i + 1, Tokens.STRING);
                end = quote(s, i + 1, to, c, out);
                if (end < 0) return new State(QUOTE, 0, String.valueOf(c), null, null);
                i = end;
            } else {
                int end = value(s, i, to);
                if (key(s, end, to)) {
                    out.add(i, end, Tokens.KEY);
                    if (indent == 0) out.name(i, end, ":");
                } else {
                    String v = s.substring(i, end);
                    out.add(i, end, number(v) ? Tokens.NUMBER : constant(v) ? Tokens.CONSTANT : Tokens.STRING);
                }
                i = Math.max(end, i + 1);
                fresh = false;
            }
        }
        return st;
    }

    private static boolean block(String s, int i, int to) {
        for (int k = i + 1; k < to; k++) {
            char c = s.charAt(k);
            if (c == '#') return true;
            if (!space(c) && !digit(c) && c != '+' && c != '-') return false;
        }
        return true;
    }

    private static boolean key(String s, int end, int to) {
        end = spaces(s, end, to);
        return end < to && s.charAt(end) == ':' && (end + 1 == to || space(s.charAt(end + 1)));
    }

    private static int plain(String s, int i, int to) {
        while (i < to && !space(s.charAt(i)) && ",[]{}".indexOf(s.charAt(i)) < 0) i++;
        return i;
    }

    /** A value without quotes ends in front of ": " or " #". */
    private static int value(String s, int i, int to) {
        int k = i;
        while (k < to) {
            char c = s.charAt(k);
            if (c == ':' && (k + 1 == to || space(s.charAt(k + 1))) || c == '#' && k > i && space(s.charAt(k - 1)) || (c == ',' || c == ']' || c == '}') && inFlow(s, i)) break;
            k++;
        }
        while (k > i && space(s.charAt(k - 1))) k--;
        return k;
    }

    private static boolean inFlow(String s, int i) {
        int depth = 0;
        for (int k = 0; k < i; k++) {
            char c = s.charAt(k);
            if (c == '[' || c == '{') depth++;
            if (c == ']' || c == '}') depth--;
        }
        return depth > 0;
    }

    private static int closing(String s, int i, int to, char q) {
        for (; i < to; i++) {
            if (q == '"' && s.charAt(i) == '\\') i++;
            else if (s.charAt(i) == q) {
                if (q == '\'' && i + 1 < to && s.charAt(i + 1) == q) i++;
                else return i + 1;
            }
        }
        return -1;
    }

    private static int quote(String s, int i, int to, char q, Tokens out) {
        int end = closing(s, i, to, q);
        out.add(i, end < 0 ? to : end, Tokens.STRING);
        return end;
    }

    private static boolean number(String v) {
        boolean some = false;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (digit(c)) some = true;
            else if ("+-.:eExXTZabcdfABCDF_".indexOf(c) < 0 || i == 0 && letter(c)) return false;
        }
        return some;
    }

    private static boolean constant(String v) {
        switch (v) {
            case "true": case "false": case "null": case "~": case "yes": case "no": case "on": case "off": case "True": case "False": case "Null":
            case "Yes": case "No": case "On": case "Off": case "TRUE": case "FALSE": case "NULL": return true;
            default: return false;
        }
    }
}
