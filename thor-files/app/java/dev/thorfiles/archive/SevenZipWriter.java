package dev.thorfiles.archive;

import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Makes a .7z. Files that get smaller share groups that LZMA2 packs, and all others share groups that are only copied. A
 * group is never larger than one piece unless a single file is, so that no program has to unpack much for one file.
 */
final class SevenZipWriter extends Writer {
    /** The password is stirred two to the power of this many times, as 7-Zip does it. */
    private static final int ROUNDS = 19, START = 32;
    private static final byte[] MAGIC = {'7', 'z', (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C, 0, 4};
    /** Times in a .7z count from the year 1601. */
    private static final long SINCE_1601 = 11_644_473_600_000L;

    /** What has to be the same when the same archive is written a second time. */
    static final class Plan {
        private static final SecureRandom RANDOM = new SecureRandom();

        private final List<byte[]> blocks = new ArrayList<>();
        private int next;
        private byte[] key, start;

        private byte[] block() {
            if (next == blocks.size()) {
                byte[] b = new byte[16];
                RANDOM.nextBytes(b);
                blocks.add(b);
            }
            return blocks.get(next++);
        }

        void wipe() {
            if (key != null) Passwords.wipe(key);
        }
    }

    private static final class Entry {
        final Packer.Item item;
        long size, crc;

        Entry(Packer.Item item) {
            this.item = item;
        }
    }

    private static final class Group {
        final boolean loose;
        final List<Entry> files = new ArrayList<>();
        /** What is gathered so far. */
        final Buf data = new Buf(64 << 10);
        /** What comes out of it, what LZMA2 made of that, and what is written in the end. */
        long size, inner, packed;
        /** The first block of the encryption. Null without a password. */
        byte[] first;
        Cipher lock;

        Group(boolean loose) {
            this.loose = loose;
        }
    }

    private final int piece;
    private final Plan plan;
    private final byte[] salt;
    /** In the order in which they are in the archive. */
    private final List<Group> groups = new ArrayList<>();
    private final List<Entry> empty = new ArrayList<>();
    private final byte[] locked = new byte[(64 << 10) + 16];
    private Group tight, loose;

    SevenZipWriter(Packer.Work w, int piece, Plan plan) throws IOException {
        super(w);
        this.piece = piece;
        this.plan = plan;
        plan.next = 0;
        salt = plan.block();
        w.out.write(plan.start == null ? new byte[START] : plan.start);
        if (w.options.password != null && plan.key == null) {
            byte[] p = Passwords.wide(w.options.password);
            plan.key = Passwords.stir(salt, ROUNDS, p);
            Passwords.wipe(p);
        }
    }

    @Override
    void folder(Packer.Item i) {
        empty.add(new Entry(i));
    }

    @Override
    void small(Packer.Item i, Small s) throws IOException {
        gather(i, s.bytes, s.bytes.length, s.crc, s.packs);
    }

    private void gather(Packer.Item i, byte[] b, int len, long crc, boolean packs) throws IOException {
        Entry e = new Entry(i);
        if (len == 0) {
            empty.add(e);
            done(i, 0);
            return;
        }
        Group g = packs ? tight : loose;
        if (g != null && g.size + len > piece) {
            hand(g);
            g = null;
        }
        if (g == null) g = new Group(!packs);
        if (packs) tight = g;
        else loose = g;
        e.size = len;
        e.crc = crc;
        g.files.add(e);
        g.data.write(b, 0, len);
        g.size += len;
    }

    /** A full group is packed and written. */
    private void hand(Group g) throws IOException {
        w.line.add(2 * g.size, () -> {
            Buf packed = g.loose ? g.data : w.squeeze.lzma2(g.data.array(), 0, g.data.size()).u8(0);
            return () -> {
                begin(g, w.options.password != null);
                groups.add(g);
                put(g, packed);
                end(g);
                for (Entry e : g.files) done(e.item, 0);
            };
        });
    }

    /** A large file has a group of its own, in pieces that don't need each other. */
    @Override
    void large(Packer.Item i) throws IOException {
        try (Large in = new Large(i)) {
            byte[] b = new byte[in.size < 0 ? piece : (int) Math.min(piece, in.size)];
            int n = in.read(b, 0, b.length);
            if (n == 0 && in.failed != null) {
                gone(i, in.failed, 0);
                return;
            }
            CRC32 sum = new CRC32();
            boolean packs = packs(b, 0, n);
            if (in.failed == null && n <= piece / 2 && (in.size < 0 ? n < b.length : n == in.size)) {
                sum.update(b, 0, n);
                gather(i, b, n, sum.getValue(), packs);
                return;
            }
            Group g = new Group(w.options.level == Packer.Level.STORE || !packs && packed(i.name));
            w.line.add(0, () -> () -> {
                begin(g, w.options.password != null);
                groups.add(g);
            });
            long size = 0;
            while (n > 0) {
                byte[] now = b;
                int len = n;
                sum.update(now, 0, len);
                size += len;
                w.line.add(2L * now.length, () -> {
                    Buf packed = g.loose ? Buf.of(now, len) : w.squeeze.packs(now, 0, len) ? w.squeeze.lzma2(now, 0, len) : Squeeze.loose(now, 0, len);
                    return () -> {
                        put(g, packed);
                        w.moved(len, 0);
                    };
                });
                if (size == in.size) break;
                b = new byte[piece];
                n = in.read(b, 0, piece);
            }
            g.size = size;
            IOException failed = in.failed;
            w.line.add(0, () -> () -> {
                if (!g.loose) put(g, new Buf(1).u8(0));
                end(g);
                if (failed != null) {
                    gone(i, failed, g.size);
                    // On a disk the group stays, with no file in it. The second time, this file isn't tried again.
                    if (w.out.counts()) {
                        w.out.back(w.out.position() - g.packed);
                        groups.remove(g);
                        if (g.lock != null) plan.next--;
                    }
                    return;
                }
                Entry e = new Entry(i);
                e.size = g.size;
                e.crc = sum.getValue();
                g.files.add(e);
                done(i, g.size);
            });
        }
    }

    // Writing.

    private void begin(Group g, boolean lock) throws IOException {
        if (!lock) return;
        g.first = plan.block();
        try {
            g.lock = Cipher.getInstance("AES/CBC/NoPadding");
            g.lock.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(plan.key, "AES"), new IvParameterSpec(g.first));
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private void put(Group g, Buf b) throws IOException {
        g.inner += b.size();
        if (g.lock == null) {
            b.to(w.out);
            g.packed += b.size();
            return;
        }
        for (int off = 0, n; off < b.size(); off += n) {
            n = Math.min(b.size() - off, locked.length - 16);
            lock(g, b.array(), off, n);
        }
    }

    private void lock(Group g, byte[] b, int off, int len) throws IOException {
        try {
            int n = g.lock.update(b, off, len, locked, 0);
            w.out.write(locked, 0, n);
            g.packed += n;
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** Only whole blocks can be encrypted. */
    private void end(Group g) throws IOException {
        int fill = (int) (-g.inner & 15);
        if (g.lock != null && fill > 0) lock(g, new byte[fill], 0, fill);
    }

    // The list at the end.

    /** A number of up to eight bytes. The bits that are set at the start of the first byte say how many follow. */
    private static void number(Buf to, long v) {
        int first = 0, more = 0;
        for (int bit = 0x80; more < 8; more++, bit >>= 1) {
            if (v >>> 7 * (more + 1) == 0) {
                first |= (int) (v >>> 8 * more);
                break;
            }
            first |= bit;
        }
        to.u8(first).number(v, more);
    }

    private static void bits(Buf to, boolean[] b) {
        for (int i = 0; i < b.length; i += 8) {
            int v = 0;
            for (int k = 0; k < 8 && i + k < b.length; k++) if (b[i + k]) v |= 0x80 >> k;
            to.u8(v);
        }
    }

    /** Where the groups are and how they are packed. */
    private void streams(Buf b, long at, List<Group> groups) {
        b.u8(SevenZip.PACKED);
        number(b, at);
        number(b, groups.size());
        b.u8(SevenZip.SIZE);
        for (Group g : groups) number(b, g.packed);
        b.u8(SevenZip.END).u8(SevenZip.UNPACKED).u8(SevenZip.FOLDER);
        number(b, groups.size());
        b.u8(0);
        for (Group g : groups) {
            b.u8(g.lock == null ? 1 : 2);
            // The upper bits say whether settings follow, the lower ones how long the number is.
            if (g.loose) b.u8(1).u8((int) SevenZip.COPY);
            else b.u8(0x21).u8((int) SevenZip.LZMA2).u8(1).u8(Squeeze.code(w.squeeze.dictionary()));
            if (g.lock != null) {
                b.u8(0x24);
                for (int k = 24; k >= 0; k -= 8) b.u8((int) (SevenZip.AES >> k));
                b.u8(2 + salt.length + g.first.length).u8(0xC0 | ROUNDS).u8(salt.length - 1 << 4 | g.first.length - 1).add(salt).add(g.first);
                // What goes into the first coder comes out of the second one.
                b.u8(0).u8(1);
            }
        }
        b.u8(SevenZip.OUT_SIZES);
        for (Group g : groups) {
            number(b, g.size);
            if (g.lock != null) number(b, g.inner);
        }
    }

    private Buf list() {
        Buf b = new Buf(64 << 10);
        b.u8(SevenZip.HEADER);
        List<Entry> all = new ArrayList<>(empty);
        if (!groups.isEmpty()) {
            b.u8(SevenZip.STREAMS);
            streams(b, 0, groups);
            b.u8(SevenZip.END).u8(SevenZip.SPLIT).u8(SevenZip.COUNTS);
            for (Group g : groups) number(b, g.files.size());
            b.u8(SevenZip.SIZE);
            // The size of the last one in each group is what is left.
            for (Group g : groups) for (int i = 0; i < g.files.size() - 1; i++) number(b, g.files.get(i).size);
            b.u8(SevenZip.SUM).u8(1);
            for (Group g : groups) {
                for (Entry e : g.files) b.u32(e.crc);
                all.addAll(g.files);
            }
            b.u8(SevenZip.END).u8(SevenZip.END);
        }
        b.u8(SevenZip.FILES);
        number(b, all.size());
        boolean[] none = new boolean[all.size()], files = new boolean[empty.size()], times = new boolean[all.size()];
        boolean file = false, timed = true;
        for (int i = 0; i < all.size(); i++) {
            Packer.Item item = all.get(i).item;
            none[i] = i < empty.size();
            if (none[i]) file |= files[i] = !item.folder;
            timed &= times[i] = item.modified >= 0;
        }
        if (!empty.isEmpty()) {
            b.u8(SevenZip.EMPTY);
            number(b, none.length + 7 >> 3);
            bits(b, none);
        }
        if (file) {
            b.u8(SevenZip.EMPTY_FILE);
            number(b, files.length + 7 >> 3);
            bits(b, files);
        }
        Buf names = new Buf(64 * all.size());
        for (Entry e : all) names.add(e.item.name.getBytes(StandardCharsets.UTF_16LE)).u16(0);
        b.u8(SevenZip.NAMES);
        number(b, names.size() + 1);
        b.u8(0).write(names.array(), 0, names.size());
        Buf t = new Buf(8 * all.size() + 16).u8(timed ? 1 : 0);
        if (!timed) bits(t, times);
        t.u8(0);
        for (Entry e : all) if (e.item.modified >= 0) t.u64((e.item.modified + SINCE_1601) * 10_000);
        b.u8(SevenZip.MODIFIED);
        number(b, t.size());
        b.write(t.array(), 0, t.size());
        b.u8(SevenZip.ATTRIBUTES);
        number(b, 4L * all.size() + 2);
        b.u8(1).u8(0);
        // Those of Windows in the lower half, those of Linux in the upper one.
        for (Entry e : all) b.u32((e.item.folder ? 040755L : 0100644L) << 16 | 0x8000 | (e.item.folder ? 0x10 : 0x20));
        return b.u8(SevenZip.END).u8(SevenZip.END);
    }

    @Override
    void finish() throws IOException {
        w.ahead.end();
        if (tight != null) hand(tight);
        if (loose != null) hand(loose);
        w.line.end();
        Buf list = list();
        Group g = new Group(false);
        g.size = list.size();
        long at = w.out.position() - START;
        begin(g, w.options.password != null && w.options.hideNames);
        put(g, w.squeeze.lzma2(list.array(), 0, list.size()).u8(0));
        end(g);
        Buf last = new Buf(128).u8(SevenZip.PACKED_HEADER);
        streams(last, at, Collections.singletonList(g));
        last.u8(SevenZip.SUM).u8(1).u32(list.crc()).u8(SevenZip.END).u8(SevenZip.END);
        Buf where = new Buf(20).u64(w.out.position() - START).u64(last.size()).u32(last.crc());
        last.to(w.out);
        byte[] start = new Buf(START).add(MAGIC).u32(where.crc()).add(where.toByteArray()).toByteArray();
        if (w.out.patches()) w.out.patch(0, start);
        else if (plan.start == null) plan.start = start;
        else if (!Arrays.equals(start, plan.start)) throw Fail.damaged("A file was changed while it was packed. Please try again.");
    }
}
