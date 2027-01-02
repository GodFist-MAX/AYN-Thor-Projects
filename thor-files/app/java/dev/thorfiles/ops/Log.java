package dev.thorfiles.ops;

import dev.thorfiles.fs.FilePath;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * What a job has done so far, one record after the other. Each record reaches the system before the next step, so it
 * outlives a crash of the app. A record that was cut off at the end is ignored.
 *
 * <p>When there is no room for it, the log goes on in memory and is written down as soon as there is. No file depends on
 * it: without the log, a crash can only cost undo and leave an unfinished file behind.
 */
final class Log implements Closeable {
    private static final int HEAD = 8, MAX = 1 << 18;
    private static final int LAST = 1, FROM = 2, TO = 4, TEXT = 8, TIMES = 16, FROM_IN = 32, TO_IN = 64;

    interface Visitor {
        void record(Record r) throws IOException;
    }

    private final File path;
    private final Coder coder = new Coder(false);
    /** Records that aren't in the file: none of them for a private place, whose names must not be written down. */
    private final ArrayDeque<byte[]> memory = new ArrayDeque<>();
    private RandomAccessFile file;
    private long end;
    private boolean dirty, read;
    private long synced = System.nanoTime();

    /** Null keeps the log in memory. */
    Log(File path) {
        this.path = path;
    }

    synchronized void add(Record r) throws IOException {
        if (path != null && !read) catchUp();
        memory.add(coder.encode(r));
        if (path != null) flush();
    }

    /** Before the first new record: finds the end of what is there, and the folders that were open then. */
    private void catchUp() throws IOException {
        end = path.exists() ? walk(coder, r -> { }, null) : 0;
        read = true;
    }

    private void flush() {
        try {
            if (file == null) {
                file = new RandomAccessFile(path, "rw");
                file.setLength(end);
            }
            while (!memory.isEmpty()) {
                byte[] b = memory.peek();
                file.seek(end);
                file.write(b);
                end += b.length;
                dirty = true;
                memory.poll();
            }
            // No file depends on this. It only keeps undo and "go on" complete after a power cut.
            if (System.nanoTime() - synced > 2_000_000_000L) sync();
        } catch (IOException e) {
            // Half a record would hide everything that comes after it.
            try {
                if (file != null) file.setLength(end);
            } catch (IOException ignored) {
                // The next record is written over it.
            }
        }
    }

    synchronized void sync() {
        try {
            if (dirty && file != null) file.getFD().sync();
        } catch (IOException ignored) {
            // The system still has it, and writes it when it can.
        }
        dirty = false;
        synced = System.nanoTime();
    }

    /** Closes the file. The log can still be read, and a new record opens it again. */
    @Override
    public synchronized void close() {
        if (file == null) return;
        sync();
        try {
            file.close();
        } catch (IOException ignored) {
            // Everything was handed over before.
        }
        file = null;
    }

    synchronized void read(Visitor v) throws IOException {
        Coder c = new Coder(false);
        if (path != null && path.exists()) walk(c, v, null);
        for (byte[] b : memory) v.record(c.decode(b, HEAD, b.length - HEAD));
    }

    /** Reads from the last record to the first, which is the order in which to undo them. Before that, "first" gets all of them in order. */
    synchronized void readBack(Visitor first, Visitor v) throws IOException {
        Coder c = new Coder(true);
        Positions at = new Positions();
        if (path != null && path.exists()) walk(c, first, at);
        List<byte[]> rest = new ArrayList<>(memory);
        for (byte[] b : rest) first.record(c.decode(b, HEAD, b.length - HEAD));
        c.back = true;
        for (int i = rest.size() - 1; i >= 0; i--) v.record(c.decode(rest.get(i), HEAD, rest.get(i).length - HEAD));
        if (at.count == 0) return;
        try (RandomAccessFile in = new RandomAccessFile(path, "r")) {
            byte[] head = new byte[HEAD];
            for (int i = at.count - 1; i >= 0; i--) {
                in.seek(at.list[i]);
                in.readFully(head);
                byte[] body = new byte[getInt(head, 0)];
                in.readFully(body);
                v.record(c.decode(body, 0, body.length));
            }
        }
    }

    /** Visits every whole record in the file and returns where the last one ends. */
    private long walk(Coder c, Visitor v, Positions positions) throws IOException {
        long at = 0;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(path), 1 << 16))) {
            byte[] body = new byte[512];
            while (true) {
                int length, sum;
                try {
                    length = in.readInt();
                    sum = in.readInt();
                    if (length <= 0 || length > MAX) return at;
                    if (length > body.length) body = new byte[length * 2];
                    in.readFully(body, 0, length);
                } catch (EOFException e) {
                    return at;
                }
                CRC32 crc = new CRC32();
                crc.update(body, 0, length);
                if ((int) crc.getValue() != sum) return at;
                v.record(c.decode(body, 0, length));
                if (positions != null) positions.add(at);
                at += HEAD + length;
            }
        }
    }

    /** A folder that is being filled. */
    private static final class Base {
        final int a, b;
        final String from, to;

        Base(Record r) {
            a = r.a;
            b = r.b;
            from = r.from;
            to = r.to;
        }
    }

    /**
     * Turns records into bytes and back. What lies in a folder of the job is kept as its name only, which makes the log of
     * a hundred thousand files about five times smaller.
     */
    private static final class Coder {
        private final boolean keep;
        /** The folders by their number, and the numbers of those that are open by their entry. */
        private final Map<Integer, Base> bases = new HashMap<>();
        private final Map<Integer, Integer> open = new HashMap<>();
        private int count;
        boolean back;

        Coder(boolean keep) {
            this.keep = keep;
        }

        private void seen(Record r) {
            if (back) return;
            if (r.type == Record.Type.MADE) {
                Integer before = open.put(r.entry, count);
                if (before != null && !keep) bases.remove(before);
                bases.put(count++, new Base(r));
            } else if (r.type == Record.Type.CLOSED) {
                Integer done = open.remove(r.code);
                if (done != null && !keep) bases.remove(done);
            }
        }

        byte[] encode(Record r) throws IOException {
            Integer n = r.in < 0 ? null : open.get(r.in);
            Base base = n == null ? null : bases.get(n);
            boolean from = base != null && base.from != null && r.from != null && r.a == base.a && base.from.equals(FilePath.parent(r.from));
            boolean to = base != null && base.to != null && r.to != null && r.b == base.b && base.to.equals(FilePath.parent(r.to));
            boolean times = r.size != -1 || r.modified != -1 || r.before != -1;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeLong(0);
            out.writeByte(r.type.ordinal());
            out.writeByte((r.last ? LAST : 0) | (r.from != null ? FROM : 0) | (r.to != null ? TO : 0) | (r.text != null ? TEXT : 0)
                    | (times ? TIMES : 0) | (from ? FROM_IN : 0) | (to ? TO_IN : 0));
            out.writeInt(r.entry);
            out.writeInt(r.code);
            out.writeByte(r.a);
            out.writeByte(r.b);
            if (from || to) out.writeInt(n);
            // writeUTF keeps every Java string as it is, also the broken ones that damaged file names turn into.
            if (r.from != null) out.writeUTF(from ? FilePath.name(r.from) : r.from);
            if (r.to != null) out.writeUTF(to ? FilePath.name(r.to) : r.to);
            if (r.text != null) out.writeUTF(r.text);
            if (times) {
                out.writeLong(r.size);
                out.writeLong(r.modified);
                out.writeLong(r.before);
            }
            seen(r);
            byte[] b = bytes.toByteArray();
            CRC32 crc = new CRC32();
            crc.update(b, HEAD, b.length - HEAD);
            putInt(b, 0, b.length - HEAD);
            putInt(b, 4, (int) crc.getValue());
            return b;
        }

        Record decode(byte[] b, int off, int length) throws IOException {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b, off, length));
            Record r = new Record();
            int type = in.readUnsignedByte();
            if (type >= Record.Type.values().length) throw new IOException("unknown record " + type);
            r.type = Record.Type.values()[type];
            int has = in.readUnsignedByte();
            r.last = (has & LAST) != 0;
            r.entry = in.readInt();
            r.code = in.readInt();
            r.a = in.readUnsignedByte();
            r.b = in.readUnsignedByte();
            Base base = null;
            if ((has & (FROM_IN | TO_IN)) != 0) {
                base = bases.get(in.readInt());
                if (base == null) throw new IOException("a folder is missing in the log");
            }
            if ((has & FROM) != 0) r.from = (has & FROM_IN) != 0 ? FilePath.join(base.from, in.readUTF()) : in.readUTF();
            if ((has & TO) != 0) r.to = (has & TO_IN) != 0 ? FilePath.join(base.to, in.readUTF()) : in.readUTF();
            if ((has & TEXT) != 0) r.text = in.readUTF();
            if ((has & TIMES) != 0) r.times(in.readLong(), in.readLong(), in.readLong());
            seen(r);
            return r;
        }
    }

    private static final class Positions {
        long[] list = new long[1024];
        int count;

        void add(long at) {
            if (count == list.length) list = Arrays.copyOf(list, count * 2);
            list[count++] = at;
        }
    }

    private static void putInt(byte[] b, int at, int v) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) (v >>> (24 - 8 * i));
    }

    private static int getInt(byte[] b, int at) {
        return (b[at] & 255) << 24 | (b[at + 1] & 255) << 16 | (b[at + 2] & 255) << 8 | b[at + 3] & 255;
    }
}
