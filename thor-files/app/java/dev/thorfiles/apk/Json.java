package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads JSON. Asking for something that isn't there or is of another type gives nothing, and never fails. */
final class Json {
    private static final int DEEPEST = 100;

    private final Object value;

    private Json(Object value) {
        this.value = value;
    }

    static Json read(String s) throws SourceException {
        Reading r = new Reading(s.startsWith("\uFEFF") ? s.substring(1) : s);
        Object o = r.value(0);
        r.space();
        if (r.at < r.s.length()) throw Raw.damaged();
        return new Json(o);
    }

    /** What stands under this name. */
    Json at(String name) {
        return new Json(value instanceof Map ? ((Map<?, ?>) value).get(name) : null);
    }

    List<Json> all() {
        if (!(value instanceof List)) return Collections.emptyList();
        List<Json> some = new ArrayList<>();
        for (Object o : (List<?>) value) some.add(new Json(o));
        return some;
    }

    /** A text or a number as it stands there, or null. */
    String text() {
        return value instanceof String ? (String) value : null;
    }

    /** In quotes, with everything escaped that has to be. */
    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32 || c == 0x2028 || c == 0x2029) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    private static final class Reading {
        final String s;
        int at;

        Reading(String s) {
            this.s = s;
        }

        void space() {
            while (at < s.length() && s.charAt(at) <= ' ') at++;
        }

        char next() throws SourceException {
            space();
            if (at >= s.length()) throw Raw.damaged();
            return s.charAt(at);
        }

        boolean take(char c) throws SourceException {
            if (next() != c) return false;
            at++;
            return true;
        }

        void need(char c) throws SourceException {
            if (!take(c)) throw Raw.damaged();
        }

        Object value(int depth) throws SourceException {
            if (depth > DEEPEST) throw Raw.damaged();
            char c = next();
            if (c == '"') return text();
            if (c == '{') {
                Map<String, Object> m = new LinkedHashMap<>();
                at++;
                if (take('}')) return m;
                do {
                    space();
                    String name = text();
                    need(':');
                    m.put(name, value(depth + 1));
                } while (take(','));
                need('}');
                return m;
            }
            if (c == '[') {
                List<Object> l = new ArrayList<>();
                at++;
                if (take(']')) return l;
                do {
                    l.add(value(depth + 1));
                } while (take(','));
                need(']');
                return l;
            }
            int from = at;
            while (at < s.length() && (Character.isLetterOrDigit(s.charAt(at)) || "+-.".indexOf(s.charAt(at)) >= 0)) at++;
            if (at == from) throw Raw.damaged();
            String word = s.substring(from, at);
            return word.equals("null") ? null : word;
        }

        String text() throws SourceException {
            need('"');
            StringBuilder b = new StringBuilder();
            while (true) {
                if (at >= s.length()) throw Raw.damaged();
                char c = s.charAt(at++);
                if (c == '"') return b.toString();
                if (c != '\\') {
                    b.append(c);
                    continue;
                }
                if (at >= s.length()) throw Raw.damaged();
                c = s.charAt(at++);
                int i = "nrtbf".indexOf(c);
                if (i >= 0) {
                    b.append("\n\r\t\b\f".charAt(i));
                } else if (c == 'u') {
                    if (at + 4 > s.length()) throw Raw.damaged();
                    int code = 0;
                    for (int k = 0; k < 4; k++) {
                        int digit = Character.digit(s.charAt(at++), 16);
                        if (digit < 0) throw Raw.damaged();
                        code = code << 4 | digit;
                    }
                    b.append((char) code);
                } else {
                    b.append(c);
                }
            }
        }
    }
}
