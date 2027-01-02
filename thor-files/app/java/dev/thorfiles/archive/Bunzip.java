package dev.thorfiles.archive;

import java.io.IOException;
import java.util.Arrays;

/**
 * Unpacks .bz2. Its data comes in blocks of up to 900 KB that don't need each other, so going on from any place costs
 * one block at most.
 */
final class Bunzip extends Decoder {
    private static final long BLOCK = 0x314159265359L, END = 0x177245385090L;
    private static final int FAST = 10, LONGEST = 20, GROUP = 50, MOST_SELECTORS = 18002;
    private static final int[] CRC = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int c = i << 24;
            for (int k = 0; k < 8; k++) c = c < 0 ? c << 1 ^ 0x04C11DB7 : c << 1;
            CRC[i] = c;
        }
    }

    private final Feed in;
    private long bits;
    private int count;
    /** The size of a block, in units of 100,000 bytes. */
    private int level;
    /** For each place in the sorted block, the byte there (8 bits) and the place of the byte that follows it. */
    private int[] next = new int[0];
    private int place, left;
    /** The last byte, how often it came in a row, and how often it still has to come. */
    private int run, same, again;
    private int sum, wanted, all;
    private boolean checks;
    private long at;
    /** Where the current block starts, in packed bits and in unpacked bytes. */
    private long blockBit, blockAt;
    private int allBefore;
    private final Sure sure = new Sure();
    private boolean done;

    /** Starts at the head of a stream. */
    Bunzip(Feed in) throws IOException {
        this.in = in;
        if (!head()) throw Fail.damaged("This isn't a .bz2 file.");
    }

    Bunzip(Feed in, Mark m) throws IOException {
        this.in = in;
        in.seek(m.bit >> 3);
        bits((int) (m.bit & 7));
        level = m.level;
        all = m.all;
        at = blockAt = m.block;
        byte[] b = new byte[64 << 10];
        while (at < m.at) if (read(b, 0, (int) Math.min(b.length, m.at - at)) < 0) throw Fail.cut();
    }

    static final class Mark extends Decoder.Mark {
        final long bit, block;
        final int level, all;

        Mark(long at, long bit, long block, int level, int all) {
            super(at);
            this.bit = bit;
            this.block = block;
            this.level = level;
            this.all = all;
        }

        @Override
        int cost() {
            return 64;
        }
    }

    static boolean fits(byte[] first) {
        return Feed.starts(first, 'B', 'Z', 'h') && first.length > 9 && first[3] >= '1' && first[3] <= '9'
                && (Feed.starts(Arrays.copyOfRange(first, 4, 10), 0x31, 0x41, 0x59, 0x26, 0x53, 0x59)
                || Feed.starts(Arrays.copyOfRange(first, 4, 10), 0x17, 0x72, 0x45, 0x38, 0x50, 0x90));
    }

    @Override
    Mark mark() {
        if (done) return null;
        if (left == 0 && again == 0) return new Mark(at, in.position() * 8 - count, at, level, all);
        return new Mark(at, blockBit, blockAt, level, allBefore);
    }

    @Override
    long at() {
        return at;
    }

    @Override
    Sure sure() {
        return sure;
    }

    private boolean head() throws IOException {
        if (in.need(4) < 4) return false;
        byte[] b = in.buf;
        int p = in.pos;
        if (b[p] != 'B' || b[p + 1] != 'Z' || b[p + 2] != 'h' || b[p + 3] < '1' || b[p + 3] > '9') return false;
        level = b[p + 3] - '0';
        in.pos += 4;
        all = 0;
        return true;
    }

    private int bits(int n) throws IOException {
        while (count < n) {
            bits = bits << 8 | in.u8();
            count += 8;
        }
        count -= n;
        return (int) (bits >>> count) & (int) ((1L << n) - 1);
    }

    @Override
    int read(byte[] b, int off, int len) throws IOException {
        if (len <= 0) return 0;
        int from = off, end = off + len;
        while (off < end) {
            if (again > 0) {
                int n = Math.min(again, end - off);
                Arrays.fill(b, off, off + n, (byte) run);
                off += n;
                again -= n;
                continue;
            }
            if (left == 0) {
                // Each block has a checksum of its own, so its bytes are counted before the next one starts.
                if (off > from) break;
                if (done || !block()) return -1;
                continue;
            }
            int[] next = this.next;
            int place = this.place, left = this.left, run = this.run, same = this.same;
            while (off < end && left > 0) {
                int t = next[place], c = t & 0xFF;
                place = t >>> 8;
                left--;
                if (same == 4) {
                    again = c;
                    same = 0;
                    break;
                }
                if (c == run) same++;
                else {
                    same = 1;
                    run = c;
                }
                b[off++] = (byte) c;
            }
            this.place = place;
            this.left = left;
            this.run = run;
            this.same = same;
        }
        int s = sum;
        for (int i = from; i < off; i++) s = s << 8 ^ CRC[s >>> 24 ^ b[i] & 0xFF];
        sum = s;
        at += off - from;
        return off - from;
    }

    /** Unpacks the next block. False at the end of the file. */
    private boolean block() throws IOException {
        if (checks) {
            if (~sum != wanted) throw Fail.damaged("This file is damaged: a checksum is wrong.");
            checks = false;
            sure.ends(at);
        }
        sure.starts(at);
        while (true) {
            blockBit = in.position() * 8 - count;
            blockAt = at;
            allBefore = all;
            long magic = (long) bits(24) << 24 | bits(24);
            if (magic == BLOCK) break;
            if (magic != END) throw damaged();
            if (bits(32) != all) throw Fail.damaged("This file is damaged: its checksum is wrong.");
            in.seek(in.position() - (count >> 3));
            bits = 0;
            count = 0;
            // Another stream may follow, as pbzip2 writes them. Anything else isn't part of the file.
            if (!head()) {
                done = true;
                return false;
            }
        }
        wanted = bits(32);
        all = (all << 1 | all >>> 31) ^ wanted;
        if (bits(1) != 0) throw Fail.unsupported("This .bz2 file was made by a very old version of bzip2, which this app can't read.");
        int origin = bits(24);
        byte[] used = new byte[256];
        int kinds = 0, map = bits(16);
        for (int i = 0; i < 16; i++) {
            if ((map & 0x8000 >> i) == 0) continue;
            int part = bits(16);
            for (int k = 0; k < 16; k++) if ((part & 0x8000 >> k) != 0) used[kinds++] = (byte) (i << 4 | k);
        }
        int symbols = kinds + 2, tables = bits(3), turns = bits(15);
        if (kinds == 0 || tables < 2 || tables > 6 || turns == 0) throw damaged();
        byte[] selectors = new byte[Math.min(turns, MOST_SELECTORS)];
        byte[] order = {0, 1, 2, 3, 4, 5};
        for (int i = 0; i < turns; i++) {
            int k = 0;
            while (bits(1) == 1) if (++k >= tables) throw damaged();
            byte s = order[k];
            System.arraycopy(order, 0, order, 1, k);
            order[0] = s;
            if (i < selectors.length) selectors[i] = s;
        }
        int[][] fast = new int[tables][], limit = new int[tables][], base = new int[tables][], symbol = new int[tables][];
        for (int t = 0; t < tables; t++) {
            byte[] lengths = new byte[symbols];
            int n = bits(5);
            for (int i = 0; i < symbols; i++) {
                while (true) {
                    if (n < 1 || n > LONGEST) throw damaged();
                    if (bits(1) == 0) break;
                    n += bits(1) == 0 ? 1 : -1;
                }
                lengths[i] = (byte) n;
            }
            fast[t] = new int[1 << FAST];
            limit[t] = new int[LONGEST + 2];
            base[t] = new int[LONGEST + 2];
            symbol[t] = new int[symbols];
            table(lengths, fast[t], limit[t], base[t], symbol[t]);
        }
        unsort(origin, unpack(used, symbols, selectors, fast, limit, base, symbol));
        return true;
    }

    private static void table(byte[] lengths, int[] fast, int[] limit, int[] base, int[] symbol) throws IOException {
        int code = 0, filled = 0;
        for (int n = 1; n <= LONGEST; n++) {
            base[n] = filled - code;
            for (int i = 0; i < lengths.length; i++) {
                if (lengths[i] != n) continue;
                symbol[filled++] = i;
                if (n <= FAST && code < 1 << n) {
                    int from = code << FAST - n;
                    Arrays.fill(fast, from, from + (1 << FAST - n), i << 5 | n);
                }
                code++;
            }
            if (code > 1 << n) throw damaged();
            limit[n] = code;
            code <<= 1;
        }
    }

    /** Undoes the Huffman code, the runs of the most frequent byte, and the order by last use. Returns the block's size. */
    private int unpack(byte[] used, int symbols, byte[] selectors, int[][] fast, int[][] limit, int[][] base, int[][] symbol) throws IOException {
        int room = level * 100_000;
        if (next.length < room) next = new int[room];
        int[] next = this.next;
        int size = 0, turn = -1, inTurn = 0, n = 0, weight = 1, last = symbols - 1, t = 0;
        int[] quick = null;
        long bits = this.bits;
        int count = this.count;
        while (true) {
            if (inTurn == 0) {
                if (++turn >= selectors.length) throw damaged();
                t = selectors[turn];
                quick = fast[t];
                inTurn = GROUP;
            }
            inTurn--;
            if (count < LONGEST) {
                int ready = in.need(4);
                if (ready >= 4) {
                    byte[] b = in.buf;
                    int p = in.pos;
                    bits = bits << 32 | (b[p] & 0xFFL) << 24 | (b[p + 1] & 0xFF) << 16 | (b[p + 2] & 0xFF) << 8 | b[p + 3] & 0xFF;
                    in.pos = p + 4;
                    count += 32;
                } else {
                    while (ready-- > 0) {
                        bits = bits << 8 | in.u8();
                        count += 8;
                    }
                }
            }
            int e = count >= FAST ? quick[(int) (bits >>> count - FAST) & (1 << FAST) - 1] : 0, s;
            if (e != 0) {
                count -= e & 31;
                s = e >>> 5;
            } else {
                int k = 1;
                while (true) {
                    if (k > count) throw Fail.cut();
                    int code = (int) (bits >>> count - k) & (1 << k) - 1;
                    if (code < limit[t][k] && code + base[t][k] >= 0) {
                        s = symbol[t][code + base[t][k]];
                        break;
                    }
                    if (++k > LONGEST) throw damaged();
                }
                count -= k;
            }
            if (s <= 1) {
                // The length of a run, as a number whose digits are 1 and 2.
                if (weight > 2 << 20) throw damaged();
                n += weight << s;
                weight <<= 1;
                continue;
            }
            if (n > 0) {
                if (n > room - size) throw damaged();
                Arrays.fill(next, size, size + n, used[0] & 0xFF);
                size += n;
                n = 0;
                weight = 1;
            }
            if (s == last) break;
            if (size >= room) throw damaged();
            int k = s - 1;
            byte c = used[k];
            if (k < 16) for (; k > 0; k--) used[k] = used[k - 1];
            else System.arraycopy(used, 0, used, 1, k);
            used[0] = c;
            next[size++] = c & 0xFF;
        }
        this.bits = bits;
        this.count = count;
        return size;
    }

    /** Prepares the way back from the sorted block to the original one. */
    private void unsort(int origin, int size) throws IOException {
        if (size == 0 || origin >= size) throw damaged();
        int[] next = this.next, from = new int[257];
        for (int i = 0; i < size; i++) from[(next[i] & 0xFF) + 1]++;
        for (int i = 0; i < 256; i++) from[i + 1] += from[i];
        for (int i = 0; i < size; i++) next[from[next[i] & 0xFF]++] |= i << 8;
        place = next[origin] >>> 8;
        left = size;
        run = -1;
        same = 0;
        again = 0;
        sum = -1;
        checks = true;
    }

    private static IOException damaged() {
        return Fail.damaged("This file is damaged: its packed data makes no sense.");
    }

    @Override
    public void close() {
        next = new int[0];
        left = again = 0;
        checks = false;
        done = true;
    }
}
