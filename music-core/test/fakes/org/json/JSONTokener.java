package org.json;

/** Reads JSON text. Android's own is more lenient: it also takes unquoted text and ignores what follows a value. */
public class JSONTokener {
    private final String in;
    private int pos;

    public JSONTokener(String in) {
        this.in = in == null ? "" : in;
    }

    public Object nextValue() throws JSONException {
        char c = next();
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return text();
        pos--;
        return word();
    }

    private JSONObject object() throws JSONException {
        JSONObject o = new JSONObject();
        char c = next();
        if (c == '}') return o;
        for (; ; c = next()) {
            if (c != '"') throw error("a key was expected");
            String key = text();
            if (next() != ':') throw error("a colon was expected");
            o.put(key, nextValue());
            c = next();
            if (c == '}') return o;
            if (c != ',') throw error("a comma was expected");
        }
    }

    private JSONArray array() throws JSONException {
        JSONArray a = new JSONArray();
        if (next() == ']') return a;
        pos--;
        while (true) {
            a.put(nextValue());
            char c = next();
            if (c == ']') return a;
            if (c != ',') throw error("a comma was expected");
        }
    }

    private String text() throws JSONException {
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = raw();
            if (c == '"') return b.toString();
            if (c != '\\') {
                b.append(c);
                continue;
            }
            c = raw();
            int i = "bfnrt".indexOf(c);
            if (c == 'u') {
                if (pos + 4 > in.length()) throw error("the text ends");
                try {
                    b.append((char) Integer.parseInt(in.substring(pos, pos + 4), 16));
                } catch (NumberFormatException e) {
                    throw error("a bad escape");
                }
                pos += 4;
            } else {
                b.append(i < 0 ? c : "\b\f\n\r\t".charAt(i));
            }
        }
    }

    private Object word() throws JSONException {
        int from = pos;
        while (pos < in.length() && ",:]}{[\" \t\r\n".indexOf(in.charAt(pos)) < 0) pos++;
        String s = in.substring(from, pos);
        switch (s) {
            case "null": return JSONObject.NULL;
            case "true": return true;
            case "false": return false;
            default:
        }
        try {
            long l = Long.parseLong(s);
            if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) return (int) l;
            return l;
        } catch (NumberFormatException e) {
            try {
                return Double.valueOf(s);
            } catch (NumberFormatException e2) {
                throw error("a value was expected");
            }
        }
    }

    private char next() throws JSONException {
        char c;
        do c = raw(); while (c == ' ' || c == '\t' || c == '\r' || c == '\n');
        return c;
    }

    private char raw() throws JSONException {
        if (pos >= in.length()) throw error("the text ends");
        return in.charAt(pos++);
    }

    private JSONException error(String what) {
        return new JSONException(what + " at character " + pos);
    }
}
