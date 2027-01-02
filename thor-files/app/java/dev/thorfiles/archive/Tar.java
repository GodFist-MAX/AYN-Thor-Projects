package dev.thorfiles.archive;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads .tar, alone or inside a packed stream. It has no list: each file follows its own head, so the whole archive has
 * to be passed once. It knows the old form, ustar, GNU's and pax.
 */
final class Tar extends Reader {
    private static final int BLOCK = 512;
    /** So much is looked at behind the end, for a second archive that was put there. */
    private static final int BEHIND = 1 << 20;
    /** No real name, link or list of holes is longer. */
    private static final int LONGEST = 16 << 20;
    private static final int MOST_HOLES = 500_000;

    static final class Item extends Tree.Node {
        private long id;
        /** Where the bytes are, and how many of them the archive has. */
        private long offset, packed;
        /** For a file with holes: where each piece belongs and how long it is. */
        private long[] pieces;
        /** Where a link leads, or the first name of a file that is in the archive under two names. */
        private String target;
        /** For the second name of a file: the id of the first one, and that file as soon as it is known. Else 0 and null. */
        private long first;
        private Item twin;

        @Override
        long id() {
            return id;
        }
    }

    /** What stands in front of a file's own head, for everything that doesn't fit in there. */
    private static final class Before {
        byte[] name, target;
        final Map<String, byte[]> more = new HashMap<>();
        /** The older ways to store holes repeat the same key for each piece. */
        final List<Long> pieces = new ArrayList<>();
    }

    private static final class Late {
        final Item item;
        final byte[] name, target;
        final boolean folder;

        Late(Item item, byte[] name, byte[] target, boolean folder) {
            this.item = item;
            this.name = name;
            this.target = target;
            this.folder = folder;
        }
    }

    /** A head that makes no sense. The next one can be fine again. */
    private static final class Wrong extends SourceException {
        Wrong(String what) {
            super(Kind.DAMAGED, "This archive is damaged: " + what);
        }
    }

    /** Null if nothing has to be unpacked. */
    private final Packed stream;
    private final Map<String, byte[]> always = new HashMap<>();
    /** Names that aren't Unicode wait for others like them, because more of them tell more about their encoding. */
    private final List<Late> waiting = new ArrayList<>();
    private long waitingSince;
    private Charset names;
    private final Charset chosen;
    private int zeros, left;
    /** Whether it looks for the next head that makes sense, and whether it ever had to. */
    private boolean lost;
    private volatile boolean mangled;
    private long lastEnd;

    Tar(Bytes file, Packed stream, Setup setup) {
        super(file, setup);
        this.stream = stream;
        chosen = setup.charset == null ? null : Charset.forName(setup.charset);
    }

    /** By its first 512 bytes. An empty archive is all zeros, which the name has to confirm. */
    static boolean fits(byte[] first) {
        return first.length >= BLOCK && sum(first, 0);
    }

    static boolean empty(byte[] first) {
        return first.length >= BLOCK && zeros(first, 0);
    }

    private static boolean zeros(byte[] b, int at) {
        for (int i = 0; i < BLOCK; i++) if (b[at + i] != 0) return false;
        return true;
    }

    /** The head's checksum. Some old programs added up the bytes with their signs. */
    private static boolean sum(byte[] b, int at) {
        long wanted = octal(b, at + 148, 8);
        if (wanted <= 0) return false;
        int plain = 0, signed = 0;
        for (int i = 0; i < BLOCK; i++) {
            byte x = i >= 148 && i < 156 ? (byte) ' ' : b[at + i];
            plain += x & 0xFF;
            signed += x;
        }
        return wanted == plain || wanted == signed;
    }

    /** -1 if it isn't a number. An empty field counts as 0. */
    private static long octal(byte[] b, int at, int len) {
        int i = at, end = at + len;
        while (i < end && (b[i] == ' ' || b[i] == 0)) i++;
        long v = 0;
        for (; i < end && b[i] != ' ' && b[i] != 0; i++) {
            if (b[i] < '0' || b[i] > '7' || v >= 1L << 60) return -1;
            v = v << 3 | b[i] - '0';
        }
        return v;
    }

    /** GNU stores what is too large for octal digits as plain bytes, and says so with the first bit. */
    private static long number(byte[] b, int at, int len) {
        if (b[at] >= 0) return octal(b, at, len);
        long v = b[at] == -1 ? -1 : b[at] & 0x7F;
        for (int i = 1; i < len; i++) {
            if (v > Long.MAX_VALUE >> 8 || v < Long.MIN_VALUE >> 8) return -1;
            v = v << 8 | b[at + i] & 0xFF;
        }
        return v;
    }

    private static byte[] text(byte[] b, int at, int len) {
        int n = 0;
        while (n < len && b[at + n] != 0) n++;
        return Arrays.copyOfRange(b, at, at + n);
    }

    @Override
    boolean step(Feed in) throws IOException {
        if (!waiting.isEmpty() && (waiting.size() >= 200 || System.nanoTime() - waitingSince > 400_000_000L)) placeWaiting();
        if (lost) return search(in);
        if (in.need(BLOCK) < BLOCK) return end(in);
        if (zeros(in.buf, in.pos)) {
            in.skip(BLOCK);
            zeros++;
            return zeros * BLOCK < BEHIND || end(in);
        }
        long from = in.position();
        try {
            next(in);
            zeros = 0;
            return true;
        } catch (Wrong e) {
            in.seek(from);
            return damaged(in);
        }
    }

    /** Reads one file's head with everything in front of it. */
    private void next(Feed in) throws IOException {
        Before before = new Before();
        while (true) {
            byte[] h = Arrays.copyOfRange(in.buf, in.pos, in.pos + BLOCK);
            if (!sum(h, 0)) throw new Wrong("a head makes no sense.");
            in.skip(BLOCK);
            long size = number(h, 124, 12);
            if (size < 0) throw new Wrong("a size makes no sense.");
            switch (h[156]) {
                case 'L':
                    before.name = text(in, size);
                    break;
                case 'K':
                    before.target = text(in, size);
                    break;
                case 'x':
                case 'X':
                    pax(in, size, before.more, before.pieces);
                    break;
                case 'g':
                    pax(in, size, always, null);
                    break;
                default:
                    file(in, h, size, before);
                    return;
            }
            if (in.need(BLOCK) < BLOCK) throw cut();
        }
    }

    private static IOException cut() {
        return Fail.cut("This archive is cut off. What came before that is here.");
    }

    private boolean end(Feed in) throws IOException {
        placeWaiting();
        if (left > 0) note(left == 1 ? "One entry is left out, because it stands for a device and not for a file."
                : left + " entries are left out, because they stand for devices and not for files.");
        if (zeros == 0) {
            long size = file.size() < 0 && stream != null ? stream.size(Stop.NEVER) : file.size();
            if (in.need(1) > 0 || size >= 0 && lastEnd > size) throw cut();
        }
        // The checksum at the end of a packed stream tells whether everything before it was right.
        long until = System.nanoTime() + 300_000_000;
        while (stream != null && in.need(1) > 0 && System.nanoTime() < until) in.pos = in.end;
        return false;
    }

    private boolean damaged(Feed in) throws IOException {
        // Behind the end there can be anything.
        if (zeros >= 2) {
            in.skip(BLOCK);
            zeros++;
            return zeros * BLOCK < BEHIND || end(in);
        }
        in.skip(BLOCK);
        note("A part of this archive is damaged. The files behind it are here, but some can be missing.");
        lost = mangled = true;
        return true;
    }

    /** Goes on to the next head that makes sense. */
    private boolean search(Feed in) throws IOException {
        for (int i = 0; i < 4096; i++) {
            if (in.need(BLOCK) < BLOCK) return end(in);
            if (sum(in.buf, in.pos)) {
                lost = false;
                return true;
            }
            in.pos += BLOCK;
        }
        return true;
    }

    private static byte[] text(Feed in, long size) throws IOException {
        if (size > LONGEST) throw new Wrong("a name has an impossible size.");
        byte[] b = in.bytes(size, LONGEST, "a name");
        in.skip(-size & BLOCK - 1);
        return text(b, 0, b.length);
    }

    /** Lines of "length key=value". */
    private static void pax(Feed in, long size, Map<String, byte[]> to, List<Long> pieces) throws IOException {
        if (size > LONGEST) throw new Wrong("a head has an impossible size.");
        byte[] b = in.bytes(size, LONGEST, "a head");
        in.skip(-size & BLOCK - 1);
        for (int at = 0; at < b.length && b[at] != 0; ) {
            int n = 0, i = at;
            while (i < b.length && b[i] >= '0' && b[i] <= '9' && n < LONGEST) n = n * 10 + b[i++] - '0';
            int end = at + n;
            if (i == at || i >= b.length || b[i] != ' ' || n < i - at + 2 || end > b.length) return;
            int equals = ++i;
            while (equals < end && b[equals] != '=') equals++;
            if (equals >= end - 1) return;
            String key = new String(b, i, equals - i, StandardCharsets.UTF_8);
            byte[] value = Arrays.copyOfRange(b, equals + 1, end - 1);
            if (pieces != null && (key.equals("GNU.sparse.offset") || key.equals("GNU.sparse.numbytes"))) pieces.add(whole(value));
            else if (!key.startsWith("SCHILY.xattr") && !key.startsWith("LIBARCHIVE.")) to.put(key, value);
            at = end;
        }
    }

    private static long whole(byte[] digits) throws IOException {
        long v = 0;
        if (digits.length == 0 || digits.length > 18) throw new Wrong("a number makes no sense.");
        for (byte d : digits) {
            if (d < '0' || d > '9') throw new Wrong("a number makes no sense.");
            v = v * 10 + d - '0';
        }
        return v;
    }

    /** One that is empty takes back what was said for all files. */
    private byte[] value(Before before, String key) {
        byte[] v = before.more.containsKey(key) ? before.more.get(key) : always.get(key);
        return v == null || v.length == 0 ? null : v;
    }

    /** Everything about one file is known now. Leaves the feed at the next head. */
    private void file(Feed in, byte[] h, long size, Before before) throws IOException {
        int kind = h[156];
        byte[] name = before.name, target = before.target, v;
        if ((v = value(before, "path")) != null) name = v;
        if ((v = value(before, "GNU.sparse.name")) != null) name = v;
        if ((v = value(before, "linkpath")) != null) target = v;
        if ((v = value(before, "size")) != null) size = whole(v);
        if (name == null) name = name(h);
        if (target == null) target = text(h, 157, 100);

        Item i = new Item();
        i.modified = number(h, 136, 12) * 1000;
        if ((v = value(before, "mtime")) != null) i.modified = time(v);
        if (i.modified < 0) i.modified = -1;
        i.size = i.packed = size;
        boolean folder = kind == '5' || kind == 'D' || name.length > 0 && name[name.length - 1] == '/' && (kind == '0' || kind == 0);
        if (kind == '2') {
            i.link = true;
            i.size = i.packed = 0;
        } else if (kind == '1' && size > 0 && (in.need(BLOCK) < BLOCK || zeros(in.buf, in.pos) || sum(in.buf, in.pos))) {
            // Most programs write a size here although no bytes follow.
            i.packed = 0;
        } else if (kind == 'S') {
            holes(in, h, i);
        }
        i.offset = in.position();
        long next = i.offset + (i.packed + BLOCK - 1 & -BLOCK);
        if (next < i.offset) throw new Wrong("a file has an impossible size.");
        if (kind != 'S') paxHoles(in, before, i);
        lastEnd = i.offset + i.packed;
        in.seek(next);

        if (kind == '3' || kind == '4' || kind == '6') {
            left++;
            return;
        }
        if (kind == 'V' || kind == 'A' || kind == 'I' || kind == 'N') return;
        if (kind == 'M') {
            note("This archive is one part of several, and its first file started in the part before.");
            return;
        }
        if (kind != '1' && kind != '2') target = null;
        if (names == null && (Encodings.utf8(name) == null || target != null && Encodings.utf8(target) == null)) {
            if (waiting.isEmpty()) waitingSince = System.nanoTime();
            waiting.add(new Late(i, name, target, folder));
            return;
        }
        place(i, name, target, folder);
    }

    private byte[] name(byte[] h) {
        byte[] name = text(h, 0, 100);
        // GNU's own form has other things where the front of a long name stands.
        boolean ustar = h[257] == 'u' && h[258] == 's' && h[259] == 't' && h[260] == 'a' && h[261] == 'r' && h[262] == 0;
        if (!ustar || h[345] == 0) return name;
        boolean star = h[508] == 't' && h[509] == 'a' && h[510] == 'r' && h[511] == 0;
        byte[] front = text(h, 345, star ? 131 : 155), all = Arrays.copyOf(front, front.length + 1 + name.length);
        all[front.length] = '/';
        System.arraycopy(name, 0, all, front.length + 1, name.length);
        return all;
    }

    /** Seconds since 1970, with digits behind a point. */
    private static long time(byte[] v) {
        try {
            double seconds = Double.parseDouble(new String(v, StandardCharsets.US_ASCII));
            return seconds < 0 || seconds > 1e12 ? -1 : (long) (seconds * 1000);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** GNU's first way to leave out holes: pieces in the head, and more blocks full of them behind it. */
    private static void holes(Feed in, byte[] h, Item i) throws IOException {
        List<Long> all = new ArrayList<>();
        pieces(h, 386, 4, all);
        boolean more = h[482] != 0;
        i.size = number(h, 483, 12);
        byte[] b = new byte[BLOCK];
        while (more) {
            in.full(b, 0, BLOCK);
            pieces(b, 0, 21, all);
            more = b[504] != 0;
        }
        set(i, all);
    }

    private static void pieces(byte[] b, int at, int most, List<Long> to) throws IOException {
        for (int k = 0; k < most; k++, at += 24) {
            long length = number(b, at + 12, 12);
            if (b[at + 12] == 0) return;
            to.add(number(b, at, 12));
            to.add(length);
            if (to.size() > 2 * MOST_HOLES) throw Fail.unsupported("A file in this archive has too many holes.");
        }
    }

    /** The newer ways, which every other program can read as a file with a list in front. */
    private void paxHoles(Feed in, Before before, Item i) throws IOException {
        byte[] size = before.more.get("GNU.sparse.realsize"), map = before.more.get("GNU.sparse.map");
        if (size == null) size = before.more.get("GNU.sparse.size");
        if (size == null) return;
        List<Long> all = before.pieces;
        if (map != null) {
            all = new ArrayList<>();
            for (int at = 0, k = 0; k <= map.length; k++) {
                if (k < map.length && map[k] != ',') continue;
                all.add(whole(Arrays.copyOfRange(map, at, k)));
                at = k + 1;
            }
        } else if (before.more.containsKey("GNU.sparse.major")) {
            long start = in.position(), count = 2 * line(in);
            if (count > 2L * MOST_HOLES) throw Fail.unsupported("A file in this archive has too many holes.");
            all = new ArrayList<>();
            for (long k = 0; k < count; k++) all.add(line(in));
            long list = in.position() - start + BLOCK - 1 & -BLOCK;
            i.offset = start + list;
            i.packed -= list;
        }
        i.size = whole(size);
        set(i, all);
    }

    private static long line(Feed in) throws IOException {
        long v = 0;
        for (int n = 0, c; (c = in.u8()) != '\n'; n++) {
            if (c < '0' || c > '9' || n > 17) throw new Wrong("a number makes no sense.");
            v = v * 10 + c - '0';
        }
        return v;
    }

    private static void set(Item i, List<Long> pieces) throws IOException {
        long[] p = new long[pieces.size() & ~1];
        long end = 0, sum = 0;
        for (int k = 0; k < p.length; k += 2) {
            p[k] = pieces.get(k);
            p[k + 1] = pieces.get(k + 1);
            sum += p[k + 1];
            if (p[k] < end || p[k + 1] < 0 || p[k] + p[k + 1] < p[k] || sum < 0) throw new Wrong("the holes of a file make no sense.");
            end = p[k] + p[k + 1];
        }
        if (i.size < end || sum > i.packed) throw new Wrong("the holes of a file make no sense.");
        i.pieces = p;
    }

    private void placeWaiting() {
        if (waiting.isEmpty()) return;
        List<byte[]> odd = new ArrayList<>();
        for (Late l : waiting) odd.add(Encodings.utf8(l.name) == null ? l.name : l.target);
        names = guess(odd, false);
        for (Late l : waiting) place(l.item, l.name, l.target, l.folder);
        waiting.clear();
    }

    private String text(byte[] raw) {
        String s = chosen == null ? Encodings.utf8(raw) : null;
        return s != null ? s : new String(raw, chosen != null ? chosen : names == null ? StandardCharsets.UTF_8 : names);
    }

    private void place(Item i, byte[] name, byte[] target, boolean folder) {
        i.id = Names.id(name, false);
        if (target != null) i.target = text(target);
        if (target != null && !i.link && i.packed == 0) {
            i.first = Names.id(target, false);
            i.twin = twin(i);
            if (i.twin == null) {
                i.first = Names.id(target, true);
                i.twin = twin(i);
            }
            i.size = i.twin == null ? -1 : i.twin.size;
        }
        add(text(name), false, folder, i);
    }

    /** The file that a second name stands for, or null if it isn't in the archive. */
    private Item twin(Item i) {
        if (i.target.length() > Tree.LONGEST) return null;
        Item t = (Item) tree.find("/" + String.join("/", Names.path(i.target, false).parts), i.first);
        return t != null && t.first != 0 ? t.twin : t;
    }

    @Override
    Bytes bytes(Tree.Node node, Stop stop) throws IOException {
        Item i = (Item) node;
        if (i.first != 0) {
            Item t = i.twin != null ? i.twin : twin(i);
            if (t == null || t.link || t == i) throw Fail.damaged("This is a second name for another file, and that one isn't in the archive.");
            i = t;
        }
        Bytes b = file.piece(i.offset, i.packed);
        return i.pieces == null ? b : new Holes(b, i.pieces, i.size);
    }

    @Override
    String target(Tree.Node link, Stop stop) {
        return ((Item) link).target;
    }

    private static Item first(Tree.Node file) {
        Item i = (Item) file;
        return i.twin != null ? i.twin : i;
    }

    @Override
    long order(Tree.Node file) {
        return first(file).offset;
    }

    @Override
    boolean doubtful(Tree.Node file) {
        Item i = first(file);
        return stream != null && (mangled || stream.damaged()) && !stream.sure(i.offset + i.packed);
    }

    @Override
    long way(Tree.Node file, Stop stop) throws IOException {
        return stream == null ? 0 : stream.way(first(file).offset, stop);
    }

    @Override
    double speed() {
        return stream == null ? 0 : stream.speed();
    }

    /** A file whose holes take no room in the archive. They are zeros. */
    private static final class Holes implements Bytes {
        private final Bytes of;
        private final long[] pieces;
        /** Where each piece starts in the archive. */
        private final long[] starts;
        private final long size;

        Holes(Bytes of, long[] pieces, long size) {
            this.of = of;
            this.pieces = pieces;
            this.size = size;
            starts = new long[pieces.length / 2];
            for (int i = 1; i < starts.length; i++) starts[i] = starts[i - 1] + pieces[2 * i - 1];
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public SeekableByteChannel open(Stop stop) throws IOException {
            SeekableByteChannel in = of.open(stop);
            return new ReadChannel() {
                @Override
                public int read(ByteBuffer to) throws IOException {
                    check();
                    if (!to.hasRemaining()) return 0;
                    if (at >= size) return -1;
                    int low = 0, high = starts.length;
                    while (low < high) {
                        int mid = low + high >>> 1;
                        if (pieces[2 * mid] + pieces[2 * mid + 1] > at) high = mid;
                        else low = mid + 1;
                    }
                    long next = low < starts.length ? pieces[2 * low] : size;
                    if (at < next) {
                        int n = (int) Math.min(to.remaining(), next - at);
                        for (int i = 0; i < n; i++) to.put((byte) 0);
                        at += n;
                        return n;
                    }
                    long from = starts[low] + at - next, left = next + pieces[2 * low + 1] - at;
                    if (in.position() != from) in.position(from);
                    int limit = to.limit(), n;
                    if (to.remaining() > left) to.limit(to.position() + (int) left);
                    try {
                        n = in.read(to);
                    } finally {
                        to.limit(limit);
                    }
                    if (n > 0) at += n;
                    return n;
                }

                @Override
                public long size() {
                    return size;
                }

                @Override
                void closed() throws IOException {
                    in.close();
                }
            };
        }
    }
}
