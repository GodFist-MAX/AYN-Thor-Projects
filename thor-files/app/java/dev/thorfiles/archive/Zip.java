package dev.thorfiles.archive;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Reads .zip, also in parts, and everything that is one inside, such as .apk and .docx. Its list is at the end, so it
 * opens at once whatever its size. If the end is missing or damaged, the files are looked for one by one.
 */
final class Zip extends Reader {
    private static final long LOCAL = 0x04034B50L, CENTRAL = 0x02014B50L, END = 0x06054B50L, END64 = 0x06064B50L,
            LOCATOR = 0x07064B50L, DESCRIPTOR = 0x08074B50L, MAX = 0xFFFFFFFFL, TURN = 1L << 32;
    private static final int ENCRYPTED = 1, MARKED = 2, DESCRIBED = 8, STRONG = 64, UNICODE = 2048;
    /** So many names are enough to find out their encoding. */
    private static final int SAMPLE = 3000;
    /** Files that are unpacked at once, and those whose marks are kept for the next time. */
    private static final int SMALL = 256 << 10, LARGE = 4 << 20;

    private static final int START = 0, LIST = 1, SEARCH = 2;

    static final class Item extends Tree.Node {
        /** Where its own head starts, and how many bytes of data follow. */
        long offset, packed;
        int crc;
        short flags, method, time;
        /** With AES: 1 to 3 for the length of the key. Else 0. */
        byte strength;
        /** The newer kind of AES leaves out the checksum of the bytes, because that says something about them. */
        boolean sumless;
        private boolean windows, folder;
        private byte[] raw;
    }

    private final Parts parts;
    private int state = START;
    /** The end of the list, and how much everything is shifted by something in front of the archive. */
    private long listEnd, shift, count, seen;
    /**
     * Archives over 4 GB need larger numbers than the old ones, and macOS makes them without: in its lists the numbers start
     * again at 0. The files follow each other, so what is missing can be told from where the next one has to be.
     */
    private boolean wraps, larger;
    private long listStart, behind;
    private Item before;
    /** Whether the user knows what is wrong with the list. */
    private boolean told;
    private List<Item> waiting = new ArrayList<>();
    private Charset names;
    private final List<Item> items = new ArrayList<>();
    private boolean ordered = true, trap;
    private long[] known = new long[0];
    private final Times times = new Times();
    /** The file that a password is wanted for. */
    private volatile Item closed;
    private final LinkedHashMap<Item, Bytes> recent = new LinkedHashMap<>(8, 0.75f, true);

    /** The parts are null for an archive in one piece. */
    Zip(Bytes file, Parts parts, Setup setup) {
        super(file, setup);
        this.parts = parts != null && parts.zip ? parts : null;
    }

    static boolean fits(byte[] first) {
        return Feed.starts(first, 'P', 'K', 3, 4) || Feed.starts(first, 'P', 'K', 5, 6) || Feed.starts(first, 'P', 'K', 7, 8)
                || Feed.starts(first, 'P', 'K', '0', '0', 'P', 'K', 3, 4);
    }

    /** Whether it is the first of several parts, or all of them put together again. */
    static boolean begins(byte[] first) {
        return Feed.starts(first, 'P', 'K', 7, 8, 'P', 'K', 3, 4) || Feed.starts(first, 'P', 'K', '0', '0', 'P', 'K', 3, 4);
    }

    @Override
    boolean trap() {
        return trap;
    }

    @Override
    long order(Tree.Node file) {
        return ((Item) file).offset;
    }

    /** In how many parts the archive is, by the record at its end. 0 if there is none. */
    static int disks(Feed in) throws IOException {
        long end = end(in);
        if (end < 0) return 0;
        in.seek(end + 4);
        int disk = in.u16();
        if (disk == 0xFFFF && end >= 20) {
            in.seek(end - 20);
            if (in.u32() == LOCATOR) {
                in.skip(12);
                return (int) Math.min(in.u32(), 100_000);
            }
        }
        return disk + 1;
    }

    /** Where the record at the end is, or -1. A comment of up to 64 KB can follow it. */
    private static long end(Feed in) throws IOException {
        long size = in.size(), best = -1;
        for (long to = size, step = 1 << 10; to > 0 && to > size - (1 << 17); step = 1 << 16) {
            long from = Math.max(0, to - step);
            in.seek(from);
            int n = (int) (Math.min(size, to + 21) - from);
            byte[] b = new byte[n];
            in.full(b, 0, n);
            for (int i = n - 22; i >= 0; i--) {
                if (b[i] != 'P' || b[i + 1] != 'K' || b[i + 2] != 5 || b[i + 3] != 6) continue;
                long after = size - (from + i + 22) - Feed.u16(b, i + 20);
                // The right one is the one whose comment ends with the file. Else the last one will do.
                if (after == 0) return from + i;
                if (best < 0 && after > 0) best = from + i;
            }
            to = from;
        }
        return best;
    }

    @Override
    boolean step(Feed in) throws IOException {
        switch (state) {
            case START:
                try {
                    start(in);
                } catch (SourceException e) {
                    if (!hole(e)) throw e;
                    startSearch(in, e.getMessage());
                }
                return true;
            case LIST:
                try {
                    return list(in);
                } catch (SourceException e) {
                    if (!hole(e)) throw e;
                    startSearch(in, e.getMessage());
                    return true;
                }
            default:
                return search(in);
        }
    }

    private long place(long disk, long offset) throws IOException {
        if (parts == null) return offset;
        if (disk >= parts.all.size()) throw Fail.damaged("This archive is damaged: it points to a part that it doesn't have.");
        return parts.all.get((int) disk).from + offset;
    }

    private void start(Feed in) throws IOException {
        long end = end(in);
        if (end < 0) {
            startSearch(in, null);
            return;
        }
        in.seek(end + 6);
        long disk = in.u16(), limit = end;
        in.skip(2);
        count = in.u16();
        long size = in.u32(), offset = in.u32();
        boolean last = end + 22 + in.u16() == in.size();
        if (end >= 20) {
            in.seek(end - 20);
            if (in.u32() == LOCATOR) {
                long where = place(in.u32(), in.i64());
                if (!is(in, where, END64)) where = end - 20 - 56;
                if (is(in, where, END64)) {
                    in.seek(where + 20);
                    disk = in.u32();
                    in.skip(8);
                    count = in.i64();
                    size = in.i64();
                    offset = in.i64();
                    limit = where;
                }
            }
        }
        long from = place(disk, offset);
        if (parts == null && size >= 0 && from != limit - size && (size == 0 || is(in, limit - size, CENTRAL))) {
            shift = limit - size - from;
            from = limit - size;
        }
        boolean begins = is(in, 0, LOCAL) || is(in, 4, LOCAL), gone = count > 0 ? !is(in, from, CENTRAL) : begins;
        if (from > limit || size < 0 || gone) {
            startSearch(in, "The list in this archive is damaged. These are the files that could be found without it.");
            return;
        }
        if (begins && shift > 0) {
            // The list says nothing about what comes first. It is that of an archive inside of this one, whose own end is cut off, or that of the last of several which somebody put together.
            if (shift % TURN != 0) {
                startSearch(in, last ? "The list in this archive doesn't fit its files. These are the ones that could be found without it." : null);
                return;
            }
            wraps = true;
            larger = from - sum(in, from, limit) > TURN / 2;
            shift = 0;
        }
        listStart = from;
        listEnd = limit;
        state = LIST;
        in.seek(from);
    }

    /** How long all files of the list are together. */
    private static long sum(Feed in, long from, long to) throws IOException {
        long sum = 0;
        for (in.seek(from); in.position() + 46 <= to && in.need(46) >= 46 && Feed.u32(in.buf, in.pos) == CENTRAL; ) {
            int p = in.pos, n = Feed.u16(in.buf, p + 28);
            sum += 30 + n + Feed.u32(in.buf, p + 20);
            in.skip(46 + n + Feed.u16(in.buf, p + 30) + Feed.u16(in.buf, p + 32));
        }
        return sum;
    }

    /** The least that has to be added to a number so that it isn't smaller than the other one, in steps of 4 GB. */
    private static long turns(long from, long to) {
        return from >= to ? 0 : (to - from + TURN - 1) / TURN * TURN;
    }

    /** Finds out where a file really is. If some are larger than 4 GB, only a look at the place tells it. */
    private void unwrap(Feed in, Item i, int head) throws IOException {
        i.offset += turns(i.offset, behind);
        if (larger) {
            long here = in.position();
            for (long at = i.offset; at < listStart; at += TURN) {
                if (!is(in, at, LOCAL)) continue;
                if (before != null) before.packed += at - i.offset;
                i.offset = at;
                break;
            }
            in.seek(here);
        }
        behind = i.offset + head + i.packed;
        before = i;
        // All files stand in front of the list.
        if (behind > listStart) throw wrong();
    }

    private static boolean is(Feed in, long at, long what) throws IOException {
        if (at < 0 || at > in.size() - 4) return false;
        in.seek(at);
        return in.u32() == what;
    }

    /** Reads a few thousand lines of the list. */
    private boolean list(Feed in) throws IOException {
        List<Item> read = new ArrayList<>();
        boolean ends = false, broken = false;
        for (int n = 0; n < 2000 && !ends; n++) {
            if (in.position() + 46 > listEnd || in.need(46) < 46 || Feed.u32(in.buf, in.pos) != CENTRAL) {
                ends = true;
                break;
            }
            try {
                Item i = line(in);
                if (i != null) read.add(i);
                seen++;
            } catch (SourceException e) {
                if (e.kind != SourceException.Kind.DAMAGED) throw e;
                ends = broken = true;
            }
        }
        for (Item i : read) keep(i);
        place(read, ends);
        if (!ends) return true;
        if (broken || seen % 65536 != count % 65536) {
            startSearch(in, "The list in this archive is damaged. The files behind the damage were looked for one by one.");
            return true;
        }
        finishList();
        return false;
    }

    private void keep(Item i) {
        if (!items.isEmpty()) {
            Item last = items.get(items.size() - 1);
            if (i.offset < last.offset + 30 + last.packed) ordered = false;
        }
        items.add(i);
    }

    private void finishList() {
        if (wraps) for (; before != null && listStart - behind > TURN / 2; behind += TURN) before.packed += TURN;
        // Nothing gets that much longer by packing it, so the size was too large for its number.
        for (Item i : items) if (i.packed > TURN / 4) i.size += turns(i.size, i.packed / 10 * 9);
        if (!ordered) {
            items.sort(Comparator.comparingLong(i -> i.offset));
            for (int i = 1; i < items.size() && !trap; i++) {
                Item a = items.get(i - 1);
                trap = a.packed > 0 && items.get(i).offset < a.offset + 30 + a.packed;
            }
        }
        items.clear();
        if (trap) note("Files in this archive share the same bytes. Archives that fill up a device are built like this.");
    }

    private static SourceException wrong() {
        return Fail.damaged("The list in this archive is damaged.");
    }

    /** One line of the list. Null for one that has no name. */
    private Item line(Feed in) throws IOException {
        byte[] b = in.buf;
        int p = in.pos;
        int made = b[p + 5] & 0xFF, n = Feed.u16(b, p + 28), extra = Feed.u16(b, p + 30), comment = Feed.u16(b, p + 32);
        Item i = new Item();
        i.flags = (short) Feed.u16(b, p + 8);
        i.method = (short) Feed.u16(b, p + 10);
        i.time = (short) Feed.u16(b, p + 12);
        i.modified = times.dos(Feed.u16(b, p + 14), Feed.u16(b, p + 12));
        i.crc = (int) Feed.u32(b, p + 16);
        i.packed = Feed.u32(b, p + 20);
        i.size = Feed.u32(b, p + 24);
        long disk = Feed.u16(b, p + 34), attributes = Feed.u32(b, p + 38), offset = Feed.u32(b, p + 42);
        in.pos += 46;
        i.raw = in.bytes(n, 65535, "a name");
        i.windows = made == 0 || made == 10 || made == 14;
        long[] place = {disk, offset};
        extra(i, in.bytes(extra, 65535, "a field"), place);
        in.skip(comment);
        if (i.size < 0 || i.packed < 0 || place[1] < 0) throw wrong();
        // Nothing is larger than the archive itself or lies behind it. Such a file can't be read, and with its numbers every sum would overflow.
        long most = in.size() + TURN;
        i.packed = Math.min(i.packed, most);
        i.offset = Math.min(place(place[0], place[1]), most) + shift;
        if (wraps) unwrap(in, i, 30 + n);
        int mode = made == 3 || made == 19 ? (int) (attributes >>> 16) & 0xF000 : 0;
        i.link = mode == 0xA000;
        i.folder = mode == 0x4000 || i.windows && (attributes & 0x10) != 0 && i.size == 0;
        return n == 0 ? null : i;
    }

    /** What didn't fit into the line: large numbers, better times, a name in Unicode, AES. */
    private void extra(Item i, byte[] x, long[] place) {
        for (int p = 0; p + 4 <= x.length; ) {
            int id = Feed.u16(x, p), n = Feed.u16(x, p + 2), q = p + 4, end = q + n;
            if (end > x.length) return;
            switch (id) {
                case 1:
                    if (i.size == MAX && q + 8 <= end) {
                        i.size = Feed.i64(x, q);
                        q += 8;
                    }
                    if (i.packed == MAX && q + 8 <= end) {
                        i.packed = Feed.i64(x, q);
                        q += 8;
                    }
                    if (place != null && place[1] == MAX && q + 8 <= end) {
                        place[1] = Feed.i64(x, q);
                        q += 8;
                    }
                    if (place != null && place[0] == 0xFFFF && q + 4 <= end) place[0] = Feed.u32(x, q);
                    break;
                case 0x000A:
                    for (q += 4; q + 4 <= end; q += 4 + Feed.u16(x, q + 2)) {
                        if (Feed.u16(x, q) == 1 && q + 12 <= end) i.modified = Times.windows(Feed.i64(x, q + 4), i.modified);
                    }
                    break;
                case 0x5455:
                    if (n >= 5 && (x[q] & 1) != 0) i.modified = (int) Feed.u32(x, q + 1) * 1000L;
                    break;
                case 0x7075:
                    if (n > 5 && x[q] == 1) {
                        CRC32 c = new CRC32();
                        c.update(i.raw);
                        if (c.getValue() == Feed.u32(x, q + 1)) {
                            i.raw = Arrays.copyOfRange(x, q + 5, end);
                            i.flags |= UNICODE;
                        }
                    }
                    break;
                case 0x9901:
                    if (n >= 7 && i.method == 99) {
                        i.flags |= ENCRYPTED;
                        i.sumless = Feed.u16(x, q) == 2;
                        i.strength = (byte) Math.min(4, x[q + 4] & 0xFF);
                        i.method = (short) Feed.u16(x, q + 5);
                    }
                    break;
                default:
                    break;
            }
            p = end;
        }
    }

    /** Puts items into the tree, once there are enough of them to tell the encoding of their names. */
    private void place(List<Item> more, boolean all) {
        if (names == null) {
            waiting.addAll(more);
            if (!all && waiting.size() < SAMPLE) return;
            names = encoding(waiting);
            more = waiting;
            waiting = new ArrayList<>();
        }
        for (Item i : more) {
            String name = new String(i.raw, (i.flags & UNICODE) != 0 && setup.charset == null ? StandardCharsets.UTF_8 : names);
            i.raw = null;
            add(name, i.windows, i.folder, i);
        }
    }

    private Charset encoding(List<Item> of) {
        List<byte[]> odd = new ArrayList<>();
        boolean unicode = true, windows = false;
        for (Item i : of) {
            if ((i.flags & UNICODE) != 0 || Encodings.plain(i.raw)) continue;
            odd.add(i.raw);
            windows |= i.windows;
            unicode &= Encodings.utf8(i.raw) != null;
        }
        return unicode && setup.charset == null ? StandardCharsets.UTF_8 : guess(odd, windows);
    }

    /** Files that stood in the list already aren't taken a second time. What is wrong with the list is null if it isn't there. */
    private void startSearch(Feed in, String why) throws IOException {
        told = why != null;
        if (told) note(why);
        known = new long[items.size()];
        for (int i = 0; i < known.length; i++) known[i] = items.get(i).offset;
        Arrays.sort(known);
        state = SEARCH;
        in.seek(0);
    }

    /** Whether it was a missing part that ended something. The user is told then which one. */
    private boolean hole(SourceException e) {
        if (e.kind != SourceException.Kind.NOT_FOUND || !(file instanceof Parts)) return false;
        note(e.getMessage());
        return true;
    }

    /** Looks for the next head of a file, and takes the file from that. */
    private boolean search(Feed in) throws IOException {
        try {
            for (int i = 0; i < 1 << 20; i++) {
                if (in.need(4) < 4) {
                    finishSearch();
                    return false;
                }
                byte[] b = in.buf;
                int p = in.pos;
                if (b[p] == 'P' && b[p + 1] == 'K' && b[p + 2] == 3 && b[p + 3] == 4) {
                    found(in);
                    return true;
                }
                in.pos++;
            }
        } catch (SourceException e) {
            if (!hole(e)) throw e;
            in.seek(((Parts) file).behindHole(in.position()));
        }
        return true;
    }

    private void finishSearch() throws IOException {
        place(new ArrayList<>(), true);
        items.clear();
        if (tree.count() == 0) throw Fail.damaged("Nothing in this archive can be read. It is damaged, or it isn't a .zip file.");
        if (told) return;
        note(file instanceof Parts ? "The last part of this archive isn't here. These are the files that could be found without it."
                : "The end of this archive is missing. These are the files that could be found without it.");
    }

    private void found(Feed in) throws IOException {
        long offset = in.position();
        if (in.need(30) < 30) {
            in.seek(in.size());
            return;
        }
        byte[] b = in.buf;
        int p = in.pos;
        Item i = new Item();
        i.offset = offset;
        i.flags = (short) Feed.u16(b, p + 6);
        i.method = (short) Feed.u16(b, p + 8);
        i.time = (short) Feed.u16(b, p + 10);
        i.modified = times.dos(Feed.u16(b, p + 12), Feed.u16(b, p + 10));
        i.crc = (int) Feed.u32(b, p + 14);
        i.packed = Feed.u32(b, p + 18);
        i.size = Feed.u32(b, p + 22);
        int n = Feed.u16(b, p + 26), extra = Feed.u16(b, p + 28);
        if (n == 0 || n > 4096 || i.method < 0 || i.method > 99) {
            in.seek(offset + 4);
            return;
        }
        in.seek(offset + 30);
        try {
            i.raw = in.bytes(n, 65535, "a name");
            extra(i, in.bytes(extra, 65535, "a field"), null);
        } catch (SourceException e) {
            if (e.kind != SourceException.Kind.DAMAGED) throw e;
            in.seek(offset + 4);
            return;
        }
        long data = in.position();
        if ((i.flags & DESCRIBED) != 0 && i.packed == 0) {
            i.packed = -1;
            describe(in, i, data);
        }
        if (i.packed < 0 || i.size < 0) {
            in.seek(offset + 4);
            return;
        }
        // Without the list nobody says which names are links. They end up as small files with the target in them.
        i.folder = i.raw[i.raw.length - 1] == '/';
        in.seek(i.packed > in.size() - data ? in.size() : data + i.packed);
        if (Arrays.binarySearch(known, offset) >= 0) return;
        if (names == null && Encodings.utf8(i.raw) != null) {
            add(new String(i.raw, StandardCharsets.UTF_8), false, i.folder, i);
            i.raw = null;
        } else {
            place(List.of(i), waiting.size() > 20);
        }
    }

    /** The sizes stand behind the data, so the end of the data has to be found first. */
    private void describe(Feed in, Item i, long data) throws IOException {
        if (i.method == 8 && (i.flags & ENCRYPTED) == 0) {
            Inflate all = new Inflate(in, false);
            byte[] b = new byte[64 << 10];
            try {
                while (all.read(b, 0, b.length) >= 0) Thread.yield();
                all.giveBack();
            } catch (SourceException e) {
                if (e.kind != SourceException.Kind.DAMAGED) throw e;
                i.packed = in.position() - data;
                i.size = all.at();
                return;
            }
            i.packed = in.position() - data;
            i.size = all.at();
            if (in.need(8) >= 8) i.crc = (int) Feed.u32(in.buf, in.pos + (Feed.u32(in.buf, in.pos) == DESCRIPTOR ? 4 : 0));
            return;
        }
        while (in.need(24) >= 16) {
            byte[] b = in.buf;
            int p = in.pos;
            if (b[p] == 'P' && b[p + 1] == 'K' && Feed.u32(b, p) == DESCRIPTOR) {
                long size = in.position() - data;
                boolean large = Feed.i64(b, p + 8) == size;
                if (large || Feed.u32(b, p + 8) == size) {
                    i.crc = (int) Feed.u32(b, p + 4);
                    i.packed = size;
                    i.size = large ? Feed.i64(b, p + 16) : Feed.u32(b, p + 12);
                    return;
                }
            }
            in.pos++;
        }
        i.packed = in.size() - data;
        i.size = i.packed;
    }

    /** The packed bytes of a file as they are in the archive. Those of a small one are read along with its head. */
    private Bytes raw(Item i, Stop stop) throws IOException {
        return look(stop, in -> {
            in.seek(i.offset);
            if (in.size() - i.offset < 30 || in.u32() != LOCAL) throw Fail.damaged("The list in this archive is damaged: this file isn't where it should be.");
            in.skip(14);
            long packed = in.u32();
            in.skip(4);
            int n = in.u16(), extra = in.u16();
            long from = i.offset + 30 + n + extra;
            if (i.packed == 0 && i.size == 0 && packed != 0 && packed != MAX && (i.flags & DESCRIBED) == 0) {
                throw Fail.damaged("The list in this archive is damaged: it says that this file is empty, and it isn't.");
            }
            if (i.packed > SMALL || i.packed > in.size() - from) return file.piece(from, i.packed);
            in.seek(from);
            return new MemoryBytes(in.bytes(i.packed, SMALL, "a file"));
        });
    }

    @Override
    Bytes bytes(Tree.Node node, Stop stop) throws IOException {
        Item i = (Item) node;
        synchronized (recent) {
            Bytes b = recent.get(i);
            if (b != null) return b;
        }
        boolean keep = i.size > LARGE && !closed();
        Bytes b = unpack(i, (i.flags & ENCRYPTED) == 0 ? raw(i, stop) : decrypted(i, stop), keep, stop);
        if (keep) keep(i, b);
        return b;
    }

    private void keep(Item i, Bytes b) throws IOException {
        List<Bytes> old = new ArrayList<>();
        synchronized (recent) {
            Bytes other = recent.put(i, b);
            if (other != null) old.add(other);
            if (recent.size() > 4) old.add(recent.remove(recent.keySet().iterator().next()));
            if (closed()) {
                old.addAll(recent.values());
                recent.clear();
            }
        }
        for (Bytes o : old) close(o);
    }

    /** What is kept has to be closed later. */
    private Bytes unpack(Item i, Bytes raw, boolean keep, Stop stop) throws IOException {
        Decoder.Codec c;
        switch (i.method) {
            case 0:
                return i.sumless ? raw : raw.piece(0, i.size);
            case 8:
                byte[] small = i.size <= SMALL && i.packed <= SMALL ? small(raw, (int) i.size, stop) : null;
                if (small != null) return new MemoryBytes(small);
                c = Codecs.inflate(raw, false);
                break;
            case 9:
                c = Codecs.inflate(raw, true);
                break;
            case 12:
                c = Codecs.bunzip(raw);
                break;
            case 14:
                try (Feed in = raw.feed(stop)) {
                    in.skip(2);
                    int n = in.u16(), properties = in.u8();
                    if (n != 5) throw Fail.damaged("This file is damaged: its packed data makes no sense.");
                    c = Codecs.lzma(raw.piece(9, Math.max(0, raw.size() - 9)), properties, (int) Math.min(in.u32(), Integer.MAX_VALUE),
                            (i.flags & MARKED) != 0 ? -1 : i.size);
                }
                break;
            case 95:
                c = Codecs.xz(raw);
                break;
            default:
                throw Fail.unsupported("This file was packed with " + method(i.method) + ", which this app can't read.");
        }
        return new PackedBytes(new Packed(c, 4 << 20, keep ? 1 : 0), i.sumless ? -1 : i.size, setup.way);
    }

    /** Unpacks a small file at once, which takes less than setting up my own way for it. Null if anything is wrong with it. */
    private static byte[] small(Bytes raw, int size, Stop stop) throws IOException {
        byte[] packed, out = new byte[size];
        try (Feed in = raw.feed(stop)) {
            packed = in.bytes(raw.size(), SMALL, "a file");
        }
        Inflater f = new Inflater(true);
        try {
            f.setInput(packed);
            int n = 0;
            while (n < size) {
                int got = f.inflate(out, n, size - n);
                if (got == 0) return null;
                n += got;
            }
            return f.finished() || f.inflate(new byte[1]) == 0 ? out : null;
        } catch (DataFormatException e) {
            return null;
        } finally {
            f.end();
        }
    }

    private static String method(int m) {
        switch (m) {
            case 1:
                return "“Shrink”, a method of 1989";
            case 2:
            case 3:
            case 4:
            case 5:
                return "“Reduce”, a method of 1989";
            case 6:
                return "“Implode”, a method of 1989";
            case 93:
            case 20:
                return "Zstandard";
            case 96:
                return "a method for JPEG pictures";
            case 97:
                return "WavPack";
            case 98:
                return "PPMd";
            default:
                return "an unknown method (" + m + ")";
        }
    }

    @Override
    Long crc(Tree.Node file) {
        Item i = (Item) file;
        return i.sumless ? null : Long.valueOf(i.crc & MAX);
    }

    @Override
    String target(Tree.Node link, Stop stop) throws IOException {
        Bytes b = bytes(link, stop);
        try (Feed in = b.feed(stop)) {
            return new String(in.bytes(Math.min(b.size(), 4096), 4096, "a link"), StandardCharsets.UTF_8);
        }
    }

    private Bytes decrypted(Item i, Stop stop) throws IOException {
        if ((i.flags & STRONG) != 0 || i.strength > 3) throw Fail.unsupported("This file is encrypted in a way that this app can't read.");
        Bytes raw = raw(i, stop);
        List<byte[]> passwords = setup.passwords();
        for (byte[] p : passwords) {
            Bytes b = decrypt(i, raw, p, stop);
            if (b != null) return b;
        }
        closed = i;
        throw locked(i, passwords.isEmpty());
    }

    /** Null if the password doesn't fit. */
    private Bytes decrypt(Item i, Bytes raw, byte[] password, Stop stop) throws IOException {
        int salt = i.strength == 0 ? 0 : 4 + 4 * i.strength;
        byte[] head;
        try (Feed in = raw.feed(stop)) {
            head = in.bytes(i.strength == 0 ? ZipCrypto.HEAD : salt + 2, 64, "a key");
        }
        if (i.strength == 0) {
            int[] keys = ZipCrypto.keys(password);
            int check = ZipCrypto.check(head, keys);
            if (check != i.crc >>> 24 && ((i.flags & DESCRIBED) == 0 || check != (i.time >> 8 & 0xFF))) return null;
            Decoder.Codec c = Codecs.over(raw, 64 << 10, in -> new ZipCrypto(in, keys), (in, m) -> new ZipCrypto(in, (ZipCrypto.Mark) m));
            return new PackedBytes(new Packed(c, 1 << 20, 0), raw.size() - ZipCrypto.HEAD, null);
        }
        int key = 8 + 8 * i.strength;
        byte[] k = Sha1.keys(password, Arrays.copyOf(head, salt), 1000, 2 * key + 2);
        if (k[2 * key] != head[salt] || k[2 * key + 1] != head[salt + 1]) return null;
        byte[] sum = new byte[10];
        long size = raw.size() - salt - 2 - sum.length;
        if (size < 0) throw Fail.damaged("This file is damaged: its encrypted data is too short.");
        try (Feed in = raw.feed(stop)) {
            in.seek(salt + 2 + size);
            in.full(sum, 0, sum.length);
        }
        return Aes.zip(raw.piece(salt + 2, size), Arrays.copyOf(k, key), Arrays.copyOfRange(k, key, 2 * key), sum);
    }

    /**
     * The check that the format has for this lets one in 256 wrong passwords through, so the file is read as well. If
     * it is empty or large, the smallest other file that the password fits vouches for it.
     */
    @Override
    boolean unlock(char[] password, Stop stop) throws IOException {
        List<Item> all = new ArrayList<>();
        encrypted(tree.root, all);
        if (all.isEmpty()) return false;
        all.sort(Comparator.comparing((Item i) -> !vouches(i)).thenComparingLong(i -> i.size));
        Item wanted = closed != null ? closed : all.get(0);
        for (byte[] p : Passwords.bytes(password)) {
            if (decrypt(wanted, raw(wanted, stop), p, stop) == null) continue;
            Item tested = wanted;
            for (int i = 0; i < 20 && i < all.size() && vouches(all.get(i)) && !vouches(tested); i++) {
                if (decrypt(all.get(i), raw(all.get(i), stop), p, stop) != null) tested = all.get(i);
            }
            if (!reads(tested, p, stop) && (tested == wanted || !reads(wanted, p, stop))) continue;
            setup.password(p);
            closed = null;
            return true;
        }
        return false;
    }

    /** Whether reading this file tells for sure that a password is right, and quickly. */
    private static boolean vouches(Item i) {
        return i.size >= 8 && i.size <= LARGE;
    }

    private boolean reads(Item i, byte[] password, Stop stop) throws IOException {
        try (Entry in = new Entry(unpack(i, decrypt(i, raw(i, stop), password, stop), false, stop), i.size, crc(i), null, null, stop)) {
            ByteBuffer b = ByteBuffer.allocate(64 << 10);
            for (int n = 0; n < 16 << 20; n += b.position()) {
                b.clear();
                if (in.read(b) < 0) break;
            }
            return true;
        } catch (SourceException e) {
            if (e.kind == SourceException.Kind.DAMAGED) return false;
            throw e;
        }
    }

    private void encrypted(Tree.Node folder, List<Item> to) {
        for (Tree.Node n : tree.in(folder)) {
            if (n.folder()) encrypted(n, to);
            else if ((((Item) n).flags & (ENCRYPTED | STRONG)) == ENCRYPTED) to.add((Item) n);
        }
    }

    @Override
    boolean encrypted() {
        List<Item> all = new ArrayList<>();
        encrypted(tree.root, all);
        return !all.isEmpty();
    }

    @Override
    public void close() throws IOException {
        super.close();
        List<Bytes> old;
        synchronized (recent) {
            old = new ArrayList<>(recent.values());
            recent.clear();
        }
        for (Bytes b : old) close(b);
    }
}
