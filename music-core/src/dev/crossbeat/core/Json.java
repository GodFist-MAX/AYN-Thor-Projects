package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads values from JSON that may come from anywhere: a wrong type or a null counts as absent, text is cut
 * to a limit, and numbers are kept in range. Android's own optString turns a JSON null into "null".
 */
final class Json {
    private Json() {
    }

    /**
     * The object in a reply or a small file, or null when it isn't one. Android's own parser lets a lot pass and
     * runs out of stack on deep nesting, so {@link JsonStream} goes through it first.
     */
    static JSONObject parse(String s) {
        try {
            check(s);
            return new JSONObject(s);
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    /** The same for a list. */
    static JSONArray parseArray(String s) {
        try {
            check(s);
            return new JSONArray(s);
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    private static void check(String s) throws IOException {
        JsonStream stream = new JsonStream(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)));
        stream.skip();
        stream.end();
    }

    static JSONObject put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value == null ? JSONObject.NULL : value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(key, e);
        }
        return o;
    }

    /** The text under this key on one line, or null when there is none. */
    static String textOrNull(JSONObject o, String key, int max) {
        Object v = o.opt(key);
        if (!(v instanceof String)) return null;
        String s = line((String) v, max);
        return s.isEmpty() ? null : s;
    }

    static String text(JSONObject o, String key, int max) {
        String s = textOrNull(o, key, max);
        return s == null ? "" : s;
    }

    static long number(JSONObject o, String key, long min, long max, long fallback) {
        Object v = o.opt(key);
        if (!(v instanceof Number)) return fallback;
        double d = ((Number) v).doubleValue();
        if (Double.isNaN(d)) return fallback;
        if (d <= min) return min;
        if (d >= max) return max;
        return ((Number) v).longValue();
    }

    /** True, false, or null when absent. */
    static Boolean flag(JSONObject o, String key) {
        Object v = o.opt(key);
        return v instanceof Boolean ? (Boolean) v : null;
    }

    static List<String> texts(JSONArray a, int maxItems, int maxLength) {
        List<String> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length() && out.size() < maxItems; i++) {
            Object v = a.opt(i);
            if (!(v instanceof String)) continue;
            String s = line((String) v, maxLength);
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    /**
     * One line of clean text: control characters and the invisible marks that can reorder text become
     * spaces, and it's cut to max characters without splitting a surrogate pair.
     */
    static String line(String s, int max) {
        StringBuilder b = new StringBuilder(Math.min(s.length(), max));
        boolean space = false;
        for (int i = 0; i < s.length() && b.length() < max; i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c) || c == '\u00a0' || c == '\u2028' || c == '\u2029'
                    || c >= '\u202a' && c <= '\u202e' || c >= '\u2066' && c <= '\u2069' || c == '\ufeff') {
                space = b.length() > 0;
                continue;
            }
            if (space) b.append(' ');
            space = false;
            b.append(c);
        }
        if (b.length() > max) b.setLength(max);
        if (b.length() > 0 && Character.isHighSurrogate(b.charAt(b.length() - 1))) b.setLength(b.length() - 1);
        return b.toString().trim();
    }
}
