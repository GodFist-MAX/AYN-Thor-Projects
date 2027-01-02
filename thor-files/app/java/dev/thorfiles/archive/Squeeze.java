package dev.thorfiles.archive;

import org.tukaani.xz.ArrayCache;
import org.tukaani.xz.BasicArrayCache;
import org.tukaani.xz.FinishableOutputStream;
import org.tukaani.xz.FinishableWrapperOutputStream;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.UnsupportedOptionsException;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.zip.Deflater;

/** Packs pieces of data. Any number of threads can use it at once. */
final class Squeeze implements Closeable {
    /** So far back Deflate finds what repeats. */
    static final int LOOK_BACK = 32 << 10;
    /** An empty piece that ends a Deflate stream. */
    static final byte[] END = {3, 0};
    private static final int STORED = 65_535, SAMPLE = 32 << 10;

    private final int level;
    private final LZMA2Options options;
    private final ArrayCache arrays = new BasicArrayCache();
    private final ConcurrentLinkedQueue<Deflater> idle = new ConcurrentLinkedQueue<>(), quick = new ConcurrentLinkedQueue<>();

    Squeeze(Packer.Level level) {
        // Without packing, only the list of a .7z comes here.
        boolean fast = level == Packer.Level.FAST || level == Packer.Level.STORE, best = level == Packer.Level.BEST;
        this.level = fast ? 2 : best ? 9 : 6;
        try {
            options = new LZMA2Options(fast ? 1 : best ? 7 : 5);
            // The larger it is, the more memory each thread takes, and the fewer of them fit.
            options.setDictSize(fast ? 1 << 20 : best ? 8 << 20 : 2 << 20);
        } catch (UnsupportedOptionsException e) {
            throw new IllegalStateException(e);
        }
    }

    int dictionary() {
        return options.getDictSize();
    }

    /** The memory that one call of {@link #lzma2} takes, in bytes. */
    long memory() {
        return options.getEncoderMemoryUsage() * 1024L;
    }

    /** Whether these bytes get smaller, by a look at some of them. Photos, films and archives mostly don't. */
    boolean packs(byte[] b, int off, int len) {
        int n = Math.min(len, SAMPLE);
        if (n == 0) return false;
        Deflater d = take(quick, 1);
        try {
            d.setInput(b, off + (len - n) / 2, n);
            d.finish();
            byte[] out = new byte[n + 64];
            int got = d.deflate(out);
            return d.finished() && got < n - n / 32;
        } finally {
            give(quick, d);
        }
    }

    private static Deflater take(ConcurrentLinkedQueue<Deflater> from, int level) {
        Deflater d = from.poll();
        return d == null ? new Deflater(level, true) : d;
    }

    private static void give(ConcurrentLinkedQueue<Deflater> to, Deflater d) {
        d.reset();
        to.add(d);
    }

    /**
     * A piece of a Deflate stream. The bytes in front of it, as many as back says, are those that came before it in the
     * same stream. Without last, more can follow, and {@link #END} has to.
     */
    Buf deflate(byte[] b, int off, int len, int back, boolean last) {
        if (!packs(b, off, len)) return stored(b, off, len, last);
        int most = len + 5 * (len / STORED + 1);
        byte[] out = new byte[most];
        Deflater d = take(idle, level);
        int n = 0;
        try {
            if (back > 0) d.setDictionary(b, off - back, back);
            d.setInput(b, off, len);
            if (last) d.finish();
            while (n < most) {
                int k = d.deflate(out, n, most - n, last ? Deflater.NO_FLUSH : Deflater.SYNC_FLUSH);
                n += k;
                if (last ? d.finished() : n < most) break;
            }
        } finally {
            give(idle, d);
        }
        if (n >= most) return stored(b, off, len, last);
        return Buf.of(out, n);
    }

    /** As it is, in the form that a Deflate stream has for that. */
    static Buf stored(byte[] b, int off, int len, boolean last) {
        Buf out = new Buf(len + 5 * (len / STORED + 1));
        do {
            int n = Math.min(len, STORED);
            out.u8(last && n == len ? 1 : 0).u16(n).u16(~n);
            out.write(b, off, n);
            off += n;
            len -= n;
        } while (len > 0);
        return out;
    }

    /** A piece of an LZMA2 stream that needs nothing from before it. A 0 has to follow the last piece. */
    Buf lzma2(byte[] b, int off, int len) throws IOException {
        Buf out = new Buf(len / 2 + 1024);
        try (FinishableOutputStream z = options.getOutputStream(new FinishableWrapperOutputStream(out), arrays)) {
            z.write(b, off, len);
            z.finish();
        }
        out.cut(1);
        return out;
    }

    /** The same without packing, which is as fast as copying. */
    static Buf loose(byte[] b, int off, int len) {
        int most = 64 << 10;
        Buf out = new Buf(len + 3 * (len / most + 1));
        for (boolean first = true; len > 0; first = false) {
            int n = Math.min(len, most);
            // 1 also forgets everything from before.
            out.u8(first ? 1 : 2).u8(n - 1 >> 8).u8(n - 1);
            out.write(b, off, n);
            off += n;
            len -= n;
        }
        return out;
    }

    /** The size of the dictionary in the form in which .xz and .7z store it. */
    static int code(int dictionary) {
        int code = 0;
        while ((2L | code & 1) << code / 2 + 11 < dictionary) code++;
        return code;
    }

    @Override
    public void close() {
        for (Deflater d; (d = idle.poll()) != null; ) d.end();
        for (Deflater d; (d = quick.poll()) != null; ) d.end();
    }
}
