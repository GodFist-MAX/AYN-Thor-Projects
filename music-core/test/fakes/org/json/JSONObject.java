package org.json;

import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Android's org.json as far as the core uses it, with its habits: putting null removes the key, and optString
 * makes the text "null" out of a JSON null.
 */
public class JSONObject {
    public static final Object NULL = new Object() {
        @Override
        public boolean equals(Object other) {
            return other == this || other == null;
        }

        @Override
        public int hashCode() {
            return 0;
        }

        @Override
        public String toString() {
            return "null";
        }
    };

    private final Map<String, Object> values = new LinkedHashMap<>();

    public JSONObject() {
    }

    public JSONObject(String json) throws JSONException {
        Object v = new JSONTokener(json).nextValue();
        if (!(v instanceof JSONObject)) throw new JSONException("not an object");
        values.putAll(((JSONObject) v).values);
    }

    public JSONObject put(String name, Object value) throws JSONException {
        if (name == null) throw new JSONException("no name");
        if (value == null) {
            values.remove(name);
            return this;
        }
        if (value instanceof Number) finite(((Number) value).doubleValue());
        values.put(name, value);
        return this;
    }

    public JSONObject put(String name, boolean value) throws JSONException {
        return put(name, (Object) value);
    }

    public JSONObject put(String name, int value) throws JSONException {
        return put(name, (Object) value);
    }

    public JSONObject put(String name, long value) throws JSONException {
        return put(name, (Object) value);
    }

    public JSONObject put(String name, double value) throws JSONException {
        return put(name, (Object) value);
    }

    private static void finite(double d) throws JSONException {
        if (Double.isNaN(d) || Double.isInfinite(d)) throw new JSONException("not a number");
    }

    public Object remove(String name) {
        return values.remove(name);
    }

    public int length() {
        return values.size();
    }

    public Iterator<String> keys() {
        return values.keySet().iterator();
    }

    public boolean has(String name) {
        return values.containsKey(name);
    }

    public boolean isNull(String name) {
        Object v = values.get(name);
        return v == null || v == NULL;
    }

    public Object opt(String name) {
        return values.get(name);
    }

    public Object get(String name) throws JSONException {
        Object v = values.get(name);
        if (v == null) throw new JSONException("no value for " + name);
        return v;
    }

    public JSONObject optJSONObject(String name) {
        Object v = opt(name);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    public JSONObject getJSONObject(String name) throws JSONException {
        Object v = get(name);
        if (!(v instanceof JSONObject)) throw new JSONException(name + " is not an object");
        return (JSONObject) v;
    }

    public JSONArray optJSONArray(String name) {
        Object v = opt(name);
        return v instanceof JSONArray ? (JSONArray) v : null;
    }

    public JSONArray getJSONArray(String name) throws JSONException {
        Object v = get(name);
        if (!(v instanceof JSONArray)) throw new JSONException(name + " is not an array");
        return (JSONArray) v;
    }

    public String optString(String name) {
        return optString(name, "");
    }

    public String optString(String name, String fallback) {
        Object v = opt(name);
        return v == null ? fallback : v.toString();
    }

    public String getString(String name) throws JSONException {
        return get(name).toString();
    }

    public int optInt(String name, int fallback) {
        Object v = opt(name);
        return v instanceof Number ? ((Number) v).intValue() : fallback;
    }

    public int getInt(String name) throws JSONException {
        Object v = get(name);
        if (!(v instanceof Number)) throw new JSONException(name + " is not a number");
        return ((Number) v).intValue();
    }

    public long getLong(String name) throws JSONException {
        Object v = get(name);
        if (!(v instanceof Number)) throw new JSONException(name + " is not a number");
        return ((Number) v).longValue();
    }

    public boolean optBoolean(String name) {
        return Boolean.TRUE.equals(opt(name));
    }

    public boolean getBoolean(String name) throws JSONException {
        Object v = get(name);
        if (!(v instanceof Boolean)) throw new JSONException(name + " is not a boolean");
        return (Boolean) v;
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder();
        write(b, this);
        return b.toString();
    }

    static void write(StringBuilder b, Object v) {
        if (v instanceof JSONObject) {
            b.append('{');
            String comma = "";
            for (Map.Entry<String, Object> e : ((JSONObject) v).values.entrySet()) {
                b.append(comma);
                comma = ",";
                text(b, e.getKey());
                b.append(':');
                write(b, e.getValue());
            }
            b.append('}');
        } else if (v instanceof JSONArray) {
            b.append('[');
            for (int i = 0; i < ((JSONArray) v).length(); i++) {
                if (i > 0) b.append(',');
                write(b, ((JSONArray) v).opt(i));
            }
            b.append(']');
        } else if (v == null || v == NULL || v instanceof Boolean) {
            b.append(v);
        } else if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            b.append(d == (long) d ? Long.toString(((Number) v).longValue()) : v.toString());
        } else {
            text(b, v.toString());
        }
    }

    private static void text(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int special = "\b\f\n\r\t".indexOf(c);
            if (c == '"' || c == '\\' || c == '/') b.append('\\').append(c);
            else if (special >= 0) b.append('\\').append("bfnrt".charAt(special));
            else if (c < ' ') b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        b.append('"');
    }

    public static Object wrap(Object o) {
        if (o == null) return NULL;
        return o instanceof Collection ? new JSONArray((Collection<?>) o) : o;
    }
}
