package dev.thorfiles.archive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.zip.CRC32;

/**
 * Makes a .zip that every program can open. Small files are packed each on a thread of its own, large ones in pieces
 * that follow each other in one Deflate stream.
 */
final class ZipWriter extends Writer {
    private static final int PIECE = 1 << 20, STORED = 0, DEFLATED = 8, LOCKED = 99;
    /** Files and places from here on need the longer fields that came later. Some room is left for a file that grows when it is packed. */
    private static final long LARGE = 4_000_000_000L;
    private static final long MOST = 0xFFFFFFFFL;

    /** What the archive says about a file, in front of it and in the list at the end. */
    private static final class Head {
        final byte[] name;
        final boolean folder, plain;
        final long time;
        /** The fields for sizes in front of the file are the longer ones. */
        boolean large;
        /** The sum and the sizes only come behind the file. */
        boolean later;
        boolean locked;
        int method;
        long crc, packed, size, offset;

        Head(Packer.Item i) {
            name = (i.folder ? i.name + "/" : i.name).getBytes(StandardCharsets.UTF_8);
            plain = Encodings.plain(name);
            folder = i.folder;
            time = i.modified;
        }
    }

    private final ZoneId zone = ZoneId.systemDefault();
    private final byte[] password;
    private final Buf list = new Buf(64 << 10);
    /** Files that were small when somebody looked. */
    private final ArrayDeque<Packer.Item> grown = new ArrayDeque<>();
    private long count;

    ZipWriter(Packer.Work w) {
        super(w);
        password = w.options.password == null ? null : Passwords.bytes(w.options.password).get(0);
    }

    // What stands around the files.

    private boolean clock(Head h) {
        return h.time >= 0 && h.time / 1000 <= Integer.MAX_VALUE;
    }

    /** What is the same in front of a file and in the list. */
    private void common(Buf to, Head h, boolean inList) {
        boolean large = inList ? h.size >= MOST || h.packed >= MOST || h.offset >= MOST : h.large;
        to.u16(h.locked ? 51 : large ? 45 : h.folder || h.method == DEFLATED ? 20 : 10);
        to.u16((h.plain ? 0 : 1 << 11) | (h.locked ? 1 : 0) | (h.later ? 1 << 3 : 0));
        to.u16(h.locked ? LOCKED : h.method);
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(Math.max(0, h.time)), zone);
        if (t.getYear() < 1980 || t.getYear() > 2107) to.u16(0).u16(1 << 5 | 1);
        else to.u16(t.getHour() << 11 | t.getMinute() << 5 | t.getSecond() / 2).u16(t.getYear() - 1980 << 9 | t.getMonthValue() << 5 | t.getDayOfMonth());
        boolean known = inList || !h.later;
        // With a password, the sum in the encrypted file takes the place of this one, which would tell about its content.
        to.u32(known && !h.locked ? h.crc : 0);
        to.u32(large ? MOST : known ? h.packed : 0).u32(large ? MOST : known ? h.size : 0);
        to.u16(h.name.length);
    }

    private void more(Buf to, Head h) {
        if (clock(h)) to.u16(0x5455).u16(5).u8(1).u32(h.time / 1000);
        if (h.locked) to.u16(0x9901).u16(7).u16(2).u8('A').u8('E').u8(3).u16(h.method);
    }

    private Buf front(Head h) {
        Buf more = new Buf(64), b = new Buf(128);
        // First, so that its place is known when the sizes are.
        if (h.large) more.u16(1).u16(16).u64(h.later ? 0 : h.size).u64(h.later ? 0 : h.packed);
        more(more, h);
        b.u32(0x04034B50);
        common(b, h, false);
        b.u16(more.size()).add(h.name).add(more.toByteArray());
        return b;
    }

    private void list(Head h) {
        boolean large = h.size >= MOST || h.packed >= MOST || h.offset >= MOST;
        Buf more = new Buf(64);
        if (large) more.u16(1).u16(24).u64(h.size).u64(h.packed).u64(h.offset);
        more(more, h);
        list.u32(0x02014B50).u16(3 << 8 | (large ? 45 : 20));
        common(list, h, true);
        list.u16(more.size()).u16(0).u16(0).u16(0).u32((long) (h.folder ? 040755 : 0100644) << 16 | (h.folder ? 0x10 : 0)).u32(large ? MOST : h.offset);
        list.add(h.name).add(more.toByteArray());
        count++;
    }

    @Override
    void folder(Packer.Item i) throws IOException {
        Head h = new Head(i);
        w.line.add(0, () -> () -> {
            h.offset = w.out.position();
            front(h).to(w.out);
            list(h);
        });
    }

    // Files.

    /** A small file goes its whole way on a thread of its own, and only its turn to be written waits for the others. */
    @Override
    void file(Packer.Item i) throws IOException {
        if (i.size < 0 || i.size > SMALL) {
            large(i);
            return;
        }
        Small early = w.inOrder ? read(i) : null;
        w.line.add(2 * i.size + 1024, () -> {
            Small s = early == null ? read(i) : early;
            if (s.failed != null) return () -> gone(i, s.failed, 0);
            if (s.bytes == null) return () -> grown.add(i);
            return pack(i, s);
        });
    }

    @Override
    void small(Packer.Item i, Small s) throws IOException {
        pack(i, s).run();
    }

    private Line.Finish pack(Packer.Item i, Small s) throws IOException {
        Head h = new Head(i);
        h.crc = s.crc;
        h.size = s.bytes.length;
        Buf data = Buf.of(s.bytes, s.bytes.length);
        if (s.packs) {
            Buf less = w.squeeze.deflate(s.bytes, 0, s.bytes.length, 0, true);
            if (less.size() < data.size()) {
                data = less;
                h.method = DEFLATED;
            }
        }
        if (password != null) {
            Aes.Out lock = new Aes.Out(password);
            lock.turn(data.array(), 0, data.size());
            Buf all = new Buf(data.size() + 28).add(lock.head());
            all.write(data.array(), 0, data.size());
            data = all.add(lock.sum());
            h.locked = true;
        }
        h.packed = data.size();
        Buf front = front(h), packed = data;
        return () -> {
            h.offset = w.out.position();
            front.to(w.out);
            packed.to(w.out);
            list(h);
            done(i, 0);
        };
    }

    /** A file that is packed in pieces while it is read. What is only known at its end is written over its front, or behind it. */
    @Override
    void large(Packer.Item i) throws IOException {
        int back = Squeeze.LOOK_BACK;
        try (Large in = new Large(i)) {
            byte[] first = new byte[back + PIECE];
            int n = in.read(first, back, PIECE);
            if (n == 0 && in.failed != null) {
                IOException why = in.failed;
                w.line.add(0, () -> () -> gone(i, why, 0));
                return;
            }
            boolean loose = w.options.level == Packer.Level.STORE || packed(i.name) && !packs(first, back, Math.min(n, 256 << 10));
            Head h = new Head(i);
            h.later = !w.out.patches();
            // Who unpacks a stream without knowing its size has to see where it ends, and bytes as they are don't tell.
            h.method = loose && !h.later ? STORED : DEFLATED;
            h.large = in.size < 0 || in.size >= LARGE;
            h.locked = password != null;
            Aes.Out lock = h.locked ? new Aes.Out(password) : null;
            w.line.add(0, () -> () -> {
                h.offset = w.out.position();
                front(h).to(w.out);
                if (lock != null) put(h, Buf.of(lock.head(), lock.head().length));
            });
            CRC32 sum = new CRC32();
            long size = 0;
            byte[] b = first;
            for (int known = 0; n > 0; ) {
                byte[] piece = b;
                int len = n, before = known;
                sum.update(piece, back, len);
                size += len;
                w.line.add(2L * piece.length, () -> {
                    Buf packed = h.method == STORED ? Buf.of(Arrays.copyOfRange(piece, back, back + len), len)
                            : loose ? Squeeze.stored(piece, back, len, false) : w.squeeze.deflate(piece, back, len, before, false);
                    return () -> {
                        if (lock != null) lock.turn(packed.array(), 0, packed.size());
                        put(h, packed);
                        w.moved(len, 0);
                    };
                });
                b = new byte[back + PIECE];
                System.arraycopy(piece, len, b, 0, back);
                known = Math.min(back, known + len);
                n = in.read(b, back, PIECE);
            }
            long all = size;
            IOException failed = in.failed;
            w.line.add(0, () -> () -> {
                if (h.method == DEFLATED) {
                    byte[] end = Squeeze.END.clone();
                    if (lock != null) lock.turn(end, 0, end.length);
                    put(h, Buf.of(end, end.length));
                }
                if (lock != null) put(h, Buf.of(lock.sum(), 10));
                h.size = all;
                h.crc = sum.getValue();
                sizes(h);
                if (failed == null) {
                    list(h);
                    done(i, all);
                } else {
                    // Its start is in the archive, but the list doesn't have it, and the list is what counts.
                    gone(i, failed, all);
                }
            });
        }
    }

    private void put(Head h, Buf b) throws IOException {
        b.to(w.out);
        h.packed += b.size();
    }

    private void sizes(Head h) throws IOException {
        long crc = h.locked ? 0 : h.crc;
        if (!h.large && (h.size >= MOST || h.packed >= MOST)) throw Fail.unsupported("A file became larger than 4 GB while it was packed.");
        if (h.later) {
            int n = h.large ? 8 : 4;
            new Buf(24).u32(0x08074B50).u32(crc).number(h.packed, n).number(h.size, n).to(w.out);
            return;
        }
        Buf b = new Buf(12).u32(crc);
        if (!h.large) b.u32(h.packed).u32(h.size);
        w.out.patch(h.offset + 14, b.toByteArray());
        if (h.large) w.out.patch(h.offset + 30 + h.name.length + 4, new Buf(16).u64(h.size).u64(h.packed).toByteArray());
    }

    @Override
    void finish() throws IOException {
        w.line.end();
        while (!grown.isEmpty()) {
            large(grown.remove());
            w.line.end();
        }
        long at = w.out.position(), size = list.size();
        list.to(w.out);
        Buf b = new Buf(98);
        if (count >= 0xFFFF || at >= MOST || size >= MOST) {
            b.u32(0x06064B50).u64(44).u16(3 << 8 | 45).u16(45).u32(0).u32(0).u64(count).u64(count).u64(size).u64(at);
            b.u32(0x07064B50).u32(0).u64(at + size).u32(1);
        }
        int n = (int) Math.min(0xFFFF, count);
        b.u32(0x06054B50).u16(0).u16(0).u16(n).u16(n).u32(Math.min(MOST, size)).u32(Math.min(MOST, at)).u16(0);
        b.to(w.out);
        if (password != null) Passwords.wipe(password);
    }
}
