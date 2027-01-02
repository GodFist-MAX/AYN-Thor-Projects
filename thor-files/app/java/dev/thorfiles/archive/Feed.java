package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.Arrays;

/**
 * Reads a channel from any position. Single headers cost small reads. While the reading goes straight on, the reads
 * get larger, which is what a server needs.
 */
final class Feed implements Closeable {
    private static final int SMALLEST = 16 << 10, LARGEST = 256 << 10;
    /** Bytes that stay in the buffer behind the reader, for decoders that took a few too many. */
    private static final int BACK = 8;
    /** Room behind the last byte. Zeros follow the end of the data, so a decoder needs to look for it only now and then. */
    static final int SPARE = 32;

    private final SeekableByteChannel channel;
    private final Stop stop;
    private final long size;
    /** The unread bytes are those from pos to end. Decoders take them from here directly. */
    byte[] buf = new byte[BACK + SMALLEST + SPARE];
    int pos, end;
    /** Where the channel goes on behind the buffer. */
    private long behind;
    private boolean moved = true;
    private int next = SMALLEST;

    Feed(SeekableByteChannel channel, Stop stop) throws IOException {
        this.channel = channel;
        this.stop = stop;
        long n = channel.size();
        size = n < 0 ? Long.MAX_VALUE : n;
    }

    /** As large as can be if only the end of the data tells. */
    long size() {
        return size;
    }

    long position() {
        return behind - (end - pos);
    }

    void seek(long to) throws IOException {
        if (to < 0) throw Fail.damaged("This archive is damaged: it points to a place before its start.");
        long inside = to - (behind - end);
        if (inside >= 0 && inside <= end) {
            pos = (int) inside;
            return;
        }
        pos = end = 0;
        behind = to;
        moved = true;
        next = SMALLEST;
    }

    void skip(long n) throws IOException {
        seek(position() + n);
    }

    /** Has at least n bytes ready in the buffer, unless the data ends before that. Returns how many are ready. */
    int need(int n) throws IOException {
        while (end - pos < n) if (!more(n)) break;
        return end - pos;
    }

    private boolean more(int n) throws IOException {
        stop.check();
        int room = Math.max(next, n);
        if (buf.length - SPARE - pos < room) {
            int back = Math.min(pos, BACK);
            byte[] to = buf.length >= back + room + SPARE ? buf : new byte[BACK + room + SPARE];
            System.arraycopy(buf, pos - back, to, 0, back + end - pos);
            end -= pos - back;
            pos = back;
            buf = to;
        }
        int got = -1;
        if (behind < size) {
            if (moved) {
                channel.position(behind);
                moved = false;
            }
            int want = (int) Math.min(Math.min(buf.length - SPARE - end, next), size - behind);
            got = channel.read(ByteBuffer.wrap(buf, end, want));
        }
        if (got <= 0) {
            Arrays.fill(buf, end, end + SPARE, (byte) 0);
            return false;
        }
        end += got;
        behind += got;
        if (next < LARGEST) next *= 2;
        return true;
    }

    /** The next byte, or -1 at the end. */
    int read() throws IOException {
        if (pos == end && need(1) == 0) return -1;
        return buf[pos++] & 0xFF;
    }

    /** Up to len bytes, or -1 at the end. */
    int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (pos == end && need(1) == 0) return -1;
        int n = Math.min(len, end - pos);
        System.arraycopy(buf, pos, b, off, n);
        pos += n;
        return n;
    }

    /** Exactly len bytes, or the exception for a file that is cut off. */
    void full(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            int n = read(b, off, len);
            if (n < 0) throw Fail.cut();
            off += n;
            len -= n;
        }
    }

    /** As many bytes as an archive says. A number that is made up takes no more memory than the file has bytes. */
    byte[] bytes(long len, int most, String what) throws IOException {
        if (len < 0 || len > most) throw Fail.damaged("This archive is damaged: " + what + " has an impossible size.");
        if (len > size - position()) throw Fail.cut();
        byte[] b = new byte[(int) len];
        full(b, 0, b.length);
        return b;
    }

    int u8() throws IOException {
        int b = read();
        if (b < 0) throw Fail.cut();
        return b;
    }

    int u16() throws IOException {
        int a = u8();
        return a | u8() << 8;
    }

    long u32() throws IOException {
        long a = u16();
        return a | (long) u16() << 16;
    }

    long i64() throws IOException {
        long a = u32();
        return a | u32() << 32;
    }

    @Override
    public void close() throws IOException {
        buf = new byte[0];
        pos = end = 0;
        channel.close();
    }

    static int u16(byte[] b, int at) {
        return b[at] & 0xFF | (b[at + 1] & 0xFF) << 8;
    }

    static long u32(byte[] b, int at) {
        return u16(b, at) | (long) u16(b, at + 2) << 16;
    }

    static long i64(byte[] b, int at) {
        return u32(b, at) | u32(b, at + 4) << 32;
    }

    /** Whether the bytes start with these. */
    static boolean starts(byte[] b, int... with) {
        if (b.length < with.length) return false;
        for (int i = 0; i < with.length; i++) if ((b[i] & 0xFF) != with[i]) return false;
        return true;
    }
}
