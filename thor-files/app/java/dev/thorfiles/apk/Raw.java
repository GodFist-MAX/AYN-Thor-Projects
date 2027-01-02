package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.nio.charset.Charset;

/** Bytes from an app package, and the numbers in them. Whoever asks for something outside of them learns that the package is damaged. */
final class Raw {
    private final byte[] b;
    private final int from, size;

    Raw(byte[] b) {
        this(b, 0, b.length);
    }

    private Raw(byte[] b, int from, int size) {
        this.b = b;
        this.from = from;
        this.size = size;
    }

    static SourceException damaged() {
        return new SourceException(SourceException.Kind.DAMAGED, "This app package is damaged.");
    }

    static SourceException trap() {
        return new SourceException(SourceException.Kind.DAMAGED, "A list in this app package is far too long. It looks like a trap.");
    }

    int size() {
        return size;
    }

    private int at(long i, int n) throws SourceException {
        if (i < 0 || n < 0 || i > size - n) throw damaged();
        return from + (int) i;
    }

    int u8(long i) throws SourceException {
        return b[at(i, 1)] & 0xFF;
    }

    int u16(long i) throws SourceException {
        int k = at(i, 2);
        return b[k] & 0xFF | (b[k + 1] & 0xFF) << 8;
    }

    int i32(long i) throws SourceException {
        int k = at(i, 4);
        return b[k] & 0xFF | (b[k + 1] & 0xFF) << 8 | (b[k + 2] & 0xFF) << 16 | b[k + 3] << 24;
    }

    long u32(long i) throws SourceException {
        return i32(i) & 0xFFFFFFFFL;
    }

    long i64(long i) throws SourceException {
        return u32(i) | u32(i + 4) << 32;
    }

    Raw piece(long i, long n) throws SourceException {
        if (n < 0 || n > size) throw damaged();
        return new Raw(b, at(i, (int) n), (int) n);
    }

    byte[] bytes() {
        byte[] own = new byte[size];
        System.arraycopy(b, from, own, 0, size);
        return own;
    }

    /** How many bytes there are from here to the next zero. */
    int toZero(long i) throws SourceException {
        int a = at(i, 1), end = a;
        while (end < from + size && b[end] != 0) end++;
        if (end == from + size) throw damaged();
        return end - a;
    }

    String text(long i, int n, Charset charset) throws SourceException {
        return new String(b, at(i, n), n, charset);
    }
}
