package dev.thorfiles.net;

import dev.thorfiles.fs.SourceException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** File names as servers and addresses write them. */
public final class Names {
    private static final String HEX = "0123456789ABCDEF";

    private Names() {
    }

    /**
     * Reads a name that should be UTF-8. A byte that isn't becomes a lone surrogate (0x80 is U+DC80), so that the same
     * name goes back to the server unchanged and the file can still be opened, renamed or deleted.
     */
    public static String decode(byte[] b, int from, int to) {
        StringBuilder out = new StringBuilder(to - from);
        int i = from;
        while (i < to) {
            int c = b[i] & 0xff;
            if (c < 0x80) {
                out.append((char) c);
                i++;
                continue;
            }
            int more = c >= 0xf0 && c < 0xf5 ? 3 : c >= 0xe0 && c < 0xf0 ? 2 : c >= 0xc2 && c < 0xe0 ? 1 : 0;
            int value = more == 3 ? c & 0x07 : more == 2 ? c & 0x0f : c & 0x1f;
            boolean good = more > 0 && i + more < to;
            for (int k = 1; good && k <= more; k++) {
                int next = b[i + k] & 0xff;
                if ((next & 0xc0) != 0x80) good = false;
                value = value << 6 | next & 0x3f;
            }
            if (good && (more == 2 && (value < 0x800 || value >= 0xd800 && value < 0xe000)
                    || more == 3 && (value < 0x10000 || value > 0x10ffff))) good = false;
            if (good) {
                out.appendCodePoint(value);
                i += more + 1;
            } else {
                out.append((char) (0xdc00 | c));
                i++;
            }
        }
        return out.toString();
    }

    static String decode(byte[] b) {
        return decode(b, 0, b.length);
    }

    /** The bytes that {@link #decode} made this name from. */
    public static byte[] encode(String name) {
        boolean odd = false;
        for (int i = 0; i < name.length() && !odd; i++) odd = escaped(name, i);
        if (!odd) return name.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(name.length() + 16);
        int from = 0;
        for (int i = 0; i <= name.length(); i++) {
            if (i < name.length() && !escaped(name, i)) continue;
            byte[] plain = name.substring(from, i).getBytes(StandardCharsets.UTF_8);
            out.write(plain, 0, plain.length);
            if (i < name.length()) out.write(name.charAt(i) & 0xff);
            from = i + 1;
        }
        return out.toByteArray();
    }

    private static boolean escaped(String name, int i) {
        char c = name.charAt(i);
        return c >= 0xdc80 && c <= 0xdcff && (i == 0 || !Character.isHighSurrogate(name.charAt(i - 1)));
    }

    /** False if a part of the name couldn't be read. Most storages take no such name. */
    public static boolean whole(String name) {
        return name.codePoints().noneMatch(c -> c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE);
    }

    /** For servers that use an older character set. */
    static String decode(byte[] b, int from, int to, Charset set) {
        return StandardCharsets.UTF_8.equals(set) ? decode(b, from, to) : new String(b, from, to - from, set);
    }

    static byte[] encode(String name, Charset set) throws SourceException {
        if (StandardCharsets.UTF_8.equals(set)) return encode(name);
        if (!set.newEncoder().canEncode(name)) {
            throw new SourceException(SourceException.Kind.BAD_NAME,
                    "This server's character set, " + set.name() + ", can't write this name.");
        }
        return name.getBytes(set);
    }

    /** A path as it stands in an address. Everything that could mean something else there is written as %XX. */
    public static String escape(String path) {
        StringBuilder out = new StringBuilder(path.length() + 16);
        for (byte b : encode(path)) {
            char c = (char) (b & 0xff);
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || "-._~/".indexOf(c) >= 0) out.append(c);
            else out.append('%').append(HEX.charAt(c >> 4)).append(HEX.charAt(c & 15));
        }
        return out.toString();
    }

    /** One part of a path in an address, without its %XX. */
    public static String unescape(String part) {
        byte[] in = encode(part);
        byte[] out = new byte[in.length];
        int n = 0;
        for (int i = 0; i < in.length; i++) {
            int a = in[i] == '%' && i + 2 < in.length ? Character.digit(in[i + 1], 16) : -1;
            int b = a < 0 ? -1 : Character.digit(in[i + 2], 16);
            if (b < 0) {
                out[n++] = in[i];
            } else {
                out[n++] = (byte) (a << 4 | b);
                i += 2;
            }
        }
        return decode(out, 0, n);
    }
}
