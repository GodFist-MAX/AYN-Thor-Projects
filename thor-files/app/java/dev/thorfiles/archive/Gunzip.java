package dev.thorfiles.archive;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;

/** Unpacks .gz. Such a file can hold several packed pieces one after the other, which belong together. */
final class Gunzip extends Decoder {
    private final Feed in;
    private final Inflate piece;
    /** Where this piece started, in unpacked bytes. */
    private long start;
    /** Null while going on from a mark, where the sum of what came before isn't known. */
    private CRC32 sum = new CRC32();
    private final Sure sure = new Sure();
    private boolean done;
    private IOException broken;

    /** Starts at the head of a piece. */
    Gunzip(Feed in) throws IOException {
        this.in = in;
        head(in);
        piece = new Inflate(in, false);
        sure.starts(0);
    }

    Gunzip(Feed in, Mark m) throws IOException {
        this.in = in;
        start = m.start;
        sum = null;
        piece = new Inflate(in, false, m.inner);
    }

    static final class Mark extends Decoder.Mark {
        final Inflate.Mark inner;
        final long start;

        Mark(Inflate.Mark inner, long start) {
            super(start + inner.at);
            this.inner = inner;
            this.start = start;
        }

        @Override
        int cost() {
            return inner.cost();
        }
    }

    /** What the head of a .gz says. */
    static final class Head {
        /** The name as bytes, in an unknown encoding, or null. */
        byte[] name;
        /** In milliseconds, or -1. */
        long modified = -1;
    }

    static boolean fits(byte[] first) {
        return Feed.starts(first, 0x1F, 0x8B, 8);
    }

    /** Reads the head, up to where the packed data starts. */
    static Head head(Feed in) throws IOException {
        if (in.u8() != 0x1F || in.u8() != 0x8B) throw Fail.damaged("This isn't a .gz file.");
        if (in.u8() != 8) throw Fail.unsupported("This .gz file was packed with an unknown method.");
        Head h = new Head();
        int flags = in.u8();
        long time = in.u32();
        if (time != 0) h.modified = time * 1000;
        in.skip(2);
        if ((flags & 4) != 0) in.skip(in.u16());
        if ((flags & 8) != 0) h.name = text(in);
        if ((flags & 16) != 0) text(in);
        if ((flags & 2) != 0) in.skip(2);
        return h;
    }

    private static byte[] text(Feed in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.u8()) != 0; ) if (b.size() < 4096) b.write(c);
        return b.toByteArray();
    }

    @Override
    Mark mark() {
        Inflate.Mark m = done || broken != null ? null : piece.mark();
        return m == null ? null : new Mark(m, start);
    }

    @Override
    long at() {
        return start + piece.at();
    }

    @Override
    Sure sure() {
        return sure;
    }

    @Override
    int read(byte[] b, int off, int len) throws IOException {
        if (broken != null) throw broken;
        while (!done) {
            int n;
            try {
                n = piece.read(b, off, len);
            } catch (Fail.Cut e) {
                throw broken = whole() ? Fail.damaged("This file is damaged: its packed data makes no sense.") : e;
            }
            if (n >= 0) {
                if (sum != null) sum.update(b, off, n);
                return n;
            }
            try {
                finish();
            } catch (IOException e) {
                broken = e;
                throw e;
            }
        }
        return -1;
    }

    /** Whether the end of the file is there. Its last four bytes are the size of what was packed then: about what came out, or one that a .tar can have. */
    private boolean whole() throws IOException {
        if (in.size() < 18 || in.size() == Long.MAX_VALUE) return false;
        in.seek(in.size() - 4);
        long size = in.u32();
        return size > 0 && size % 512 == 0 || Math.abs(size - (piece.at() & 0xFFFFFFFFL)) < (64 << 10) + piece.at() / 20;
    }

    /** Checks the piece that has just ended and looks for another one. */
    private void finish() throws IOException {
        piece.giveBack();
        long wanted = in.u32(), size = in.u32();
        if (sum != null && sum.getValue() != wanted || (piece.at() & 0xFFFFFFFFL) != size) {
            throw Fail.damaged("This file is damaged: its checksum is wrong.");
        }
        if (sum != null) sure.ends(at());
        while (in.need(1) > 0 && in.buf[in.pos] == 0) in.pos++;
        // Anything else behind the last piece isn't part of the file. gzip skips it as well.
        if (in.need(3) < 3 || (in.buf[in.pos] & 0xFF) != 0x1F || (in.buf[in.pos + 1] & 0xFF) != 0x8B || in.buf[in.pos + 2] != 8) {
            done = true;
            return;
        }
        start += piece.at();
        head(in);
        piece.again();
        sum = new CRC32();
        sure.starts(start);
    }
}
