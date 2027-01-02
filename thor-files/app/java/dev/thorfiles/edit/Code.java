package dev.thorfiles.edit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Programming languages. They differ in their words, quotes, comments and a few habits, so those are data. */
final class Code extends Syntax {
    /** Words that start with a capital are types, and words in capitals constants. */
    static final int CASE = 1;
    /** @word is an annotation. */
    static final int AT = 1 << 1;
    /** $word is a variable, also ${…} and $1. */
    static final int DOLLAR = 1 << 2;
    /** #word at the start of a line is for the compiler. */
    static final int HASH = 1 << 3;
    /** %word% and !word! are variables. */
    static final int PERCENT = 1 << 4;
    /** :word is a constant. */
    static final int SYMBOLS = 1 << 5;
    /** 'x' is a character, but 'x without an end is the name of a lifetime. */
    static final int LIFETIMES = 1 << 6;
    /** A string in front of a colon is a key. */
    static final int KEYS = 1 << 7;
    /** /…/ is a pattern where no value stands before it. */
    static final int REGEX = 1 << 8;
    /** <<WORD starts a text that goes on to a line with that word. */
    static final int HERE = 1 << 9;
    /** The first word behind a bracket is what is called. */
    static final int LISP = 1 << 10;
    /** type name(…) declares a function. */
    static final int METHODS = 1 << 11;
    /** word: at the start of a line is a mark to jump to, or a target. */
    static final int LABELS = 1 << 12;
    /** The first word of a line is a command. */
    static final int FIRST = 1 << 13;
    /** Words count in any case. */
    static final int ANY_CASE = 1 << 14;
    /** A comment sign only counts at the start of a line or after a space. */
    static final int SPACED = 1 << 15;
    /** @word is a variable. */
    static final int AT_VARIABLE = 1 << 16;
    /** [[ and [=[ start texts and, behind --, comments. */
    static final int LONG_BRACKETS = 1 << 17;
    /** r"…", r#"…"#: nothing is special in them. */
    static final int RAW = 1 << 18;
    /** word = and word: at the start of a line is a key. */
    static final int KEY_WORDS = 1 << 19;
    /** -word is an option. */
    static final int OPTIONS = 1 << 20;
    /** name(…) { and name = (…) => declare functions. */
    static final int SCRIPT = 1 << 21;
    /** Lname/of/Class; is a type, and .method declares. */
    static final int DALVIK = 1 << 22;

    // What can stand for code inside a string.
    static final int DOLLAR_BRACE = 1, HASH_BRACE = 2, BRACE = 3, BACKSLASH = 4, DOLLAR_WORD = 5;

    private static final int STRING = 1, COMMENT = 2, CODE = 3, UNTIL = 4, RAW_STRING = 5;

    static final class Quote {
        final String open, close;
        final char escape;
        final boolean lines;
        final int inside;
        /** "" inside is a quote and not the end. */
        final boolean doubled;

        Quote(String open, String close, char escape, boolean lines, int inside, boolean doubled) {
            this.open = open;
            this.close = close;
            this.escape = escape;
            this.lines = lines;
            this.inside = inside;
            this.doubled = doubled;
        }
    }

    private final Map<String, Byte> words = new HashMap<>();
    private final List<String> lineComments = new ArrayList<>();
    private final List<String[]> blocks = new ArrayList<>();
    private boolean nested;
    private final List<Quote> quotes = new ArrayList<>();
    private String more = "";
    private String prefixes = "";
    private int flags;

    private static final Map<String, Byte> DECLARE = new HashMap<>();
    private static final Map<String, Byte> NOT_BEFORE = new HashMap<>();

    static {
        for (String w : ("class interface enum struct union trait impl object record module namespace protocol extension actor "
                + "fn func function fun def defp defmodule defmacro sub proc procedure type macro macro_rules contract service message "
                + "mod library entity architecture component table view trigger class_name @interface @implementation @protocol").split(" ")) DECLARE.put(w, (byte) 1);
        for (String w : ("return new else throw throws await yield case goto delete in is as not and or if while for switch catch when "
                + "typeof instanceof do until unless elseif elsif using import package echo print assert raise co_return co_await super this").split(" ")) NOT_BEFORE.put(w, (byte) 1);
    }

    Code(String name) {
        super(name);
    }

    Code with(int flags) {
        this.flags |= flags;
        return this;
    }

    private boolean is(int flag) {
        return (flags & flag) != 0;
    }

    private Code put(String list, byte kind) {
        for (String w : list.trim().split("\\s+")) words.put(w, kind);
        return this;
    }

    Code words(String list) {
        return put(list, Tokens.KEYWORD);
    }

    Code types(String list) {
        return put(list, Tokens.TYPE);
    }

    Code constants(String list) {
        return put(list, Tokens.CONSTANT);
    }

    Code functions(String list) {
        return put(list, Tokens.FUNCTION);
    }

    Code variables(String list) {
        return put(list, Tokens.VARIABLE);
    }

    Code line(String... starts) {
        for (String s : starts) {
            if (comment == null) comment = s;
            lineComments.add(s);
        }
        return this;
    }

    Code block(String open, String close) {
        if (this.open == null) {
            this.open = open;
            this.close = close;
        }
        blocks.add(new String[]{open, close});
        return this;
    }

    Code nested() {
        nested = true;
        return this;
    }

    Code quote(String both, int inside) {
        quotes.add(new Quote(both, both, '\\', false, inside, false));
        return this;
    }

    Code lines(String both, int inside) {
        quotes.add(new Quote(both, both, '\\', true, inside, false));
        return this;
    }

    Code plain(String open, String close, boolean lines, boolean doubled) {
        quotes.add(new Quote(open, close, '\0', lines, 0, doubled));
        return this;
    }

    Code add(Quote q) {
        quotes.add(q);
        return this;
    }

    /** Letters that can stand right before a quote and belong to the string. */
    Code prefixes(String letters) {
        prefixes = letters;
        return this;
    }

    /** More characters that words can have inside. */
    Code more(String chars) {
        more = chars;
        return this;
    }

    Code deeper(String ends) {
        deeper = ends;
        return this;
    }

    Code starters(String words) {
        starters = words;
        return this;
    }

    // ---------- looking at a line ----------

    @Override
    State run(String s, int from, int to, State state, boolean cut, Tokens out) {
        State st = state == null ? State.CLEAR : state;
        int i = from, first = from == 0 ? spaces(s, 0, to) : -1;
        // Whether a value stands before this place, so that a / divides.
        boolean value = false;
        String before = null;
        byte beforeKind = Tokens.TEXT;
        List<String> here = null;
        // Whether the line so far can be the start of a declaration: words and types, but no brackets and no =.
        boolean head = true, receiver = false;
        while (i < to) {
            switch (st.kind) {
                case STRING: {
                    Quote q = quotes.get(st.n);
                    int start = i;
                    boolean over = false;
                    State in = null;
                    while (i < to && !over && in == null) {
                        char c = s.charAt(i);
                        if (at(s, i, to, q.close)) {
                            if (q.doubled && at(s, i + q.close.length(), to, q.close)) {
                                i += 2 * q.close.length();
                                continue;
                            }
                            i += q.close.length();
                            over = true;
                        } else if (q.escape != 0 && c == q.escape) {
                            if (q.inside == BACKSLASH && i + 1 < to && s.charAt(i + 1) == '(') {
                                out.add(start, i, Tokens.STRING);
                                out.add(i, i + 2, Tokens.ESCAPE);
                                i = start = i + 2;
                                in = new State(CODE, '(' << 8, null, null, st);
                                continue;
                            }
                            out.add(start, i, Tokens.STRING);
                            int end = Math.min(to, i + 2);
                            if (end < to && Character.isLowSurrogate(s.charAt(end))) end++;
                            out.add(i, end, Tokens.ESCAPE);
                            i = start = end;
                        } else if (c == '$' && (q.inside == DOLLAR_BRACE || q.inside == DOLLAR_WORD) && i + 1 < to && s.charAt(i + 1) == '{'
                                || c == '#' && q.inside == HASH_BRACE && i + 1 < to && s.charAt(i + 1) == '{') {
                            out.add(start, i, Tokens.STRING);
                            out.add(i, i + 2, Tokens.ESCAPE);
                            i = start = i + 2;
                            in = new State(CODE, '{' << 8, null, null, st);
                        } else if (c == '{' && q.inside == BRACE) {
                            if (i + 1 < to && s.charAt(i + 1) == '{') {
                                i += 2;
                                continue;
                            }
                            out.add(start, i, Tokens.STRING);
                            out.add(i, i + 1, Tokens.ESCAPE);
                            i = start = i + 1;
                            in = new State(CODE, '{' << 8, null, null, st);
                        } else if (c == '$' && q.inside == DOLLAR_WORD && i + 1 < to && (letter(s.charAt(i + 1)) || digit(s.charAt(i + 1)) || "@#?*!".indexOf(s.charAt(i + 1)) >= 0)) {
                            out.add(start, i, Tokens.STRING);
                            int end = i + 2;
                            if (letter(s.charAt(i + 1))) while (end < to && (letter(s.charAt(end)) || digit(s.charAt(end)))) end++;
                            out.add(i, end, Tokens.VARIABLE);
                            i = start = end;
                        } else {
                            i++;
                        }
                    }
                    if (over) {
                        boolean key = is(KEYS) && (i == to ? false : colon(s, i, to));
                        // The string was colored piece by piece; a key is one piece.
                        out.add(start, i, key ? Tokens.KEY : Tokens.STRING);
                        st = st.up;
                        value = true;
                        before = null;
                        head = false;
                    } else {
                        out.add(start, i, Tokens.STRING);
                        if (in != null) {
                            st = in.depth() > 20 ? st : in;
                            value = false;
                        }
                    }
                    break;
                }
                case COMMENT: {
                    String[] b = blocks.get(st.n >> 8);
                    int start = i, depth = st.n & 255;
                    while (i < to) {
                        if (at(s, i, to, b[1])) {
                            i += b[1].length();
                            if (--depth == 0) break;
                        } else if (nested && at(s, i, to, b[0]) && depth < 255) {
                            i += b[0].length();
                            depth++;
                        } else {
                            i++;
                        }
                    }
                    out.add(start, i, Tokens.COMMENT);
                    st = depth == 0 ? st.up : new State(COMMENT, st.n & ~255 | depth, null, null, st.up);
                    break;
                }
                case RAW_STRING: {
                    int end = s.indexOf(st.end, i);
                    boolean over = end >= 0 && end + st.end.length() <= to;
                    end = over ? end + st.end.length() : to;
                    out.add(i, end, st.n == 1 ? Tokens.COMMENT : Tokens.STRING);
                    i = end;
                    if (over) st = st.up;
                    value = true;
                    break;
                }
                case UNTIL: {
                    // The text goes on to a line that only has the word.
                    String line = s.substring(i, to), t = line.trim();
                    boolean over = t.equals(st.end) || t.startsWith(st.end) && ";,)".indexOf(t.charAt(st.end.length())) >= 0;
                    out.add(i, to, over ? Tokens.META : Tokens.STRING);
                    i = to;
                    if (over && !cut) st = st.up;
                    break;
                }
                default: {
                    char c = s.charAt(i);
                    if (c == ' ' || c == '\t') {
                        i++;
                        break;
                    }
                    int end = comment(s, i, from, to);
                    if (end != 0) {
                        if (is(LONG_BRACKETS) && end > 0) {
                            String close = longBracket(s, i + 2, to);
                            if (close != null) {
                                st = new State(RAW_STRING, 1, close, null, st);
                                out.add(i, i + 2 + close.length(), Tokens.COMMENT);
                                i += 2 + close.length();
                                break;
                            }
                        }
                        if (end > 0) {
                            out.add(i, to, Tokens.COMMENT);
                            i = to;
                            if (cut) st = new State(RAW_STRING, 1, "\n", null, st);
                        } else {
                            int b = -end - 1;
                            out.add(i, i + blocks.get(b)[0].length(), Tokens.COMMENT);
                            i += blocks.get(b)[0].length();
                            st = new State(COMMENT, b << 8 | 1, null, null, st);
                        }
                        break;
                    }
                    if (is(LONG_BRACKETS) && c == '[') {
                        String close = longBracket(s, i, to);
                        if (close != null) {
                            st = new State(RAW_STRING, 0, close, null, st);
                            out.add(i, i + close.length(), Tokens.STRING);
                            i += close.length();
                            break;
                        }
                    }
                    if (is(RAW)) {
                        int open = rawOpen(s, i, to);
                        if (open > 0) {
                            String close = rawClose(s, i, i + open);
                            out.add(i, i + open, Tokens.STRING);
                            i += open;
                            st = new State(RAW_STRING, 0, close, null, st);
                            break;
                        }
                    }
                    if (is(LIFETIMES) && c == '\'') {
                        end = character(s, i, to);
                        out.add(i, end, s.charAt(end - 1) == '\'' && end > i + 1 ? Tokens.STRING : Tokens.VARIABLE);
                        i = end;
                        value = true;
                        break;
                    }
                    int q = quote(s, i, to);
                    if (q >= 0) {
                        int skip = 0;
                        while (!at(s, i + skip, to, quotes.get(q).open)) skip++;
                        int n = skip + quotes.get(q).open.length();
                        if (is(KEYS) && isKey(s, i, to, quotes.get(q))) {
                            int stop = closing(s, i + n, to, quotes.get(q));
                            out.add(i, stop, Tokens.KEY);
                            i = stop;
                            break;
                        }
                        out.add(i, i + n, Tokens.STRING);
                        i += n;
                        st = new State(STRING, q, null, null, st);
                        break;
                    }
                    if (is(HERE) && c == '<' && at(s, i, to, "<<")) {
                        int k = here(s, i, to);
                        if (k > 0) {
                            if (here == null) here = new ArrayList<>();
                            here.add(s.substring(hereFrom, hereTo));
                            out.add(i, k, Tokens.META);
                            i = k;
                            value = true;
                            break;
                        }
                    }
                    if (digit(c) || c == '.' && i + 1 < to && digit(s.charAt(i + 1)) && !value) {
                        end = number(s, i, to);
                        out.add(i, end, Tokens.NUMBER);
                        i = end;
                        value = true;
                        before = null;
                        beforeKind = Tokens.NUMBER;
                        break;
                    }
                    if (c == '$' && is(DOLLAR)) {
                        end = dollar(s, i, to);
                        if (end > i + 1) {
                            out.add(i, end, Tokens.VARIABLE);
                            i = end;
                            value = true;
                            before = null;
                            break;
                        }
                    }
                    if ((c == '%' || c == '!') && is(PERCENT)) {
                        end = percent(s, i, to, c);
                        if (end > i) {
                            out.add(i, end, Tokens.VARIABLE);
                            i = end;
                            break;
                        }
                    }
                    if (c == '@' && is(AT | AT_VARIABLE)) {
                        end = i + 1;
                        while (end < to && (letter(s.charAt(end)) || digit(s.charAt(end)) || s.charAt(end) == '.' || s.charAt(end) == '@')) end++;
                        if (end > i + 1) {
                            String w = s.substring(i, end);
                            Byte k = words.get(w);
                            out.add(i, end, k != null ? k : is(AT_VARIABLE) ? Tokens.VARIABLE : Tokens.META);
                            before = w;
                            beforeKind = Tokens.META;
                            value = is(AT_VARIABLE);
                            i = end;
                            break;
                        }
                    }
                    if (c == '#' && is(HASH)) {
                        if (i == first) {
                            end = spaces(s, i + 1, to);
                            int w = end;
                            while (end < to && letter(s.charAt(end))) end++;
                            out.add(i, end, Tokens.META);
                            String what = s.substring(w, end);
                            i = end;
                            if (what.equals("include") || what.equals("import")) {
                                w = spaces(s, i, to);
                                int close = w < to && s.charAt(w) == '<' ? s.indexOf('>', w) : -1;
                                if (close > 0 && close < to) {
                                    out.add(w, close + 1, Tokens.STRING);
                                    i = close + 1;
                                }
                            } else if (what.equals("define")) {
                                w = spaces(s, i, to);
                                end = word(s, w, to);
                                out.add(w, end, Tokens.CONSTANT);
                                if (end > w) out.name(w, end, "#define");
                                i = Math.max(i, end);
                            } else if (what.equals("region") || what.equals("pragma") || what.equals("error") || what.equals("warning")) {
                                out.add(i, to, Tokens.TEXT);
                                i = to;
                            }
                            break;
                        }
                    }
                    if (c == '#' && is(LIFETIMES) && i + 1 < to && (s.charAt(i + 1) == '[' || s.charAt(i + 1) == '!')) {
                        end = s.indexOf(']', i);
                        end = end < 0 || end >= to ? to : end + 1;
                        out.add(i, end, Tokens.META);
                        i = end;
                        break;
                    }
                    if (c == ':' && is(SYMBOLS) && i + 1 < to && letter(s.charAt(i + 1)) && (i == from || s.charAt(i - 1) != ':')
                            && (i == from || !letter(s.charAt(i - 1)))) {
                        end = word(s, i + 1, to);
                        out.add(i, end, Tokens.CONSTANT);
                        i = end;
                        value = true;
                        break;
                    }
                    if (c == '-' && is(OPTIONS) && (i == from || space(s.charAt(i - 1))) && i + 1 < to && (letter(s.charAt(i + 1)) || s.charAt(i + 1) == '-')) {
                        end = i + 1;
                        while (end < to && (letter(s.charAt(end)) || digit(s.charAt(end)) || s.charAt(end) == '-')) end++;
                        out.add(i, end, Tokens.ATTRIBUTE);
                        i = end;
                        break;
                    }
                    if (c == '/' && is(REGEX) && !value) {
                        end = regex(s, i, to);
                        if (end > 0) {
                            out.add(i, end, Tokens.STRING);
                            i = end;
                            value = true;
                            break;
                        }
                    }
                    if (starts(c)) {
                        end = word(s, i, to);
                        String w = s.substring(i, end);
                        byte kind = kind(s, w, i, end, to, first, before, beforeKind, head, out);
                        out.add(i, end, kind);
                        value = kind != Tokens.KEYWORD || w.equals("this") || w.equals("self") || w.equals("super") || w.equals("end");
                        before = w;
                        beforeKind = kind;
                        i = end;
                        break;
                    }
                    if (st.kind == CODE) {
                        char open = (char) (st.n >> 8), close = open == '(' ? ')' : '}';
                        int depth = st.n & 255;
                        if (c == close) {
                            if (depth == 0) {
                                out.add(i, i + 1, Tokens.ESCAPE);
                                i++;
                                st = st.up;
                                break;
                            }
                            st = new State(CODE, open << 8 | depth - 1, null, null, st.up);
                        } else if (c == open && depth < 255) {
                            st = new State(CODE, open << 8 | depth + 1, null, null, st.up);
                        }
                    }
                    value = c == ')' || c == ']' || c == '}';
                    if (is(METHODS) && head && (at(s, i, to, "::") || at(s, i, to, "[]"))) {
                        i += 2;
                        break;
                    }
                    if (c == '(' && "func".equals(before)) receiver = true;
                    if (c == ')' && receiver) {
                        receiver = false;
                        before = "func";
                        beforeKind = Tokens.KEYWORD;
                        i++;
                        break;
                    }
                    if (c == '(' || c == '=' || c == '{' || c == ';' || c == '+' || c == '|') head = false;
                    if (c == '*' && "function".equals(before)) {
                        i++;
                        break;
                    }
                    // List<String> name(…), int *name(…)
                    if (!is(METHODS) || !head || "*&>?".indexOf(c) < 0) before = String.valueOf(c);
                    i++;
                }
            }
        }
        if (cut) return st;
        // Strings and the like that end with their line, and the code that is open inside them.
        st = endLine(st);
        if (here != null) for (int k = here.size() - 1; k >= 0; k--) st = new State(UNTIL, 0, here.get(k), null, st);
        return st;
    }

    private State endLine(State st) {
        if (st.kind == RAW_STRING && "\n".equals(st.end)) return endLine(st.up);
        if (st.kind == STRING && !quotes.get(st.n).lines) return endLine(st.up);
        if (st.kind == CODE) {
            State up = endLine(st.up);
            return up == st.up ? st : up;
        }
        return st;
    }

    private static boolean colon(String s, int i, int to) {
        i = spaces(s, i, to);
        return i < to && s.charAt(i) == ':';
    }

    private boolean isKey(String s, int i, int to, Quote q) {
        int end = closing(s, i + q.open.length(), to, q);
        return end < to && colon(s, end, to);
    }

    private static int closing(String s, int i, int to, Quote q) {
        while (i < to) {
            if (q.escape != 0 && s.charAt(i) == q.escape) {
                i += 2;
                continue;
            }
            if (at(s, i, to, q.close)) return i + q.close.length();
            i++;
        }
        return to;
    }

    /** Positive if a comment to the end of the line starts here, -1 - n for one of kind n with an end, 0 for none. */
    private int comment(String s, int i, int from, int to) {
        for (int b = 0; b < blocks.size(); b++) if (at(s, i, to, blocks.get(b)[0])) return -1 - b;
        for (int k = 0; k < lineComments.size(); k++) {
            String c = lineComments.get(k);
            if (!(is(ANY_CASE) ? s.regionMatches(true, i, c, 0, c.length()) && i + c.length() <= to : at(s, i, to, c))) continue;
            if (is(SPACED) && i > from && !space(s.charAt(i - 1)) && s.charAt(i - 1) != ';') continue;
            if (letter(c.charAt(0))) {
                // A word such as REM has to be the first one.
                int end = i + c.length();
                if (spaces(s, from, to) != i || end < to && !space(s.charAt(end))) continue;
            }
            return 1;
        }
        return 0;
    }

    /** The end that fits to [[, [=[ and so on; null if none of these starts here. */
    private static String longBracket(String s, int i, int to) {
        if (i >= to || s.charAt(i) != '[') return null;
        int k = i + 1;
        while (k < to && s.charAt(k) == '=') k++;
        if (k >= to || s.charAt(k) != '[') return null;
        return "]" + s.substring(i + 1, k) + "]";
    }

    /** The length of r#" or R"x( at this place; 0 if there is none. */
    private static int rawOpen(String s, int i, int to) {
        int k = i;
        while (k < to && k < i + 3 && "brRuUL8c".indexOf(s.charAt(k)) >= 0) k++;
        if (k == i || "rR".indexOf(s.charAt(k - 1)) < 0) return 0;
        boolean big = s.charAt(k - 1) == 'R';
        if (i > 0 && (letter(s.charAt(i - 1)) || digit(s.charAt(i - 1)))) return 0;
        if (big) {
            if (k >= to || s.charAt(k) != '"') return 0;
            int p = s.indexOf('(', k);
            return p > 0 && p < to && p - k < 18 ? p + 1 - i : 0;
        }
        while (k < to && s.charAt(k) == '#') k++;
        return k < to && s.charAt(k) == '"' ? k + 1 - i : 0;
    }

    private static String rawClose(String s, int i, int end) {
        if (s.charAt(end - 1) == '(') return ")" + s.substring(s.indexOf('"', i) + 1, end - 1) + "\"";
        StringBuilder b = new StringBuilder("\"");
        for (int k = i; k < end; k++) if (s.charAt(k) == '#') b.append('#');
        return b.toString();
    }

    /** Where 'x', '\n' or the name 'x ends. */
    private static int character(String s, int i, int to) {
        if (i + 1 < to && s.charAt(i + 1) == '\\') {
            int end = s.indexOf('\'', i + 3);
            return end < 0 || end >= to ? to : end + 1;
        }
        int n = i + 1 < to ? Character.charCount(s.codePointAt(i + 1)) : 1;
        if (i + 1 + n < to && s.charAt(i + 1 + n) == '\'') return i + 2 + n;
        int end = i + 1;
        while (end < to && (letter(s.charAt(end)) || digit(s.charAt(end)))) end++;
        return end;
    }

    private int quote(String s, int i, int to) {
        int k = i;
        if (!prefixes.isEmpty() && prefixes.indexOf(s.charAt(i)) >= 0 && (i == 0 || !letter(s.charAt(i - 1)) && !digit(s.charAt(i - 1)))) {
            while (k < to && k < i + 2 && prefixes.indexOf(s.charAt(k)) >= 0) k++;
        }
        for (int q = 0; q < quotes.size(); q++) {
            Quote c = quotes.get(q);
            // Some quotes have their own letters, such as f" with code inside.
            if (at(s, i, to, c.open) && (!letter(c.open.charAt(0)) || i == 0 || !letter(s.charAt(i - 1)))) return q;
            if (k > i && at(s, k, to, c.open)) return q;
        }
        return -1;
    }

    private static int number(String s, int i, int to) {
        boolean hex = s.charAt(i) == '0' && i + 1 < to && (s.charAt(i + 1) | 32) == 'x';
        int k = i + 1;
        while (k < to) {
            char c = s.charAt(k);
            if (c == '.' && (k + 1 >= to || !digit(s.charAt(k + 1)) && letter(s.charAt(k + 1)) || at(s, k, to, ".."))) break;
            if ((c == '+' || c == '-') && !hex && (s.charAt(k - 1) | 32) == 'e' && k + 1 < to && digit(s.charAt(k + 1))) {
                k++;
                continue;
            }
            if (c != '.' && !digit(c) && !letter(c) && !(c == '\'' && k + 1 < to && digit(s.charAt(k + 1)))) break;
            k++;
        }
        return k;
    }

    private int dollar(String s, int i, int to) {
        int k = i + 1;
        if (k >= to) return i;
        char c = s.charAt(k);
        if (c == '{' || c == '(' && !is(HERE)) {
            char close = c == '{' ? '}' : ')';
            int end = s.indexOf(close, k);
            return end < 0 || end >= to ? to : end + 1;
        }
        if (letter(c)) {
            while (k < to && (letter(s.charAt(k)) || digit(s.charAt(k)) || s.charAt(k) == ':' && k + 1 < to && letter(s.charAt(k + 1)) && is(OPTIONS))) k++;
            return k;
        }
        return digit(c) || "@#?*!$-<^".indexOf(c) >= 0 ? k + 1 : i;
    }

    private static int percent(String s, int i, int to, char sign) {
        if (i + 1 < to && sign == '%' && (digit(s.charAt(i + 1)) || s.charAt(i + 1) == '*')) return i + 2;
        if (at(s, i, to, "%~")) {
            int k = i + 2;
            while (k < to && letter(s.charAt(k))) k++;
            return k < to && digit(s.charAt(k)) ? k + 1 : k;
        }
        if (at(s, i, to, "%%")) return Math.min(to, i + 3);
        int end = s.indexOf(sign, i + 1);
        if (end < 0 || end >= to || end == i + 1) return i;
        for (int k = i + 1; k < end; k++) if (space(s.charAt(k))) return i;
        return end + 1;
    }

    /** The end of a pattern such as /a[/]b/g; 0 if it doesn't end on this line. */
    private static int regex(String s, int i, int to) {
        boolean set = false;
        if (i + 1 < to && (s.charAt(i + 1) == ' ' || s.charAt(i + 1) == '=')) return 0;
        for (int k = i + 1; k < to; k++) {
            char c = s.charAt(k);
            if (c == '\\') k++;
            else if (c == '[') set = true;
            else if (c == ']') set = false;
            else if (c == '/' && !set) {
                k++;
                while (k < to && letter(s.charAt(k))) k++;
                return k;
            }
        }
        return 0;
    }

    private int hereFrom, hereTo;

    /** The end of <<WORD, <<-"WORD" or <<<WORD; 0 if it isn't one. */
    private int here(String s, int i, int to) {
        int k = i + 2;
        if (k < to && s.charAt(k) == '<') k++;
        if (k < to && (s.charAt(k) == '-' || s.charAt(k) == '~')) k++;
        if (k < to && s.charAt(k) == ' ' && i + 2 == k) k++;
        char q = k < to ? s.charAt(k) : 0;
        boolean quoted = q == '\'' || q == '"';
        if (quoted) k++;
        int start = k;
        while (k < to && (letter(s.charAt(k)) || digit(s.charAt(k)))) k++;
        if (k == start || digit(s.charAt(start)) || !quoted && !Character.isUpperCase(s.charAt(start)) && s.charAt(start) != '_') return 0;
        hereFrom = start;
        hereTo = k;
        if (quoted && k < to && s.charAt(k) == q) k++;
        return k;
    }

    private boolean starts(char c) {
        return letter(c) || c != 0 && is(LISP) && "+-*/<>=!?&%".indexOf(c) >= 0 || c == '.' && more.indexOf('.') >= 0 || c == '$' && !is(DOLLAR);
    }

    private int word(String s, int i, int to) {
        int k = i;
        while (k < to) {
            char c = s.charAt(k);
            if (!letter(c) && !digit(c) && c != '$' && more.indexOf(c) < 0) break;
            k++;
        }
        return k == i && i < to ? i + 1 : k;
    }

    private byte kind(String s, String w, int i, int end, int to, int first, String before, byte beforeKind, boolean head, Tokens out) {
        Byte k = words.get(is(ANY_CASE) ? w.toLowerCase(Locale.ROOT) : w);
        boolean scope = i > 1 && at(s, i - 2, i, "::");
        boolean dot = scope || i > 0 && s.charAt(i - 1) == '.' && (i < 2 || s.charAt(i - 2) != '.') || i > 1 && at(s, i - 2, i, "->");
        int next = spaces(s, end, to);
        char after = next < to ? s.charAt(next) : 0;
        if (k != null && !(dot && k == Tokens.KEYWORD && more.isEmpty())) return k;
        if (before != null && beforeKind == Tokens.KEYWORD && DECLARE.containsKey(is(ANY_CASE) ? before.toLowerCase(Locale.ROOT) : before)) {
            int stop = end;
            while (stop + 1 < to && (s.charAt(stop) == '.' || s.charAt(stop) == ':') && letter(s.charAt(stop + 1))) stop = word(s, stop + 1, to);
            out.name(i, stop, before);
            return Tokens.FUNCTION;
        }
        if (is(DALVIK)) {
            if (after == '(' && s.startsWith(".method")) out.name(i, end, "()");
            if (w.charAt(0) == 'L' && w.indexOf('/') > 0) {
                if (s.startsWith(".class")) out.name(i, end, "class");
                return Tokens.TYPE;
            }
        }
        if (is(LISP)) {
            if (i > 0 && s.charAt(i - 1) == '(') return w.startsWith("def") ? Tokens.KEYWORD : Tokens.FUNCTION;
            if (before != null && before.startsWith("def")) {
                out.name(i, end, before);
                return Tokens.FUNCTION;
            }
            return Tokens.TEXT;
        }
        if (i == first) {
            if (is(LABELS) && after == ':' && !at(s, next, to, ":=") && !at(s, next, to, "::")) {
                out.name(i, end, ":");
                return Tokens.FUNCTION;
            }
            if (is(KEY_WORDS) && (after == '=' || after == ':')) return Tokens.KEY;
            if (is(FIRST)) return Tokens.KEYWORD;
        }
        if (is(SCRIPT)) {
            boolean opens = s.substring(end, to).trim().endsWith("{");
            if (after == '(' && opens && !dot && (i == first || beforeKind == Tokens.KEYWORD && before != null && head && !NOT_BEFORE.containsKey(before))) out.name(i, end, "()");
            if (after == '=' && beforeKind == Tokens.KEYWORD && before != null && (s.indexOf("=>", next) > 0 || at(s, spaces(s, next + 1, to), to, "function"))) {
                out.name(i, end, "()");
                return Tokens.FUNCTION;
            }
        }
        if (after == '(') {
            if (is(METHODS) && head && before != null && beforeKind != Tokens.NUMBER && !NOT_BEFORE.containsKey(before) && letter(before.charAt(0))
                    && (!dot || scope && first == 0) && !s.substring(0, to).trim().endsWith(";")) {
                out.name(i, end, "()");
            }
            return is(CASE) && Character.isUpperCase(w.charAt(0)) && "new".equals(before) ? Tokens.TYPE : Tokens.FUNCTION;
        }
        if (is(CASE) && Character.isUpperCase(w.charAt(0))) {
            boolean capitals = w.length() > 1;
            for (int p = 0; p < w.length() && capitals; p++) capitals = !Character.isLowerCase(w.charAt(p));
            return capitals ? Tokens.CONSTANT : Tokens.TYPE;
        }
        return Tokens.TEXT;
    }
}
