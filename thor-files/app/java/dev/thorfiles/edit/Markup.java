package dev.thorfiles.edit;

/** XML, HTML, and HTML with PHP inside. */
final class Markup extends Syntax {
    private static final int TEXT = 1, TAG = 2, UNTIL = 3, VALUE = 4, INNER = 5;

    private final boolean html;

    Markup(String name, boolean html) {
        super(name);
        this.html = html;
        open = "<!--";
        close = "-->";
        deeper = ">";
    }

    private static final State PLAIN = new State(TEXT, 0, null, null, null);

    @Override
    State run(String s, int from, int to, State state, boolean more, Tokens out) {
        State st = state == null || state == State.CLEAR ? PLAIN : state;
        int i = from;
        while (i < to) {
            switch (st.kind) {
                case UNTIL: {
                    int end = s.indexOf(st.end, i);
                    boolean over = end >= 0 && end + st.end.length() <= to;
                    end = over ? end + st.end.length() : to;
                    out.add(i, end, (byte) st.n);
                    i = end;
                    if (over) st = st.up;
                    break;
                }
                case VALUE: {
                    // The value of an attribute, which may go on over lines.
                    int start = i;
                    char q = st.end.charAt(0);
                    while (i < to && s.charAt(i) != q) {
                        if (s.charAt(i) == '&') {
                            int end = entity(s, i, to);
                            if (end > 0) {
                                out.add(start, i, Tokens.STRING);
                                out.add(i, end, Tokens.ESCAPE);
                                i = start = end;
                                continue;
                            }
                        }
                        i++;
                    }
                    boolean over = i < to;
                    if (over) i++;
                    out.add(start, i, Tokens.STRING);
                    if (over) st = st.up;
                    break;
                }
                case INNER: {
                    // Script, style and PHP go on to their end mark, whatever it stands in.
                    int end = find(s, i, to, st.end);
                    Tokens in = out;
                    State[] inner = {st.up};
                    int stop = end < 0 ? to : end;
                    State after = st.inner.run(s, i, stop, inner[0], more && end < 0, in);
                    if (end < 0) {
                        st = new State(INNER, st.n, st.end, st.inner, after);
                    } else if (st.end.equals("?>")) {
                        out.add(end, end + 2, Tokens.META);
                        end += 2;
                        st = PLAIN;
                    } else {
                        st = PLAIN;
                    }
                    i = end < 0 ? to : end;
                    break;
                }
                case TAG: {
                    char c = s.charAt(i);
                    if (c == '>') {
                        out.add(i, i + 1, Tokens.TAG);
                        i++;
                        Syntax in = st.n == 1 ? Languages.named("JavaScript") : st.n == 2 ? Languages.named("CSS") : null;
                        st = in == null ? PLAIN : new State(INNER, 0, st.n == 1 ? "</script" : "</style", in, State.CLEAR);
                    } else if ((c == '/' || c == '?') && i + 1 < to && s.charAt(i + 1) == '>') {
                        out.add(i, i + 2, Tokens.TAG);
                        i += 2;
                        st = PLAIN;
                    } else if (c == '"' || c == '\'') {
                        out.add(i, i + 1, Tokens.STRING);
                        i++;
                        st = new State(VALUE, 0, String.valueOf(c), null, st);
                    } else if (at(s, i, to, "<?php") || at(s, i, to, "<?=")) {
                        i = php(s, i, to, out);
                        st = PHP;
                    } else if (name(c)) {
                        int end = i;
                        while (end < to && name(s.charAt(end))) end++;
                        out.add(i, end, Tokens.ATTRIBUTE);
                        i = end;
                    } else {
                        i++;
                    }
                    break;
                }
                default: {
                    char c = s.charAt(i);
                    if (c == '&') {
                        int end = entity(s, i, to);
                        if (end > 0) out.add(i, end, Tokens.ESCAPE);
                        i = end > 0 ? end : i + 1;
                    } else if (c != '<') {
                        i++;
                    } else if (at(s, i, to, "<!--")) {
                        st = new State(UNTIL, Tokens.COMMENT, "-->", null, PLAIN);
                        out.add(i, i + 4, Tokens.COMMENT);
                        i += 4;
                    } else if (at(s, i, to, "<![CDATA[")) {
                        out.add(i, i + 9, Tokens.META);
                        i += 9;
                        st = new State(UNTIL, Tokens.STRING, "]]>", null, PLAIN);
                    } else if (at(s, i, to, "<!")) {
                        st = new State(UNTIL, Tokens.META, ">", null, PLAIN);
                    } else if (html && (at(s, i, to, "<?php") || at(s, i, to, "<?="))) {
                        i = php(s, i, to, out);
                        st = PHP;
                    } else if (at(s, i, to, "<?")) {
                        st = new State(UNTIL, Tokens.META, "?>", null, PLAIN);
                    } else {
                        int start = i++;
                        boolean end = i < to && s.charAt(i) == '/';
                        if (end) i++;
                        int w = i;
                        while (i < to && name(s.charAt(i))) i++;
                        if (i == w) break;
                        out.add(start, i, Tokens.TAG);
                        String tag = s.substring(w, i);
                        st = new State(TAG, !html || end ? 0 : tag.equalsIgnoreCase("script") ? 1 : tag.equalsIgnoreCase("style") ? 2 : 0, null, null, null);
                        if (!end && html) heading(s, tag, i, to, out);
                    }
                }
            }
        }
        if (st.kind == INNER && !more && from == to) {
            st = new State(INNER, st.n, st.end, st.inner, st.inner.run(s, from, to, st.up, false, out));
        }
        return st;
    }

    private static final State PHP = new State(INNER, 0, "?>", Languages.PHP, State.CLEAR);

    private static int php(String s, int i, int to, Tokens out) {
        int n = at(s, i, to, "<?=") ? 3 : 5;
        out.add(i, i + n, Tokens.META);
        return i + n;
    }

    /** Chapters for the outline, such as <h1>Name</h1>. */
    private static void heading(String s, String tag, int i, int to, Tokens out) {
        if (tag.length() != 2 || (tag.charAt(0) | 32) != 'h' || !digit(tag.charAt(1))) return;
        int start = s.indexOf('>', i) + 1, end = s.indexOf('<', start);
        if (start > 0 && end > start && end <= to) out.name(start, end, "######".substring(0, Math.min(6, Math.max(1, tag.charAt(1) - '0'))));
    }

    private static int find(String s, int i, int to, String what) {
        for (int k = i; k + what.length() <= to; k++) if (s.regionMatches(true, k, what, 0, what.length())) return k;
        return -1;
    }

    private static int entity(String s, int i, int to) {
        int end = s.indexOf(';', i);
        if (end < 0 || end >= to || end - i > 32 || end == i + 1) return 0;
        for (int k = i + 1; k < end; k++) if (!letter(s.charAt(k)) && !digit(s.charAt(k)) && s.charAt(k) != '#') return 0;
        return end + 1;
    }

    private static boolean name(char c) {
        return letter(c) || digit(c) || c == '-' || c == ':' || c == '.' || c == '@' || c == '#' || c == '*';
    }
}
