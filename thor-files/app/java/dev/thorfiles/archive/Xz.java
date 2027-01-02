package dev.thorfiles.archive;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.Arrays;
import java.util.zip.CRC32;

/**
 * Unpacks .xz: one or more streams, each with blocks that don't need each other and an index of them at its end. Most
 * such files have a single block, so there are marks inside blocks as well.
 */
final class Xz extends Decoder {
    private static final int[] SUM_SIZES = {0, 4, 4, 4, 8, 8, 8, 16, 16, 16, 32, 32, 32, 64, 64, 64};
    /** The most memory that an index may take, in blocks. */
    private static final int MOST_BLOCKS = 1 << 20;

    private final Feed in;
    private int kind;
    private Decoder block;
    private Sum sum;
    private long at;
    /** Of the current block: where it starts, in the file and unpacked, and what its head says, or -1. */
    private long blockFrom, blockAt, dataFrom, packed, unpacked;
    /** Blocks since the stream's start, to compare with its index. -1 after starting in the middle. */
    private long blocks, blockBytes, packedBytes;
    private boolean done;
    /** Where to go on in the block that is opened next, or null for its start. */
    private Decoder.Mark inside;
    private final Sure sure = new Sure();
    private IOException broken;

    /** Starts at the head of a stream. */
    Xz(Feed in) throws IOException {
        this.in = in;
        head();
    }

    Xz(Feed in, Mark m) throws IOException {
        this.in = in;
        kind = m.kind;
        at = m.block;
        blocks = -1;
        in.seek(m.from);
        if (m.inner == null) return;
        inside = m.inner;
        block();
        sum = null;
        sure.from = -1;
        at = m.at;
    }

    static final class Mark extends Decoder.Mark {
        final long from, block;
        final int kind;
        final Decoder.Mark inner;

        /** A place inside a block, or its start if inner is null. */
        Mark(long from, long block, int kind, Decoder.Mark inner) {
            super(inner == null ? block : block + inner.at);
            this.from = from;
            this.block = block;
            this.kind = kind;
            this.inner = inner;
        }

        @Override
        int cost() {
            return inner == null ? 48 : inner.cost();
        }
    }

    static boolean fits(byte[] first) {
        return Feed.starts(first, 0xFD, '7', 'z', 'X', 'Z', 0);
    }

    @Override
    Mark mark() throws IOException {
        if (done || broken != null) return null;
        if (block == null) return new Mark(in.position(), at, kind, null);
        Decoder.Mark inner = block.mark();
        return inner == null ? null : new Mark(blockFrom, blockAt, kind, inner);
    }

    @Override
    long weight() {
        return block == null ? 0 : block.weight();
    }

    @Override
    long at() {
        return at;
    }

    @Override
    Sure sure() {
        return sure;
    }

    @Override
    int read(byte[] b, int off, int len) throws IOException {
        if (broken != null) throw broken;
        if (len <= 0) return 0;
        try {
            while (!done) {
                if (block == null && !block()) continue;
                int n = block.read(b, off, len);
                if (n < 0) {
                    blockEnds();
                    continue;
                }
                if (unpacked >= 0 && at + n - blockAt > unpacked) throw damaged();
                if (sum != null) sum.add(b, off, n);
                at += n;
                return n;
            }
            return -1;
        } catch (IOException e) {
            broken = e;
            throw e;
        }
    }

    private void head() throws IOException {
        byte[] h = new byte[12];
        in.full(h, 0, 12);
        if (!fits(h)) throw Fail.damaged("This isn't an .xz file.");
        kind = flags(h, 6, 8);
        blocks = blockBytes = packedBytes = 0;
    }

    /** The kind of checksum, from the two bytes that say it at both ends of a stream. */
    private static int flags(byte[] b, int at, int sumAt) throws IOException {
        if (crc(b, at, 2) != Feed.u32(b, sumAt)) throw damaged();
        if (b[at] != 0 || (b[at + 1] & 0xF0) != 0) throw Fail.unsupported("This .xz file is of a newer kind than this app knows.");
        return b[at + 1];
    }

    /** Opens the next block. False if the stream's index comes instead. */
    private boolean block() throws IOException {
        blockFrom = in.position();
        int size = in.u8();
        if (size == 0) {
            index();
            return false;
        }
        size = (size + 1) * 4;
        byte[] h = new byte[size];
        h[0] = (byte) (size / 4 - 1);
        in.full(h, 1, size - 1);
        if (crc(h, 0, size - 4) != Feed.u32(h, size - 4)) throw damaged();
        int flags = h[1];
        if ((flags & 0x3C) != 0) throw Fail.unsupported("This .xz file is of a newer kind than this app knows.");
        int[] p = {2};
        int end = size - 4;
        packed = (flags & 0x40) != 0 ? number(h, p, end) : -1;
        unpacked = (flags & 0x80) != 0 ? number(h, p, end) : -1;
        int filters = (flags & 3) + 1;
        int[] ids = new int[filters];
        byte[][] properties = new byte[filters][];
        for (int i = 0; i < filters; i++) {
            long id = number(h, p, end), n = number(h, p, end);
            if (n > end - p[0]) throw damaged();
            ids[i] = (int) Math.min(id, Integer.MAX_VALUE);
            properties[i] = Arrays.copyOfRange(h, p[0], p[0] + (int) n);
            p[0] += (int) n;
        }
        byte[] last = properties[filters - 1];
        if (ids[filters - 1] != 0x21 || last.length != 1) throw Fail.unsupported("This .xz file was packed with an unknown method.");
        dataFrom = in.position();
        Decoder.Mark[] marks = new Decoder.Mark[filters];
        marks[0] = inside;
        for (int i = 1; i < filters && inside != null; i++) marks[i] = ((Filters.Mark) marks[i - 1]).below;
        inside = null;
        Decoder.Mark m = marks[filters - 1];
        block = m == null ? Lzma.two(in, dictionary(last[0])) : new Lzma(in, (Lzma.Mark) m);
        for (int i = filters - 2; i >= 0; i--) block = Filters.undo(block, ids[i], properties[i], marks[i]);
        blockAt = at;
        sum = switch (kind) {
            case 1 -> Sum.crc32();
            case 4 -> Sum.crc64();
            case 10 -> Sum.sha256();
            default -> null;
        };
        if (sum != null) sure.starts(at);
        return true;
    }

    /** The size of the dictionary, from the one byte that .xz and .7z store for it. */
    static int dictionary(int b) throws IOException {
        if (b < 0 || b > 40) throw damaged();
        // Android can't give more than 2 GB to one array. What doesn't fit the memory is found out later.
        return b >= 38 ? Integer.MAX_VALUE - 64 : (2 | b & 1) << b / 2 + 11;
    }

    private void blockEnds() throws IOException {
        long size = in.position() - dataFrom;
        if (packed >= 0 && packed != size || unpacked >= 0 && unpacked != at - blockAt) throw damaged();
        for (long n = size; (n & 3) != 0; n++) if (in.u8() != 0) throw damaged();
        byte[] wanted = new byte[SUM_SIZES[kind]];
        in.full(wanted, 0, wanted.length);
        if (sum != null) {
            if (!Arrays.equals(sum.value(), wanted)) throw Fail.damaged("This file is damaged: its checksum is wrong.");
            sure.ends(at);
        }
        block.close();
        block = null;
        if (blocks >= 0) {
            blocks++;
            blockBytes += at - blockAt;
            packedBytes += dataFrom - blockFrom + size + wanted.length;
        }
    }

    /** Reads over the index at the end of a stream, and looks for another stream. */
    private void index() throws IOException {
        long from = in.position() - 1;
        CRC32 c = new CRC32();
        c.update(0);
        long records = number(c), bytes = 0, packedSum = 0;
        if (blocks >= 0 && records != blocks) throw damaged();
        for (long i = 0; i < records; i++) {
            packedSum += number(c);
            bytes += number(c);
        }
        if (blocks >= 0 && (bytes != blockBytes || packedSum != packedBytes)) throw damaged();
        while ((in.position() - from & 3) != 0) {
            if (in.u8() != 0) throw damaged();
            c.update(0);
        }
        long size = in.position() - from + 4;
        if (c.getValue() != in.u32()) throw damaged();
        byte[] f = new byte[12];
        in.full(f, 0, 12);
        if (f[10] != 'Y' || f[11] != 'Z' || crc(f, 4, 6) != Feed.u32(f, 0) || (Feed.u32(f, 4) + 1) * 4 != size || f[8] != 0 || f[9] != kind) throw damaged();
        int zeros = 0;
        while (in.need(1) > 0 && in.buf[in.pos] == 0) {
            in.pos++;
            zeros++;
        }
        if (in.need(1) == 0) {
            done = true;
            return;
        }
        if ((zeros & 3) != 0) throw damaged();
        head();
    }

    /** A number of .xz, seven bits in each byte. */
    private long number(CRC32 c) throws IOException {
        long v = 0;
        for (int i = 0; i < 9; i++) {
            int b = in.u8();
            c.update(b);
            v |= (long) (b & 0x7F) << 7 * i;
            if (b < 0x80) return v;
        }
        throw damaged();
    }

    private static long number(byte[] b, int[] at, int end) throws IOException {
        long v = 0;
        for (int i = 0; i < 9 && at[0] < end; i++) {
            int c = b[at[0]++];
            v |= (long) (c & 0x7F) << 7 * i;
            if (c >= 0) return v;
        }
        throw damaged();
    }

    private static long crc(byte[] b, int from, int len) {
        CRC32 c = new CRC32();
        c.update(b, from, len);
        return c.getValue();
    }

    private static IOException damaged() {
        return Fail.damaged("This file is damaged: its packed data makes no sense.");
    }

    @Override
    public void close() throws IOException {
        if (block != null) block.close();
        done = true;
    }

    /** All blocks of a file, read from the indexes at the ends of its streams. */
    static final class Blocks {
        private long[] from = new long[16], at = new long[16];
        private byte[] kind = new byte[16];
        private int count;
        private long size;

        /** Null if the end of the file is damaged or missing. Then the file can only be read from its start. */
        static Blocks read(Feed in) throws IOException {
            Blocks all = new Blocks();
            long end = in.size();
            int padding = 0;
            try {
                while (end > 0) {
                    in.seek(Math.max(0, end - 4));
                    if (in.u32() == 0) {
                        end -= 4;
                        if ((padding += 4) > 1 << 20) return null;
                        continue;
                    }
                    end = all.stream(in, end);
                    if (end < 0) return null;
                    padding = 0;
                }
            } catch (SourceException e) {
                return null;
            }
            all.turn();
            return all;
        }

        /** Takes the blocks of the stream that ends there, last one first. Returns where it starts, or -1. */
        private long stream(Feed in, long end) throws IOException {
            if (end < 32) return -1;
            byte[] f = new byte[12];
            in.seek(end - 12);
            in.full(f, 0, 12);
            if (f[10] != 'Y' || f[11] != 'Z' || crc(f, 4, 6) != Feed.u32(f, 0) || f[8] != 0 || (f[9] & 0xF0) != 0) return -1;
            long index = (Feed.u32(f, 4) + 1) * 4, from = end - 12 - index;
            if (from < 12 || index > 16L * MOST_BLOCKS) return -1;
            in.seek(from);
            byte[] b = new byte[(int) index];
            in.full(b, 0, b.length);
            if (crc(b, 0, b.length - 4) != Feed.u32(b, b.length - 4) || b[0] != 0) return -1;
            int[] p = {1};
            long records = number(b, p, b.length - 4);
            if (records > MOST_BLOCKS - count) return -1;
            long[] packed = new long[(int) records], unpacked = new long[(int) records];
            long all = 0;
            for (int i = 0; i < records; i++) {
                packed[i] = number(b, p, b.length - 4) + 3 & ~3L;
                unpacked[i] = number(b, p, b.length - 4);
                all += packed[i];
                if (packed[i] <= 0 || all < 0 || all > from) return -1;
            }
            long start = from - all - 12;
            if (start < 0) return -1;
            long block = from;
            for (int i = (int) records - 1; i >= 0; i--) {
                block -= packed[i];
                size += unpacked[i];
                if (size < 0) return -1;
                add(block, unpacked[i], f[9]);
            }
            return start;
        }

        private void add(long block, long unpacked, byte sum) {
            if (count == from.length) {
                from = Arrays.copyOf(from, count * 2);
                at = Arrays.copyOf(at, count * 2);
                kind = Arrays.copyOf(kind, count * 2);
            }
            from[count] = block;
            at[count] = unpacked;
            kind[count++] = sum;
        }

        /** Puts the first block first, and turns the sizes into places. */
        private void turn() {
            long place = size;
            for (int i = 0; i < count; i++) at[i] = place -= at[i];
            for (int i = 0, k = count - 1; i < k; i++, k--) {
                long f = from[i], a = at[i];
                byte s = kind[i];
                from[i] = from[k];
                at[i] = at[k];
                kind[i] = kind[k];
                from[k] = f;
                at[k] = a;
                kind[k] = s;
            }
        }

        private Mark before(long to) {
            int low = 0, high = count - 1;
            while (low < high) {
                int mid = low + high + 1 >>> 1;
                if (at[mid] <= to) low = mid;
                else high = mid - 1;
            }
            return count == 0 ? null : new Mark(from[low], at[low], kind[low], null);
        }
    }

    /** An .xz file as a stream that can be read from any position. */
    static final class File implements Codec {
        private final Bytes bytes;
        private final Codec all;
        private Blocks blocks;
        private boolean looked;

        File(Bytes bytes) {
            this.bytes = bytes;
            all = Codecs.over(bytes, 8 << 20, Xz::new, (in, m) -> new Xz(in, (Mark) m));
        }

        private synchronized Blocks blocks(Stop stop) throws IOException {
            if (!looked) {
                try (Feed in = bytes.feed(stop)) {
                    blocks = Blocks.read(in);
                }
                looked = true;
            }
            return blocks;
        }

        @Override
        public Decoder start(Stop stop) throws IOException {
            return all.start(stop);
        }

        @Override
        public Decoder resume(Decoder.Mark mark, Stop stop) throws IOException {
            return all.resume(mark, stop);
        }

        /** The index at the end was read only if it is whole. */
        @Override
        public synchronized boolean ends() {
            return blocks != null;
        }

        @Override
        public Decoder.Mark entry(long at, Stop stop) throws IOException {
            Blocks b = blocks(stop);
            return b == null ? null : b.before(at);
        }

        @Override
        public long size(Stop stop) throws IOException {
            Blocks b = blocks(stop);
            return b == null ? -1 : b.size;
        }

        @Override
        public long gap() {
            return all.gap();
        }
    }
}
