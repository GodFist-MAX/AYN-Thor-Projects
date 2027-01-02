package dev.thorfiles.edit;

/** Small languages whose lines mostly speak for themselves. */
final class Marks {
    private Marks() {
    }

    /** Keys and values: .ini, .cfg, .properties, .toml and the like. */
    static final class Ini extends Syntax {
        private final Code values;

        Ini(String name, Code values) {
            super(name);
            this.values = values;
            comment = values.comment;
            deeper = "[ {";
        }

        @Override
        State run(String s, int from, int to, State state, boolean more, Tokens out) {
            State st = state == null ? State.CLEAR : state;
            int i = spaces(s, from, to);
            if (st != State.CLEAR || i == to) return values.run(s, from, to, st, more, out);
            char c = s.charAt(i);
            if (c == ';' || c == '#' || c == '!' && values.comment.equals("#")) {
                out.add(i, to, Tokens.COMMENT);
                return st;
            }
            if (c == '[') {
                int end = s.lastIndexOf(']', to - 1);
                if (end > i && s.indexOf(',', i) < 0) {
                    out.add(i, end + 1, Tokens.HEADING);
                    out.name(i, end + 1, "#");
                    return values.run(s, end + 1, to, st, more, out);
                }
            }
            // A key goes up to the first = or :, but not one inside quotes.
            int k = i;
            char q = 0;
            while (k < to) {
                char d = s.charAt(k);
                if (q != 0) {
                    if (d == q) q = 0;
                } else if (d == '"' || d == '\'') {
                    q = d;
                } else if (d == '=' || d == ':' && (k + 1 == to || s.charAt(k + 1) == ' ' || values.comment.equals("#"))) {
                    break;
                }
                k++;
            }
            if (k == to) return values.run(s, from, to, st, more, out);
            int end = k;
            while (end > i && space(s.charAt(end - 1))) end--;
            out.add(i, end, Tokens.KEY);
            return values.run(s, k + 1, to, st, more, out);
        }
    }

    /** Differences between files, as diff and git write them. */
    static final Syntax DIFF = new Syntax("Diff") {
        @Override
        State run(String s, int from, int to, State state, boolean more, Tokens out) {
            if (from > 0) return state;
            if (at(s, 0, to, "+++") || at(s, 0, to, "---") || at(s, 0, to, "diff ") || at(s, 0, to, "index ")) {
                out.add(0, to, Tokens.HEADING);
                if (at(s, 0, to, "+++ ")) out.name(4, to, "#");
            } else if (at(s, 0, to, "@@")) {
                out.add(0, to, Tokens.META);
            } else if (to > 0 && (s.charAt(0) == '+' || s.charAt(0) == '>')) {
                out.add(0, to, Tokens.ADDED);
            } else if (to > 0 && (s.charAt(0) == '-' || s.charAt(0) == '<')) {
                out.add(0, to, Tokens.REMOVED);
            }
            return State.CLEAR;
        }
    };

    /** Logs: the time, how bad it is, and where an error comes from. */
    static final Syntax LOG = new Syntax("Log") {
        @Override
        State run(String s, int from, int to, State state, boolean more, Tokens out) {
            if (from > 0) return state;
            int i = spaces(s, 0, to);
            if (at(s, i, to, "at ") || at(s, i, to, "... ")) {
                out.add(i, to, Tokens.COMMENT);
                return State.CLEAR;
            }
            byte level = 0;
            int k = i;
            boolean start = true;
            while (k < to) {
                char c = s.charAt(k);
                if (digit(c)) {
                    int end = k;
                    while (end < to && (digit(s.charAt(end)) || ":.,-+/TZ".indexOf(s.charAt(end)) >= 0)) end++;
                    while (end > k && !digit(s.charAt(end - 1)) && s.charAt(end - 1) != 'Z') end--;
                    if (start) out.add(k, end, Tokens.NUMBER);
                    k = end;
                } else if (letter(c)) {
                    int end = k;
                    while (end < to && (letter(s.charAt(end)) || digit(s.charAt(end)))) end++;
                    String w = s.substring(k, end);
                    byte is = level(w, start);
                    if (is != 0) out.add(k, end, is);
                    if (level == 0) level = is;
                    if (end - k > 1 || end < to && s.charAt(end) != ' ' && s.charAt(end) != '/') start = false;
                    k = end;
                } else if (c == '"') {
                    int end = s.indexOf('"', k + 1);
                    end = end < 0 || end >= to ? k : end;
                    if (end > k) out.add(k, end + 1, Tokens.STRING);
                    k = end + 1;
                } else {
                    k++;
                }
            }
            return State.CLEAR;
        }

        private byte level(String w, boolean start) {
            switch (w) {
                case "E": case "F": return start ? Tokens.ERROR : 0;
                case "W": return start ? Tokens.WARNING : 0;
                case "I": case "D": case "V": return start ? Tokens.KEYWORD : 0;
                case "ERROR": case "FATAL": case "SEVERE": case "CRITICAL": case "Error": case "FAILED": case "error": case "fatal": case "ERR": return Tokens.ERROR;
                case "WARN": case "WARNING": case "Warning": case "warning": return Tokens.WARNING;
                case "INFO": case "DEBUG": case "TRACE": case "VERBOSE": case "info": case "debug": case "NOTICE": return Tokens.KEYWORD;
                default: return w.endsWith("Exception") || w.endsWith("Error") ? Tokens.ERROR : 0;
            }
        }
    };

    /** LaTeX: commands, comments and formulas. */
    static final Syntax TEX = new Syntax("LaTeX") {
        {
            comment = "%";
        }

        @Override
        State run(String s, int from, int to, State state, boolean more, Tokens out) {
            boolean math = state != null && state.kind == 1;
            int i = from, start = from;
            while (i < to) {
                char c = s.charAt(i);
                if (c == '%') {
                    if (math) out.add(start, i, Tokens.STRING);
                    out.add(i, to, Tokens.COMMENT);
                    return math ? MATH : State.CLEAR;
                }
                if (c == '\\' && i + 1 < to) {
                    int end = i + 1;
                    while (end < to && letter(s.charAt(end))) end++;
                    if (end == i + 1) end++;
                    if (math) out.add(start, i, Tokens.STRING);
                    String w = s.substring(i + 1, end);
                    boolean part = w.endsWith("section") || w.equals("chapter") || w.equals("part");
                    out.add(i, end, part || w.equals("begin") || w.equals("end") ? Tokens.KEYWORD : Tokens.FUNCTION);
                    int open = s.indexOf('{', end), close = s.indexOf('}', end);
                    if (part && open >= 0 && close > open && close < to) {
                        out.name(open + 1, close, "######".substring(0, w.startsWith("subsub") ? 3 : w.startsWith("sub") ? 2 : 1));
                        out.add(open + 1, close, Tokens.HEADING);
                        end = close;
                    }
                    i = start = end;
                } else if (c == '$') {
                    int end = at(s, i, to, "$$") ? i + 2 : i + 1;
                    if (!math) start = i;
                    if (math) out.add(start, end, Tokens.STRING);
                    math = !math;
                    i = end;
                } else {
                    i++;
                }
            }
            if (math) out.add(start, to, Tokens.STRING);
            return math ? MATH : State.CLEAR;
        }
    };

    private static final Syntax.State MATH = new Syntax.State(1, 0, null, null, null);
}
