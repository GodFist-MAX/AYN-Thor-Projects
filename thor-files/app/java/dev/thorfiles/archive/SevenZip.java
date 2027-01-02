package dev.thorfiles.archive;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Reads .7z. Its list is at the end and mostly packed itself. Files are packed in groups, and to get at one of them,
 * those in front of it in the same group have to be unpacked as well.
 */
final class SevenZip extends Reader {
    private static final long COPY = 0, DELTA = 3, LZMA2 = 0x21, LZMA = 0x030101, X86 = 0x03030103, BCJ2 = 0x0303011B, POWER = 0x03030205,
            ITANIUM = 0x03030401, ARM = 0x03030501, THUMB = 0x03030701, SPARC = 0x03030805, PPMD = 0x030401, DEFLATE = 0x040108,
            DEFLATE_64 = 0x040109, BZIP2 = 0x040202, ZSTANDARD = 0x04F71101, AES = 0x06F10701;
    /** What a part of the list is about. */
    private static final int END = 0, HEADER = 1, PROPERTIES = 2, MORE_STREAMS = 3, STREAMS = 4, FILES = 5, PACKED = 6, UNPACKED = 7, SPLIT = 8,
            SIZE = 9, SUM = 10, FOLDER = 11, OUT_SIZES = 12, COUNTS = 13, EMPTY = 14, EMPTY_FILE = 15, ANTI = 16, NAMES = 17, MODIFIED = 20,
            ATTRIBUTES = 21, PACKED_HEADER = 23;
    private static final int MOST_CODERS = 32;

    static final class Item extends Tree.Node {
        private Group group;
        /** Where it starts in what comes out of its group. */
        private long offset;
        /** -1 if the archive has no checksum for it. */
        private long sum = -1;
    }

    /** One step of unpacking. */
    private static final class Coder {
        long method;
        byte[] properties = {};
        int ins = 1, outs = 1;
        /** The numbers of its first ends among those of all coders. */
        int in, out;

        boolean same(Coder c) {
            return method == c.method && ins == c.ins && outs == c.outs && Arrays.equals(properties, c.properties);
        }
    }

    /** How the coders of a group hang together. Most groups of an archive share this. */
    private static final class Graph {
        Coder[] coders;
        int ins, outs;
        /** Pairs of an end that takes and the one that gives. */
        int[] bonds;
        /** The ends that take the packed bytes of the archive. */
        int[] packed;
        int last;

        boolean same(Graph g) {
            if (g == null || g.coders.length != coders.length || !Arrays.equals(g.bonds, bonds) || !Arrays.equals(g.packed, packed)) return false;
            for (int i = 0; i < coders.length; i++) if (!coders[i].same(g.coders[i])) return false;
            return true;
        }

        boolean encrypted() {
            for (Coder c : coders) if (c.method == AES) return true;
            return false;
        }
    }

    /** Files that were packed together. */
    private static final class Group {
        Graph graph;
        int number, firstPacked, files = 1;
        /** What comes out of each coder. */
        long[] sizes;
        long sum = -1;
        /** The first file, which vouches for a password. */
        long firstSize, firstSum = -1;

        long size() {
            return sizes[graph.last];
        }
    }

    private static final class Streams {
        long from;
        long[] packedFrom = {0};
        Group[] groups = {};
        /** Of each file with bytes. */
        long[] sizes = {}, sums = {};
    }

    /** The list, as a row of bytes. */
    private static final class Head {
        final byte[] b;
        int at;

        Head(byte[] b) {
            this.b = b;
        }

        int u8() throws IOException {
            if (at >= b.length) throw wrong();
            return b[at++] & 0xFF;
        }

        /** The first byte says with its leading ones how many others follow. */
        long number() throws IOException {
            int first = u8();
            long v = 0;
            for (int i = 0, mask = 0x80; i < 8; i++, mask >>= 1) {
                if ((first & mask) == 0) {
                    v |= (long) (first & mask - 1) << 8 * i;
                    if (v < 0) throw wrong();
                    return v;
                }
                v |= (long) u8() << 8 * i;
            }
            if (v < 0) throw wrong();
            return v;
        }

        /** A number of things that each take some bytes of this list, so there can't be more than those. */
        int count(long most) throws IOException {
            long n = number();
            if (n > most) throw wrong();
            return (int) n;
        }

        void skip(long n) throws IOException {
            if (n > b.length - at) throw wrong();
            at += (int) n;
        }

        long u32() throws IOException {
            skip(4);
            return Feed.u32(b, at - 4);
        }

        boolean[] bits(int n) throws IOException {
            skip((n + 7L) / 8);
            boolean[] set = new boolean[n];
            int from = at - (n + 7) / 8;
            for (int i = 0; i < n; i++) set[i] = (b[from + i / 8] & 0x80 >> i % 8) != 0;
            return set;
        }

        /** The same with a byte in front that says whether all are set. Null then. */
        boolean[] bitsOrAll(int n) throws IOException {
            return u8() != 0 ? null : bits(n);
        }
    }

    /** What a password comes to. */
    private static final class Key {
        final byte[] salt, password, key;
        final int rounds;

        Key(byte[] salt, int rounds, byte[] password, byte[] key) {
            this.salt = salt;
            this.rounds = rounds;
            this.password = password;
            this.key = key;
        }
    }

    private static SourceException wrong() {
        return Fail.damaged("The list in this archive is damaged.");
    }

    private final Map<Group, Bytes> open = new HashMap<>();
    private final ArrayDeque<Group> recent = new ArrayDeque<>();
    private final List<Key> keys = new ArrayList<>();
    private Streams streams;
    private Group closed;
    private volatile Packed last;

    // The list of files while it is being read.
    private Head head;
    private int files, next, nextEmpty, nextGroup, nextInGroup, nextStream;
    private long nextOffset;
    private int namesAt = -1, timesAt, attributesAt;
    private boolean[] empty, emptyFile, anti, hasTime, hasAttributes;
    private boolean times, attributes;

    SevenZip(Bytes file, Setup setup) {
        super(file, setup);
    }

    static boolean fits(byte[] first) {
        return Feed.starts(first, '7', 'z', 0xBC, 0xAF, 0x27, 0x1C);
    }

    @Override
    boolean step(Feed in) throws IOException {
        if (head == null) {
            start(in);
            return head != null;
        }
        for (int i = 0; i < 2000; i++) {
            if (next == files) {
                head = null;
                return false;
            }
            file();
        }
        return true;
    }

    private void start(Feed in) throws IOException {
        byte[] b = new byte[32];
        in.full(b, 0, 32);
        if (!fits(b)) throw Fail.damaged("This isn't a .7z archive.");
        if (b[6] != 0) throw Fail.unsupported("This archive is of a newer kind than this app knows.");
        if (crc(b, 12, 20) != Feed.u32(b, 8)) throw Fail.damaged("The start of this archive is damaged.");
        long offset = Feed.i64(b, 12), size = Feed.i64(b, 20), sum = Feed.u32(b, 28);
        if (size == 0) return;
        if (offset < 0 || size < 0 || offset + size < 0) throw Fail.damaged("The start of this archive is damaged.");
        if (32 + offset + size > in.size()) throw Fail.cut("This archive is cut off, and its list stood at the end. Nothing in it can be read.");
        in.seek(32 + offset);
        byte[] list = in.bytes(size, most(), "its list");
        if (crc(list, 0, list.length) != sum) throw wrong();
        Head h = new Head(list);
        int kind = h.u8();
        for (int i = 0; kind == PACKED_HEADER; i++) {
            if (i == 4) throw wrong();
            h = new Head(unpack(h));
            kind = h.u8();
        }
        if (kind != HEADER) throw wrong();
        header(h);
        head = h;
    }

    private static int most() {
        return (int) Math.min(Runtime.getRuntime().maxMemory() / 5, 1 << 30);
    }

    private static long crc(byte[] b, int from, int len) {
        CRC32 c = new CRC32();
        c.update(b, from, len);
        return c.getValue();
    }

    /** The list is packed itself, and has a small list in front that says how. */
    private byte[] unpack(Head h) throws IOException {
        Streams s = streams(h);
        if (s.groups.length != 1) throw wrong();
        Group g = s.groups[0];
        long size = g.size();
        if (size > most()) throw Fail.unsupported("The list in this archive needs more memory than an app gets on this device.");
        if (g.graph.encrypted() && setup.passwords().isEmpty()) {
            closed = g;
            streams = s;
            throw Fail.locked("This archive needs a password, even for the names in it.");
        }
        SourceException fault = null;
        for (byte[] p : g.graph.encrypted() ? setup.passwords() : Arrays.asList((byte[]) null)) {
            Bytes all = null;
            try {
                all = bytes(s, g, p, stop());
                try (Feed in = all.feed(stop())) {
                    byte[] b = in.bytes(size, most(), "its list");
                    if (g.sum < 0 || crc(b, 0, b.length) == g.sum) return b;
                }
                fault = wrong();
            } catch (SourceException e) {
                if (e.kind != SourceException.Kind.DAMAGED) throw e;
                fault = e;
            } finally {
                close(all);
            }
        }
        throw fault;
    }

    private void header(Head h) throws IOException {
        int kind = h.u8();
        if (kind == PROPERTIES) {
            while (h.number() != END) h.skip(h.number());
            kind = h.u8();
        }
        if (kind == MORE_STREAMS) {
            streams(h);
            kind = h.u8();
        }
        streams = kind == STREAMS ? streams(h) : new Streams();
        if (kind == STREAMS) kind = h.u8();
        if (kind == END) return;
        if (kind != FILES) throw wrong();
        files = h.count(h.b.length);
        int empties = 0;
        while (true) {
            long what = h.number();
            if (what == END) break;
            long size = h.number();
            int from = h.at;
            h.skip(size);
            int end = h.at;
            h.at = from;
            switch ((int) Math.min(what, 100)) {
                case EMPTY:
                    empty = h.bits(files);
                    empties = 0;
                    for (boolean e : empty) if (e) empties++;
                    break;
                case EMPTY_FILE:
                    emptyFile = h.bits(empties);
                    break;
                case ANTI:
                    anti = h.bits(empties);
                    break;
                case NAMES:
                    if (h.u8() != 0) throw Fail.unsupported("This archive is of a kind that this app doesn't know.");
                    namesAt = h.at;
                    break;
                case MODIFIED:
                    hasTime = h.bitsOrAll(files);
                    if (h.u8() != 0) throw Fail.unsupported("This archive is of a kind that this app doesn't know.");
                    timesAt = h.at;
                    times = true;
                    break;
                case ATTRIBUTES:
                    hasAttributes = h.bitsOrAll(files);
                    if (h.u8() != 0) throw Fail.unsupported("This archive is of a kind that this app doesn't know.");
                    attributesAt = h.at;
                    attributes = true;
                    break;
                default:
                    break;
            }
            h.at = end;
        }
        int full = files - empties;
        if (full > streams.sizes.length) throw wrong();
    }

    private Streams streams(Head h) throws IOException {
        Streams s = new Streams();
        int kind = h.u8();
        if (kind == PACKED) {
            s.from = 32 + h.number();
            if (s.from < 0) throw wrong();
            int n = h.count(h.b.length);
            s.packedFrom = new long[n + 1];
            while ((kind = h.u8()) != END) {
                if (kind == SIZE) {
                    long at = s.packedFrom[0] = s.from;
                    for (int i = 0; i < n; i++) {
                        at += h.number();
                        if (at < 0) throw wrong();
                        s.packedFrom[i + 1] = at;
                    }
                } else if (kind == SUM) {
                    sums(h, n);
                } else {
                    throw wrong();
                }
            }
            kind = h.u8();
        }
        if (kind == UNPACKED) {
            groups(h, s);
            kind = h.u8();
        }
        split(h, s, kind == SPLIT);
        if (kind == SPLIT) kind = h.u8();
        if (kind != END) throw wrong();
        return s;
    }

    /** -1 where there is none. */
    private static long[] sums(Head h, int n) throws IOException {
        boolean[] has = h.bitsOrAll(n);
        long[] all = new long[n];
        for (int i = 0; i < n; i++) all[i] = has == null || has[i] ? h.u32() : -1;
        return all;
    }

    private void groups(Head h, Streams s) throws IOException {
        if (h.u8() != FOLDER) throw wrong();
        int n = h.count(Math.min(h.b.length, Runtime.getRuntime().maxMemory() / 400));
        if (h.u8() != 0) throw Fail.unsupported("This archive is of a kind that this app doesn't know.");
        s.groups = new Group[n];
        int packed = 0;
        Graph before = null;
        for (int i = 0; i < n; i++) {
            Group g = s.groups[i] = new Group();
            g.number = i;
            Graph now = graph(h);
            g.graph = before = now.same(before) ? before : now;
            g.firstPacked = packed;
            packed += g.graph.packed.length;
            if (packed > s.packedFrom.length - 1) throw wrong();
        }
        if (h.u8() != OUT_SIZES) throw wrong();
        for (Group g : s.groups) {
            g.sizes = new long[g.graph.outs];
            for (int i = 0; i < g.sizes.length; i++) g.sizes[i] = h.number();
        }
        int kind = h.u8();
        if (kind == SUM) {
            long[] sums = sums(h, n);
            for (int i = 0; i < n; i++) s.groups[i].sum = sums[i];
            kind = h.u8();
        }
        if (kind != END) throw wrong();
    }

    private static Graph graph(Head h) throws IOException {
        Graph g = new Graph();
        g.coders = new Coder[h.count(MOST_CODERS)];
        if (g.coders.length == 0) throw wrong();
        for (int i = 0; i < g.coders.length; i++) {
            Coder c = g.coders[i] = new Coder();
            int flags = h.u8();
            if ((flags & 0xC0) != 0 || (flags & 15) > 8) throw Fail.unsupported("This archive is of a kind that this app doesn't know.");
            for (int k = flags & 15; k > 0; k--) c.method = c.method << 8 | h.u8();
            if ((flags & 0x10) != 0) {
                c.ins = h.count(MOST_CODERS);
                c.outs = h.count(MOST_CODERS);
            }
            if ((flags & 0x20) != 0) {
                int size = h.count(h.b.length);
                h.skip(size);
                c.properties = Arrays.copyOfRange(h.b, h.at - size, h.at);
            }
            c.in = g.ins;
            c.out = g.outs;
            g.ins += c.ins;
            g.outs += c.outs;
            if (c.ins == 0 || c.outs != 1 || g.ins > MOST_CODERS) throw Fail.unsupported("This archive was packed in a way that this app doesn't know.");
        }
        g.bonds = new int[2 * (g.outs - 1)];
        boolean[] taken = new boolean[g.ins], given = new boolean[g.outs];
        for (int i = 0; i < g.bonds.length; i += 2) {
            int in = g.bonds[i] = h.count(g.ins - 1), out = g.bonds[i + 1] = h.count(g.outs - 1);
            if (taken[in] || given[out]) throw wrong();
            taken[in] = given[out] = true;
        }
        while (given[g.last]) g.last++;
        int packed = g.ins - g.bonds.length / 2;
        if (packed < 1) throw wrong();
        g.packed = new int[packed];
        if (packed == 1) {
            while (taken[g.packed[0]]) g.packed[0]++;
        } else {
            for (int i = 0; i < packed; i++) {
                int in = g.packed[i] = h.count(g.ins - 1);
                if (taken[in]) throw wrong();
                taken[in] = true;
            }
        }
        return g;
    }

    /** Which files are in which group, with their sizes and sums. */
    private void split(Head h, Streams s, boolean there) throws IOException {
        int kind = there ? h.u8() : END;
        long all = s.groups.length;
        if (kind == COUNTS) {
            all = 0;
            for (Group g : s.groups) all += g.files = h.count(h.b.length);
            if (all > h.b.length + (long) s.groups.length) throw wrong();
            kind = h.u8();
        }
        s.sizes = new long[(int) all];
        s.sums = new long[(int) all];
        Arrays.fill(s.sums, -1);
        int at = 0, open = 0;
        for (Group g : s.groups) {
            long sum = 0;
            for (int i = 1; i < g.files; i++) {
                if (kind != SIZE) throw wrong();
                sum += s.sizes[at++] = h.number();
                if (sum < 0) throw wrong();
            }
            if (g.files > 0) s.sizes[at++] = g.size() - sum;
            if (sum > g.size()) throw wrong();
            if (g.files != 1 || g.sum < 0) open += g.files;
        }
        if (kind == SIZE) kind = h.u8();
        long[] sums = null;
        while (kind != END) {
            if (kind == SUM) {
                sums = sums(h, open);
            } else {
                h.skip(h.number());
            }
            kind = h.u8();
        }
        at = 0;
        int k = 0;
        for (Group g : s.groups) {
            if (g.files == 0) continue;
            g.firstSize = s.sizes[at];
            for (int i = 0; i < g.files; i++, at++) {
                if (g.files == 1 && g.sum >= 0) s.sums[at] = g.sum;
                else if (sums != null) s.sums[at] = sums[k++];
            }
            g.firstSum = s.sums[at - g.files];
        }
    }

    /** The next file of the list. */
    private void file() throws IOException {
        int n = next++;
        String name = name();
        boolean none = empty != null && empty[n], folder = false, gone = false;
        if (none) {
            folder = emptyFile == null || !emptyFile[nextEmpty];
            gone = anti != null && anti[nextEmpty];
            nextEmpty++;
        }
        Item i = new Item();
        if (times && (hasTime == null || hasTime[n])) {
            head.at = timesAt;
            head.skip(8);
            timesAt = head.at;
            i.modified = Math.max(-1, Times.windows(Feed.i64(head.b, timesAt - 8), -1));
        }
        if (attributes && (hasAttributes == null || hasAttributes[n])) {
            head.at = attributesAt;
            long a = head.u32();
            attributesAt = head.at;
            int mode = (a & 0x8000) != 0 ? (int) (a >>> 16) & 0xF000 : 0;
            i.link = !none && mode == 0xA000;
            folder |= none && ((a & 0x10) != 0 || mode == 0x4000);
        }
        i.size = 0;
        if (!none) {
            while (nextGroup < streams.groups.length && nextInGroup == streams.groups[nextGroup].files) {
                nextGroup++;
                nextInGroup = 0;
                nextOffset = 0;
            }
            if (nextGroup == streams.groups.length) throw wrong();
            i.group = streams.groups[nextGroup];
            i.offset = nextOffset;
            i.size = streams.sizes[nextStream];
            i.sum = streams.sums[nextStream++];
            nextInGroup++;
            nextOffset += i.size;
        }
        // An "anti" entry only says that a file is to be deleted when the archive is unpacked over an older copy.
        if (!gone) add(name, false, folder, i, false);
    }

    private String name() throws IOException {
        if (namesAt < 0) {
            String s = setup.name;
            int dot = s.lastIndexOf('.');
            return dot > 0 ? s.substring(0, dot) : s;
        }
        byte[] b = head.b;
        int at = namesAt;
        while (at + 1 < b.length && (b[at] != 0 || b[at + 1] != 0)) at += 2;
        if (at + 1 >= b.length) throw wrong();
        String s = new String(b, namesAt, at - namesAt, StandardCharsets.UTF_16LE);
        namesAt = at + 2;
        return s;
    }

    @Override
    Bytes bytes(Tree.Node node, Stop stop) throws IOException {
        Item i = (Item) node;
        if (i.group == null) return new MemoryBytes(new byte[0]);
        Bytes b = group(i, stop);
        last = b instanceof PackedBytes ? ((PackedBytes) b).stream : null;
        return b.piece(i.offset, i.size);
    }

    @Override
    long order(Tree.Node file) {
        Item i = (Item) file;
        return i.group == null ? -1 : ((long) i.group.number << 44) + i.offset;
    }

    /** A group keeps its marks and its decoder while files are read from it. The last few groups stay. */
    private Bytes group(Item i, Stop stop) throws IOException {
        Group g = i.group;
        synchronized (open) {
            Bytes b = open.get(g);
            if (b != null) {
                recent.remove(g);
                recent.addLast(g);
                return b;
            }
            b = unlocked(i, stop);
            open.put(g, b);
            recent.addLast(g);
            if (recent.size() > 3) close(open.remove(recent.removeFirst()));
            if (closed()) close(b);
            return b;
        }
    }

    private Bytes unlocked(Item i, Stop stop) throws IOException {
        Group g = i.group;
        if (!g.graph.encrypted()) return bytes(streams, g, null, stop);
        List<byte[]> passwords = setup.passwords();
        for (byte[] p : passwords) if (opens(g, p, 64 << 10, stop)) return bytes(streams, g, p, stop);
        closed = g;
        throw locked(i, passwords.isEmpty());
    }

    /** Whether the start of a group makes sense with this password. Up to its first file's end, that is certain. */
    private boolean opens(Group g, byte[] password, int most, Stop stop) throws IOException {
        Bytes b = bytes(streams, g, password, stop);
        long size = g.files > 0 ? g.firstSize : g.size();
        try (Entry in = new Entry(b.piece(0, size), size, g.firstSum < 0 ? null : (Long) g.firstSum, null, null, stop)) {
            ByteBuffer to = ByteBuffer.allocate(64 << 10);
            for (int n = 0; n < most; n += to.position()) {
                to.clear();
                if (in.read(to) < 0) break;
            }
            return true;
        } catch (SourceException e) {
            if (e.kind == SourceException.Kind.DAMAGED) return false;
            throw e;
        } finally {
            close(b);
        }
    }

    @Override
    boolean unlock(char[] password, Stop stop) throws IOException {
        byte[] p = new String(password).getBytes(StandardCharsets.UTF_16LE);
        Group g = closed;
        if (g == null && streams != null) {
            for (Group x : streams.groups) if (x.graph.encrypted() && (g == null || x.firstSize < g.firstSize)) g = x;
        }
        if (g == null || !opens(g, p, 16 << 20, stop)) return false;
        setup.password(p);
        closed = null;
        return true;
    }

    @Override
    boolean encrypted() {
        if (streams != null) for (Group g : streams.groups) if (g.graph.encrypted()) return true;
        return false;
    }

    /** What comes out of a group. */
    private Bytes bytes(Streams s, Group g, byte[] password, Stop stop) throws IOException {
        Object o = out(s, g, g.graph.last, password, 0);
        if (o instanceof Bytes) return ((Bytes) o).piece(0, g.size());
        Decoder.Codec c = (Decoder.Codec) o;
        long memory = Runtime.getRuntime().maxMemory();
        return new PackedBytes(new Packed(c, (int) Math.min(48 << 20, memory / 10), 1), g.size(), setup.way);
    }

    /** What one coder gives: bytes that can be read anywhere, or a codec that has to run for it. */
    private Object out(Streams s, Group g, int end, byte[] password, int depth) throws IOException {
        Coder c = null;
        for (Coder x : g.graph.coders) if (x.out == end) c = x;
        if (c == null || depth > MOST_CODERS) throw wrong();
        Object[] in = new Object[c.ins];
        for (int i = 0; i < in.length; i++) in[i] = in(s, g, c.in + i, password, depth);
        long size = g.sizes[end];
        byte[] p = c.properties;
        if (c.method == BCJ2) {
            if (in.length != 4) throw wrong();
            Decoder.Codec[] four = new Decoder.Codec[4];
            for (int i = 0; i < 4; i++) four[i] = codec(in[i]);
            return Bcj2.over(four, size);
        }
        if (in.length != 1) throw Fail.unsupported("This archive was packed in a way that this app doesn't know.");
        int filter = filter(c.method);
        if (filter > 0) return Codecs.filter(codec(in[0]), filter, p);
        if (c.method == COPY) return in[0];
        Bytes b = in[0] instanceof Bytes ? (Bytes) in[0]
                : new PackedBytes(new Packed((Decoder.Codec) in[0], 1 << 20, 0), inSize(g, c.in), null);
        if (c.method == LZMA2) {
            if (p.length != 1) throw wrong();
            return Codecs.lzma2(b, Xz.dictionary(p[0]));
        } else if (c.method == LZMA) {
            if (p.length != 5) throw wrong();
            return Codecs.lzma(b, p[0] & 0xFF, (int) Math.min(Feed.u32(p, 1), Integer.MAX_VALUE - 64), size);
        } else if (c.method == DEFLATE || c.method == DEFLATE_64) {
            return Codecs.inflate(b, c.method == DEFLATE_64);
        } else if (c.method == BZIP2) {
            return Codecs.bunzip(b);
        } else if (c.method == AES) {
            return decrypted(b, p, password).piece(0, size);
        }
        throw Fail.unsupported("This archive was packed with " + (c.method == PPMD ? "PPMd" : c.method == ZSTANDARD ? "Zstandard" : "a method")
                + (c.method == PPMD || c.method == ZSTANDARD ? "" : " (" + Long.toHexString(c.method) + ")") + ", which this app can't read.");
    }

    private Object in(Streams s, Group g, int end, byte[] password, int depth) throws IOException {
        for (int i = 0; i < g.graph.bonds.length; i += 2) {
            if (g.graph.bonds[i] == end) return out(s, g, g.graph.bonds[i + 1], password, depth + 1);
        }
        for (int i = 0; i < g.graph.packed.length; i++) {
            if (g.graph.packed[i] != end) continue;
            long from = s.packedFrom[g.firstPacked + i], to = s.packedFrom[g.firstPacked + i + 1];
            return file.piece(from, to - from);
        }
        throw wrong();
    }

    /** The size of what a coder takes, if another coder gives it. */
    private static long inSize(Group g, int end) {
        for (int i = 0; i < g.graph.bonds.length; i += 2) if (g.graph.bonds[i] == end) return g.sizes[g.graph.bonds[i + 1]];
        return -1;
    }

    private static Decoder.Codec codec(Object in) {
        return in instanceof Bytes ? Codecs.plain((Bytes) in) : (Decoder.Codec) in;
    }

    /** The number that .xz has for the same filter, or 0. */
    private static int filter(long method) {
        if (method == X86) return Filters.X86;
        if (method == POWER) return Filters.POWER;
        if (method == ITANIUM) return Filters.ITANIUM;
        if (method == ARM) return Filters.ARM;
        if (method == THUMB) return Filters.THUMB;
        if (method == SPARC) return Filters.SPARC;
        return method >= DELTA && method <= Filters.RISC_V ? (int) method : 0;
    }

    private Bytes decrypted(Bytes b, byte[] p, byte[] password) throws IOException {
        if (password == null) throw Fail.locked("This archive needs a password.");
        if (p.length == 0) throw wrong();
        int rounds = p[0] & 63, salt = 0, start = 0;
        if ((p[0] & 0xC0) != 0) {
            if (p.length < 2) throw wrong();
            salt = (p[0] >> 7 & 1) + (p[1] >> 4 & 15);
            start = (p[0] >> 6 & 1) + (p[1] & 15);
            if (p.length != 2 + salt + start) throw wrong();
        }
        if (rounds > 24 && rounds != 63) throw Fail.unsupported("This archive is encrypted in a way that would take this device too long.");
        byte[] vector = new byte[16];
        if (start > 0) System.arraycopy(p, 2 + salt, vector, 0, start);
        return Aes.chain(b, key(salt == 0 ? new byte[0] : Arrays.copyOfRange(p, 2, 2 + salt), rounds, password), vector);
    }

    /** The password is stirred half a million times, so that trying out many takes long. One key serves for the whole archive. */
    private byte[] key(byte[] salt, int rounds, byte[] password) throws IOException {
        synchronized (keys) {
            for (Key k : keys) if (k.rounds == rounds && Arrays.equals(k.salt, salt) && Arrays.equals(k.password, password)) return k.key;
            byte[] key;
            byte[] one = new byte[salt.length + password.length + 8];
            System.arraycopy(salt, 0, one, 0, salt.length);
            System.arraycopy(password, 0, one, salt.length, password.length);
            if (rounds == 63) {
                key = Arrays.copyOf(Arrays.copyOf(one, one.length - 8), 32);
            } else {
                try {
                    MessageDigest d = MessageDigest.getInstance("SHA-256");
                    // Many small pieces at once: each call from Java into the cipher library costs as much as the work itself.
                    int many = Math.max(1, (64 << 10) / one.length);
                    byte[] all = new byte[many * one.length];
                    for (int i = 0; i < many; i++) System.arraycopy(one, 0, all, i * one.length, one.length);
                    long n = 0, end = 1L << rounds;
                    while (n < end) {
                        int k = (int) Math.min(many, end - n);
                        for (int i = 0; i < k; i++, n++) {
                            int at = (i + 1) * one.length - 8;
                            for (int j = 0; j < 8; j++) all[at + j] = (byte) (n >>> 8 * j);
                        }
                        d.update(all, 0, k * one.length);
                    }
                    key = d.digest();
                    Passwords.wipe(all);
                } catch (GeneralSecurityException e) {
                    throw new IOException(e);
                }
            }
            Passwords.wipe(one);
            keys.add(new Key(salt, rounds, password, key));
            return key;
        }
    }

    @Override
    Long crc(Tree.Node file) {
        long s = ((Item) file).sum;
        return s < 0 ? null : (Long) s;
    }

    @Override
    String target(Tree.Node link, Stop stop) throws IOException {
        Item i = (Item) link;
        try (Feed in = bytes(i, stop).feed(stop)) {
            return new String(in.bytes(i.size, 4096, "a link"), StandardCharsets.UTF_8);
        }
    }

    @Override
    long way(Tree.Node file, Stop stop) throws IOException {
        Item i = (Item) file;
        if (i.group == null) return 0;
        Bytes b = group(i, stop);
        return b instanceof PackedBytes ? ((PackedBytes) b).stream.way(i.offset, stop) : 0;
    }

    @Override
    double speed() {
        Packed p = last;
        return p == null ? 0 : p.speed();
    }

    @Override
    public void close() throws IOException {
        super.close();
        synchronized (open) {
            for (Bytes b : open.values()) close(b);
            open.clear();
            recent.clear();
        }
        synchronized (keys) {
            for (Key k : keys) Passwords.wipe(k.key);
            keys.clear();
        }
    }
}
