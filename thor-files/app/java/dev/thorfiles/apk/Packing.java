package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Several files as one .zip that never lies on the storage: its size is known at once, and it is put together while it is read.
 * That is how an installed app with its parts becomes one file that can be copied.
 */
final class Packing {
    private static final long LARGE = 0xFFFFFFFFL;
    private static final int UTF8 = 0x800, BUFFER = 1 << 16, PIECE = 1 << 20;

    /** Where a file comes from. */
    interface From {
        SeekableByteChannel open(Stop stop) throws IOException;
    }

    private static final class Item {
        byte[] name;
        long size, time, at;
        From from;
        /** -1 until somebody needed it. */
        volatile long crc = -1;

        /** The large sizes stand in an addition of their own. */
        int head() {
            return 30 + name.length + (size >= LARGE ? 20 : 0);
        }
    }

    private final List<Item> items = new ArrayList<>();
    private long size;

    void add(String name, long bytes, long time, From from) {
        Item i = new Item();
        i.name = name.getBytes(StandardCharsets.UTF_8);
        i.size = bytes;
        i.time = time;
        i.from = from;
        i.at = size;
        size += i.head() + bytes;
        items.add(i);
    }

    void add(String name, byte[] bytes, long time) {
        add(name, bytes.length, time, stop -> new Bytes(bytes));
    }

    /** What the .zip will have. */
    long size() {
        long all = size;
        for (Item i : items) all += list(i, 0).length;
        return all + end(all - size).length;
    }

    SeekableByteChannel open(Stop stop) {
        return new Reading(stop);
    }

    private static ByteBuffer little(int n) {
        return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int when(long time) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(time);
        int year = c.get(Calendar.YEAR);
        if (time <= 0 || year < 1980 || year > 2107) return 1 << 21 | 1 << 16;
        return (year - 1980) << 25 | (c.get(Calendar.MONTH) + 1) << 21 | c.get(Calendar.DAY_OF_MONTH) << 16 | c.get(Calendar.HOUR_OF_DAY) << 11 | c.get(Calendar.MINUTE) << 5
                | c.get(Calendar.SECOND) >> 1;
    }

    private static byte[] head(Item i, long crc) {
        boolean large = i.size >= LARGE;
        int size = (int) (large ? LARGE : i.size);
        ByteBuffer b = little(i.head()).putInt(0x04034b50).putShort((short) (large ? 45 : 10)).putShort((short) UTF8).putShort((short) 0).putInt(when(i.time)).putInt((int) crc)
                .putInt(size).putInt(size).putShort((short) i.name.length).putShort((short) (large ? 20 : 0)).put(i.name);
        if (large) b.putShort((short) 1).putShort((short) 16).putLong(i.size).putLong(i.size);
        return b.array();
    }

    private static byte[] list(Item i, long crc) {
        boolean large = i.size >= LARGE, far = i.at >= LARGE;
        int more = (large ? 16 : 0) + (far ? 8 : 0), size = (int) (large ? LARGE : i.size);
        if (more > 0) more += 4;
        ByteBuffer b = little(46 + i.name.length + more).putInt(0x02014b50).putShort((short) 45).putShort((short) (more > 0 ? 45 : 10)).putShort((short) UTF8).putShort((short) 0)
                .putInt(when(i.time)).putInt((int) crc).putInt(size).putInt(size).putShort((short) i.name.length).putShort((short) more).putShort((short) 0).putShort((short) 0)
                .putShort((short) 0).putInt(0).putInt((int) (far ? LARGE : i.at)).put(i.name);
        if (more > 0) b.putShort((short) 1).putShort((short) (more - 4));
        if (large) b.putLong(i.size).putLong(i.size);
        if (far) b.putLong(i.at);
        return b.array();
    }

    private byte[] end(long list) {
        int n = items.size();
        boolean large = size >= LARGE || list >= LARGE || n >= 0xFFFF;
        ByteBuffer b = little(22 + (large ? 76 : 0));
        if (large) {
            b.putInt(0x06064b50).putLong(44).putShort((short) 45).putShort((short) 45).putInt(0).putInt(0).putLong(n).putLong(n).putLong(list).putLong(size);
            b.putInt(0x07064b50).putInt(0).putLong(size + list).putInt(1);
        }
        int few = large ? 0xFFFF : n;
        return b.putInt(0x06054b50).putInt(0).putShort((short) few).putShort((short) few).putInt((int) (large ? LARGE : list)).putInt((int) (large ? LARGE : size)).putShort((short) 0).array();
    }

    /** The checksum stands in front of a file, so all of it has to be read once before. */
    private static long crc(Item i, Stop stop) throws IOException {
        long known = i.crc;
        if (known >= 0) return known;
        CRC32 c = new CRC32();
        try (SeekableByteChannel in = i.from.open(stop)) {
            ByteBuffer b = ByteBuffer.allocate(PIECE);
            long left = i.size;
            while (left > 0) {
                stop.check();
                b.clear().limit((int) Math.min(PIECE, left));
                int n = in.read(b);
                if (n < 0) throw changed();
                c.update(b.array(), 0, n);
                left -= n;
            }
        }
        return i.crc = c.getValue();
    }

    private static SourceException changed() {
        return new SourceException(SourceException.Kind.DAMAGED, "A file of this app changed in the meantime.");
    }

    /** Reads from one piece after the other. */
    private final class Reading implements SeekableByteChannel {
        private final Stop stop;
        private final long all = Packing.this.size();
        private long at;
        private Item open;
        private SeekableByteChannel in;
        private byte[] tail;
        private boolean closed;

        Reading(Stop stop) {
            this.stop = stop;
        }

        @Override
        public int read(ByteBuffer to) throws IOException {
            if (closed) throw new ClosedChannelException();
            if (at >= all) return to.hasRemaining() ? -1 : 0;
            int before = to.position();
            while (to.hasRemaining() && at < all) {
                int n = at >= size ? piece(tail(), at - size, to) : file(to);
                at += n;
                if (to.position() - before >= BUFFER) break;
            }
            return to.position() - before;
        }

        private int piece(byte[] b, long from, ByteBuffer to) {
            int n = (int) Math.min(to.remaining(), b.length - from);
            to.put(b, (int) from, n);
            return n;
        }

        private int file(ByteBuffer to) throws IOException {
            int a = 0, b = items.size() - 1;
            while (a < b) {
                int m = (a + b + 1) >>> 1;
                if (items.get(m).at <= at) a = m;
                else b = m - 1;
            }
            Item i = items.get(a);
            long in = at - i.at;
            if (in < i.head()) return piece(head(i, crc(i, stop)), in, to);
            return data(i, in - i.head(), to);
        }

        private int data(Item i, long from, ByteBuffer to) throws IOException {
            stop.check();
            if (open != i) {
                shut();
                in = i.from.open(stop);
                open = i;
            }
            if (in.position() != from) in.position(from);
            int limit = to.limit();
            try {
                to.limit((int) Math.min(limit, to.position() + Math.min(i.size - from, Integer.MAX_VALUE - to.position())));
                int n = in.read(to);
                if (n <= 0) throw changed();
                return n;
            } finally {
                to.limit(limit);
            }
        }

        private byte[] tail() throws IOException {
            if (tail != null) return tail;
            ByteBuffer b = ByteBuffer.allocate((int) (all - size));
            for (Item i : items) b.put(list(i, crc(i, stop)));
            return tail = b.put(end(b.position())).array();
        }

        private void shut() throws IOException {
            Closeable c = in;
            in = null;
            open = null;
            if (c != null) c.close();
        }

        @Override
        public long position() {
            return at;
        }

        @Override
        public SeekableByteChannel position(long to) {
            if (to < 0) throw new IllegalArgumentException();
            at = to;
            return this;
        }

        @Override
        public long size() {
            return all;
        }

        @Override
        public boolean isOpen() {
            return !closed;
        }

        @Override
        public void close() throws IOException {
            closed = true;
            shut();
        }

        @Override
        public int write(ByteBuffer from) {
            throw new NonWritableChannelException();
        }

        @Override
        public SeekableByteChannel truncate(long to) {
            throw new NonWritableChannelException();
        }
    }

    /** A short file that exists only here. */
    private static final class Bytes implements SeekableByteChannel {
        private final byte[] b;
        private long at;

        Bytes(byte[] b) {
            this.b = b;
        }

        @Override
        public int read(ByteBuffer to) {
            if (at >= b.length) return -1;
            int n = (int) Math.min(to.remaining(), b.length - at);
            to.put(b, (int) at, n);
            at += n;
            return n;
        }

        @Override
        public long position() {
            return at;
        }

        @Override
        public SeekableByteChannel position(long to) {
            at = to;
            return this;
        }

        @Override
        public long size() {
            return b.length;
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {
        }

        @Override
        public int write(ByteBuffer from) {
            throw new NonWritableChannelException();
        }

        @Override
        public SeekableByteChannel truncate(long to) {
            throw new NonWritableChannelException();
        }
    }
}
