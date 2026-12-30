package dev.crossbeat.core;

import java.io.IOException;
import java.io.InputStream;

/**
 * Reads a JSON file of any size one value at a time. It never holds more than a short text: whatever is skipped
 * or longer than asked for is only looked at, not kept. Nesting is limited, so a file can't overflow the stack.
 */
final class JsonStream {
    static final int MAX_DEPTH = 64;

    /** The file isn't valid JSON, or it breaks off. */
    static final class Malformed extends IOException {
        Malformed(String what) {
            super(what);
        }
    }

    private final InputStream in;
    private final byte[] buf = new byte[1 << 16];
    private int pos, end;

    /** The brackets that are open, and whether each already had something in it. */
    private final byte[] brackets = new byte[MAX_DEPTH];
    private final boolean[] begun = new boolean[MAX_DEPTH];
    private int depth;

    private final StringBuilder text = new StringBuilder();
    private boolean cut;

    /** @param in UTF-8, with or without a byte order mark */
    JsonStream(InputStream in) throws IOException {
        this.in = in;
        if (fill() && buf[0] == (byte) 0xef) {
            read();
            if (read() != 0xbb || read() != 0xbf) throw new Malformed("start of the file");
        }
    }

    /** The first character of the next value: a bracket, a quote, or the start of a number or word. */
    int peek() throws IOException {
        int c = nonSpace();
        if (c < 0) throw new Malformed("end of the file");
        pos--;
        return c;
    }

    /** Goes into the object or array that comes next. */
    void open() throws IOException {
        int c = nonSpace();
        if (c != '{' && c != '[') throw new Malformed("not an object or array");
        if (depth == MAX_DEPTH) throw new Malformed("nested too deeply");
        brackets[depth] = (byte) c;
        begun[depth++] = false;
    }

    /** The next key in the open object, cut to max characters, or null at its end, which is passed then. */
    String nextKey(int max) throws IOException {
        return key(max) ? text.toString() : null;
    }

    private boolean key(int max) throws IOException {
        int c = nonSpace();
        if (c == '}') {
            depth--;
            return false;
        }
        if (begun[depth - 1]) {
            if (c != ',') throw new Malformed("no comma between keys");
            c = nonSpace();
        }
        begun[depth - 1] = true;
        if (c != '"') throw new Malformed("no key");
        string(max);
        if (nonSpace() != ':') throw new Malformed("no colon after a key");
        return true;
    }

    /** Whether the open array has another value. At its end it's passed. */
    boolean nextItem() throws IOException {
        int c = nonSpace();
        if (c == ']') {
            depth--;
            return false;
        }
        if (begun[depth - 1]) {
            if (c != ',') throw new Malformed("no comma between values");
        } else {
            if (c < 0) throw new Malformed("end of the file");
            pos--;
        }
        begun[depth - 1] = true;
        return true;
    }

    /** The text that comes next, or null when it's longer than max. */
    String text(int max) throws IOException {
        if (nonSpace() != '"') throw new Malformed("not a text");
        string(max);
        return cut ? null : text.toString();
    }

    /** Passes the next value, whatever is in it. */
    void skip() throws IOException {
        int base = depth;
        boolean more = true;
        while (more) {
            int c = peek();
            if (c == '{' || c == '[') {
                open();
            } else if (c == '"') {
                pos++;
                string(-1);
            } else {
                word();
            }
            more = false;
            while (depth > base && !more) more = brackets[depth - 1] == '{' ? key(-1) : nextItem();
        }
    }

    /** Makes sure that nothing follows. */
    void end() throws IOException {
        if (nonSpace() >= 0) throw new Malformed("more after the end");
    }

    /** Reads up to the closing quote into text, which gets at most max characters. */
    private void string(int max) throws IOException {
        text.setLength(0);
        cut = false;
        for (; ; ) {
            int c = read();
            if (c == '"') return;
            if (c < 0) throw new Malformed("end of the file");
            if (c == '\\') c = escape();
            else if (c >= 0x80) c = utf8(c);
            if (text.length() < max) text.appendCodePoint(c);
            else cut = true;
        }
    }

    private int escape() throws IOException {
        int c = read();
        switch (c) {
            case '"': case '\\': case '/': return c;
            case 'b': return '\b';
            case 'f': return '\f';
            case 'n': return '\n';
            case 'r': return '\r';
            case 't': return '\t';
            case 'u': {
                int v = 0;
                for (int i = 0; i < 4; i++) {
                    int d = Character.digit(read(), 16);
                    if (d < 0) throw new Malformed("escape");
                    v = v << 4 | d;
                }
                return v;
            }
            default: throw new Malformed("escape");
        }
    }

    /** The rest of a character of several bytes. Anything that isn't one becomes the replacement character. */
    private int utf8(int c) throws IOException {
        int more = c >= 0xc2 && c < 0xe0 ? 1 : c >= 0xe0 && c < 0xf0 ? 2 : c >= 0xf0 && c < 0xf5 ? 3 : 0;
        if (more == 0) return 0xfffd;
        int v = c & 0x3f >> more;
        for (; more > 0; more--) {
            int d = read();
            if ((d & 0xc0) != 0x80 || d < 0) {
                if (d >= 0) pos--;
                return 0xfffd;
            }
            v = v << 6 | d & 0x3f;
        }
        return v > 0x10ffff || v >= 0xd800 && v < 0xe000 ? 0xfffd : v;
    }

    /** Passes a number, true, false, or null. */
    private void word() throws IOException {
        text.setLength(0);
        int c;
        while ((c = read()) >= 0) {
            if (c <= ' ' || c == ',' || c == ']' || c == '}' || c == ':' || c == '"' || c == '[' || c == '{') {
                pos--;
                break;
            }
            if (text.length() == 400) throw new Malformed("number");
            text.append((char) c);
        }
        String s = text.toString();
        if (!s.equals("true") && !s.equals("false") && !s.equals("null") && !isNumber(s)) throw new Malformed("value");
    }

    private static boolean isNumber(String s) {
        int i = s.startsWith("-") ? 1 : 0, from = i, n = s.length();
        while (i < n && digit(s.charAt(i))) i++;
        if (i == from) return false;
        if (i < n && s.charAt(i) == '.') {
            from = ++i;
            while (i < n && digit(s.charAt(i))) i++;
            if (i == from) return false;
        }
        if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            i++;
            if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
            from = i;
            while (i < n && digit(s.charAt(i))) i++;
            if (i == from) return false;
        }
        return i == n;
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    private int nonSpace() throws IOException {
        int c;
        do c = read(); while (c == ' ' || c == '\n' || c == '\r' || c == '\t');
        return c;
    }

    /** The next byte, or -1 at the end. After any other result, pos-- gives it back. */
    private int read() throws IOException {
        return pos < end || fill() ? buf[pos++] & 0xff : -1;
    }

    private boolean fill() throws IOException {
        pos = end = 0;
        int n = 0;
        while (n == 0) n = in.read(buf, 0, buf.length);
        if (n < 0) return false;
        end = n;
        return true;
    }
}
