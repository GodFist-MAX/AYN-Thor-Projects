package dev.thorfiles.archive;

import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Makes a .tar, packed or not. It is a single stream, so each file's size has to be known before its first byte. */
final class TarWriter extends Writer {
    private static final int BLOCK = 512, RECORD = 20 * BLOCK;
    private static final long LONGEST = 0_77777777777L;

    private final Wrap to;
    private final byte[] piece = new byte[256 << 10];
    private long at;

    TarWriter(Packer.Work w, int piece) throws IOException {
        super(w);
        to = w.options.kind == Packer.Kind.TAR_GZ ? Wrap.gzip(w.out, w.line, w.squeeze)
                : w.options.kind == Packer.Kind.TAR_XZ ? Wrap.xz(w.out, w.line, w.squeeze, piece) : Wrap.none(w.out);
    }

    private void write(byte[] b, int off, int len) throws IOException {
        to.write(b, off, len);
        at += len;
    }

    private void zeros(long n) throws IOException {
        byte[] none = new byte[BLOCK];
        for (; n > 0; n -= BLOCK) write(none, 0, (int) Math.min(n, BLOCK));
    }

    private static void octal(byte[] b, int off, int len, long v) {
        byte[] s = String.format(Locale.ROOT, "%0" + (len - 1) + "o", v).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(s, 0, b, off, s.length);
    }

    private static void text(byte[] b, int off, byte[] s, int from, int len) {
        System.arraycopy(s, from, b, off, len);
    }

    private void head(byte[] name, char type, long size, long time) throws IOException {
        byte[] b = new byte[BLOCK];
        // A name that is longer than its field can be cut at a slash, and its front goes into a second field.
        int cut = 0;
        if (name.length > 100) for (int i = Math.min(155, name.length - 2); i > 0 && cut == 0; i--) if (name[i] == '/' && name.length - i - 1 <= 100) cut = i;
        if (cut > 0) {
            text(b, 345, name, 0, cut);
            text(b, 0, name, cut + 1, name.length - cut - 1);
        } else {
            text(b, 0, name, 0, Math.min(100, name.length));
        }
        octal(b, 100, 8, type == '5' ? 0755 : 0644);
        octal(b, 108, 8, 0);
        octal(b, 116, 8, 0);
        octal(b, 124, 12, Math.min(size, LONGEST));
        octal(b, 136, 12, Math.min(Math.max(0, time / 1000), LONGEST));
        b[156] = (byte) type;
        text(b, 257, new byte[] {'u', 's', 't', 'a', 'r', 0, '0', '0'}, 0, 8);
        for (int i = 148; i < 156; i++) b[i] = ' ';
        long sum = 0;
        for (byte x : b) sum += x & 0xFF;
        octal(b, 148, 7, sum);
        b[154] = 0;
        write(b, 0, BLOCK);
    }

    private static boolean fits(byte[] name) {
        if (!Encodings.plain(name)) return false;
        if (name.length <= 100) return true;
        for (int i = Math.min(155, name.length - 2); i > 0; i--) if (name[i] == '/' && name.length - i - 1 <= 100) return true;
        return false;
    }

    /** What doesn't fit into the old fields stands in a small file in front, which newer programs read. */
    private void item(String path, char type, long size, long time) throws IOException {
        byte[] name = path.getBytes(StandardCharsets.UTF_8);
        Buf more = new Buf(64);
        if (!fits(name)) line(more, "path", name);
        if (size > LONGEST) line(more, "size", Long.toString(size).getBytes(StandardCharsets.US_ASCII));
        if (more.size() > 0) {
            head("PaxHeaders/next".getBytes(StandardCharsets.US_ASCII), 'x', more.size(), time);
            write(more.array(), 0, more.size());
            zeros(-more.size() & BLOCK - 1);
        }
        head(name, type, size, time);
    }

    /** The length in front counts itself too. */
    private static void line(Buf to, String key, byte[] value) {
        int rest = key.length() + value.length + 3, n = rest + 1;
        while (Integer.toString(n).length() + rest != n) n = Integer.toString(n).length() + rest;
        to.add((n + " " + key + "=").getBytes(StandardCharsets.US_ASCII)).add(value).u8('\n');
    }

    @Override
    void folder(Packer.Item i) throws IOException {
        w.ahead.end();
        item(i.name + "/", '5', 0, i.modified);
    }

    @Override
    void small(Packer.Item i, Small s) throws IOException {
        item(i.name, '0', s.bytes.length, i.modified);
        write(s.bytes, 0, s.bytes.length);
        zeros(-s.bytes.length & BLOCK - 1);
        done(i, 0);
    }

    /** Once the head is written, exactly as many bytes have to follow as it says. */
    @Override
    void large(Packer.Item i) throws IOException {
        long size = i.size < 0 ? measured(i) : 0, at = 0;
        try (Large in = new Large(i)) {
            if (in.size >= 0) size = in.size;
            int n = in.read(piece, 0, (int) Math.min(size, piece.length));
            if (n == 0 && in.failed != null) {
                gone(i, in.failed, 0);
                return;
            }
            item(i.name, '0', size, i.modified);
            while (n > 0) {
                write(piece, 0, n);
                at += n;
                w.moved(n, 0);
                n = in.read(piece, 0, (int) Math.min(size - at, piece.length));
            }
            zeros(size - at);
            zeros(-size & BLOCK - 1);
            if (in.failed != null || at < size) w.cut(i, in.failed);
        }
        done(i, at);
    }

    /** Of some files in archives nobody knows the size before they were read once. */
    private long measured(Packer.Item i) throws StoppedException {
        long all = 0;
        try (Large in = new Large(i)) {
            if (in.size >= 0) return in.size;
            for (int n; (n = in.read(piece, 0, piece.length)) > 0; ) all += n;
        }
        return all;
    }

    @Override
    void finish() throws IOException {
        w.ahead.end();
        zeros(2 * BLOCK);
        zeros(Math.floorMod(-at, (long) RECORD));
        to.end();
    }
}
