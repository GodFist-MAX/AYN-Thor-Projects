package dev.thorfiles.cloud;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * One JSON value. Asking it for something that isn't there gives {@link #NONE}, "" or the fallback, so an answer that
 * lacks a field needs no check at every step.
 */
final class Json {
    static final Json NONE = new Json(null);

    /** Enough for 200 folders inside each other, as pCloud sends them. Without a limit, a hostile answer could overflow the stack. */
    private static final int DEEPEST = 420;

    /** A Map of Json, a List of Json, a String, a Number that is still text, a Boolean, or null. */
    private final Object value;

    private Json(Object value) {
        this.value = value;
    }

    /** A number as it was written, because pCloud's hashes don't fit into a long. */
    private static final class Digits {
        final String text;

        Digits(String text) {
            this.text = text;
        }
    }

    static Json parse(String text) throws IOException {
        return parse(new StringReader(text), null, null);
    }

    /**
     * Reads one value. Elements of the array with the given name, such as "contents", are handed over as they arrive
     * and not kept, so a folder with 100,000 files shows its first ones early and doesn't fill the memory.
     */
    static Json parse(Reader in, String array, Consumer<Json> each) throws IOException {
        Parser p = new Parser(in, array, each);
        Json all = p.value(0);
        p.space();
        if (p.c >= 0) throw p.bad();
        return all;
    }

    Json at(String key) {
        Object o = value instanceof Map ? ((Map<?, ?>) value).get(key) : null;
        return o == null ? NONE : (Json) o;
    }

    List<Json> list() {
        if (!(value instanceof List)) return Collections.emptyList();
        List<Json> all = new ArrayList<>();
        for (Object o : (List<?>) value) all.add((Json) o);
        return all;
    }

    /** The text or the number as it was written, or "". */
    String text() {
        return value instanceof String ? (String) value : value instanceof Digits ? ((Digits) value).text : "";
    }

    String text(String key) {
        return at(key).text();
    }

    /** Also for numbers that come as text, as Google sends its sizes. */
    long number(long fallback) {
        return toNumber(text(), fallback);
    }

    static long toNumber(String t, long fallback) {
        if (t.isEmpty()) return fallback;
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException notPlain) {
            try {
                return new BigDecimal(t).longValueExact();
            } catch (ArithmeticException | NumberFormatException e) {
                return fallback;
            }
        }
    }

    long number(String key, long fallback) {
        return at(key).number(fallback);
    }

    boolean yes(String key) {
        return Boolean.TRUE.equals(at(key).value);
    }

    boolean has(String key) {
        return value instanceof Map && ((Map<?, ?>) value).get(key) != null && at(key).value != null;
    }

    boolean isEmpty() {
        return value == null;
    }

    Collection<String> keys() {
        List<String> all = new ArrayList<>();
        if (value instanceof Map) for (Object k : ((Map<?, ?>) value).keySet()) all.add((String) k);
        return all;
    }

    /** An object for {@link #write}: name, value, name, value. Values that are null are left out. */
    static Map<String, Object> of(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) if (pairs[i + 1] != null) m.put((String) pairs[i], pairs[i + 1]);
        return m;
    }

    static String write(Object o) {
        StringBuilder b = new StringBuilder();
        write(b, o, false);
        return b.toString();
    }

    /** With \\u for everything outside of ASCII, so that it fits into a header. */
    static String writeAscii(Object o) {
        StringBuilder b = new StringBuilder();
        write(b, o, true);
        return b.toString();
    }

    private static void write(StringBuilder b, Object o, boolean ascii) {
        if (o instanceof Json) o = ((Json) o).value;
        if (o == null || o instanceof Number || o instanceof Boolean) {
            b.append(o);
        } else if (o instanceof Digits) {
            b.append(((Digits) o).text);
        } else if (o instanceof Map) {
            char before = '{';
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                b.append(before);
                quote(b, (String) e.getKey(), ascii);
                b.append(':');
                write(b, e.getValue(), ascii);
                before = ',';
            }
            b.append(before == '{' ? "{}" : "}");
        } else if (o instanceof Collection) {
            char before = '[';
            for (Object e : (Collection<?>) o) {
                b.append(before);
                write(b, e, ascii);
                before = ',';
            }
            b.append(before == '[' ? "[]" : "]");
        } else {
            quote(b, o.toString(), ascii);
        }
    }

    private static void quote(StringBuilder b, String s, boolean ascii) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32 || ascii && c > 126) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        b.append('"');
    }

    @Override
    public String toString() {
        return write(this);
    }

    private static final class Parser {
        private final Reader in;
        /** Null while an element of it is read, because that may have an array of the same name. */
        private String array;
        private final Consumer<Json> each;
        private final char[] buffer = new char[8192];
        private int at, end;
        /** The next character that isn't used yet, or -1 at the end. */
        int c;

        Parser(Reader in, String array, Consumer<Json> each) throws IOException {
            this.in = in;
            this.array = array;
            this.each = each;
            next();
        }

        private void next() throws IOException {
            if (at == end) {
                end = in.read(buffer, 0, buffer.length);
                at = 0;
                if (end <= 0) {
                    end = 0;
                    c = -1;
                    return;
                }
            }
            c = buffer[at++];
        }

        IOException bad() {
            return new IOException(c < 0 ? "JSON ends too early" : "JSON can't have '" + (char) c + "' there");
        }

        void space() throws IOException {
            while (c == ' ' || c == '\n' || c == '\r' || c == '\t') next();
        }

        private void want(char wanted) throws IOException {
            if (c != wanted) throw bad();
            next();
        }

        Json value(int depth) throws IOException {
            if (depth > DEEPEST) throw new IOException("JSON is nested too deeply");
            space();
            if (c == '{') return object(depth);
            if (c == '[') return list(depth, null);
            if (c == '"') return new Json(string());
            if (c == '-' || c >= '0' && c <= '9') return new Json(new Digits(digits()));
            StringBuilder word = new StringBuilder();
            while (c >= 'a' && c <= 'z' && word.length() < 6) {
                word.append((char) c);
                next();
            }
            switch (word.toString()) {
                case "true": return new Json(true);
                case "false": return new Json(false);
                case "null": return NONE;
                default: throw bad();
            }
        }

        private Json object(int depth) throws IOException {
            Map<String, Json> all = new LinkedHashMap<>();
            next();
            space();
            if (c != '}') {
                while (true) {
                    space();
                    if (c != '"') throw bad();
                    String key = string();
                    space();
                    want(':');
                    space();
                    all.put(key, c == '[' && key.equals(array) ? list(depth + 1, each) : value(depth + 1));
                    space();
                    if (c != ',') break;
                    next();
                }
            }
            want('}');
            return new Json(all);
        }

        private Json list(int depth, Consumer<Json> out) throws IOException {
            List<Json> all = new ArrayList<>();
            next();
            space();
            if (c != ']') {
                while (true) {
                    String name = array;
                    if (out != null) array = null;
                    Json one = value(depth + 1);
                    array = name;
                    if (out == null) all.add(one);
                    else out.accept(one);
                    space();
                    if (c != ',') break;
                    next();
                }
            }
            want(']');
            return new Json(all);
        }

        private String digits() throws IOException {
            StringBuilder b = new StringBuilder();
            while (c >= '0' && c <= '9' || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                if (b.length() > 400) throw bad();
                b.append((char) c);
                next();
            }
            String s = b.toString();
            if (!s.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][-+]?[0-9]+)?")) throw new IOException("JSON has a bad number");
            return s;
        }

        private String string() throws IOException {
            StringBuilder b = new StringBuilder();
            next();
            while (c != '"') {
                if (c < 32) throw bad();
                if (c == '\\') {
                    next();
                    switch (c) {
                        case '"': case '\\': case '/': b.append((char) c); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'n': b.append('\n'); break;
                        case 'r': b.append('\r'); break;
                        case 't': b.append('\t'); break;
                        case 'u':
                            int x = 0;
                            for (int i = 0; i < 4; i++) {
                                next();
                                int d = c < 0 ? -1 : Character.digit(c, 16);
                                if (d < 0) throw bad();
                                x = x * 16 + d;
                            }
                            b.append((char) x);
                            break;
                        default: throw bad();
                    }
                } else {
                    b.append((char) c);
                }
                next();
            }
            next();
            return b.toString();
        }
    }
}
