package dev.thorfiles.ops;

import dev.thorfiles.fs.FilePath;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;

/**
 * Every step of a job in order, on disk, because a plan for a million files doesn't fit into an app's memory.
 * An item in the folder that is open at that point is kept as its name only.
 */
final class Plan {
    private static final int SHORT = 1, FOLDER = 2, REMOVE = 4, ROOT = 8, THERE = 16, THERE_FOLDER = 32, KEEPERS = 64, NO_TO = 128;
    /** In the byte of the act. */
    private static final int BEFORE = 128, NOTE = 64, CODE = 32;

    private final File file;
    private byte[] memory;

    /** Null keeps the plan in memory, for when there is no room to write it down. */
    Plan(File file) {
        this.file = file;
    }

    boolean ready() {
        return memory != null || file != null && file.exists();
    }

    void drop() {
        memory = null;
        if (file != null) file.delete();
    }

    /** Adds up what is in it, for a job that goes on after the app has started again. */
    void count(Progress p) throws IOException {
        try (Reader in = new Reader()) {
            while (in.next() != null) {
                // The reader counts.
            }
            p.total(in.items, in.bytes, in.checks);
        }
    }

    private static final class Open {
        final String from, to;
        final int a, b;

        Open(Entry e) {
            from = e.from;
            to = e.to;
            a = e.a;
            b = e.b;
        }

        boolean holds(Entry e) {
            if (e.a != a || e.b != b || e.from == null || from == null || !from.equals(FilePath.parent(e.from))) return false;
            if (e.to == null || to == null) return e.to == to;
            return to.equals(FilePath.parent(e.to)) && FilePath.name(e.from).equals(FilePath.name(e.to));
        }
    }

    /** Writes a plan. It counts only after finish(). */
    final class Writer implements Closeable {
        private final File temp = file == null ? null : new File(file.getPath() + ".new");
        private final ByteArrayOutputStream bytes = file == null ? new ByteArrayOutputStream() : null;
        private final FileOutputStream stream;
        private final DataOutputStream out;
        private final ArrayDeque<Open> open = new ArrayDeque<>();
        private int count;

        Writer() throws IOException {
            stream = temp == null ? null : new FileOutputStream(temp);
            OutputStream o = stream == null ? bytes : stream;
            out = new DataOutputStream(new BufferedOutputStream(o, 1 << 16));
        }

        void add(Entry e) throws IOException {
            boolean shorter = e.act != Entry.Act.END && !open.isEmpty() && open.peek().holds(e);
            out.writeByte(e.act.ordinal() + 1 | (e.before != -1 ? BEFORE : 0) | (e.note != null ? NOTE : 0) | (e.code != 0 ? CODE : 0));
            out.writeByte((shorter ? SHORT : 0) | (e.folder ? FOLDER : 0) | (e.remove ? REMOVE : 0) | (e.root ? ROOT : 0)
                    | (e.there ? THERE : 0) | (e.thereFolder ? THERE_FOLDER : 0) | (e.keepers != null ? KEEPERS : 0)
                    | (e.to == null ? NO_TO : 0));
            if (e.act == Entry.Act.END) {
                open.pop();
            } else if (shorter) {
                out.writeUTF(FilePath.name(e.from));
            } else {
                out.writeByte(e.a);
                out.writeByte(e.b);
                out.writeUTF(e.from == null ? "" : e.from);
                if (e.to != null) out.writeUTF(e.to);
            }
            out.writeLong(e.size);
            out.writeLong(e.modified);
            if (e.before != -1) out.writeLong(e.before);
            if (e.note != null) out.writeUTF(e.note);
            if (e.code != 0) out.writeByte(e.code);
            if (e.there) {
                out.writeLong(e.thereSize);
                out.writeLong(e.thereModified);
            }
            if (e.keepers != null) {
                out.writeInt(e.keepers.size());
                for (Entry.Keeper k : e.keepers) {
                    out.writeByte(k.source);
                    out.writeUTF(k.path);
                    out.writeLong(k.size);
                    out.writeLong(k.modified);
                }
            }
            if (e.opens()) open.push(new Open(e));
            count++;
        }

        /** The number that the next entry gets. */
        int count() {
            return count;
        }

        void finish() throws IOException {
            out.writeByte(0);
            out.flush();
            if (temp == null) {
                memory = bytes.toByteArray();
                return;
            }
            stream.getFD().sync();
            out.close();
            if (!temp.renameTo(file)) throw new IOException("can't keep the plan");
        }

        @Override
        public void close() throws IOException {
            try {
                if (stream != null) stream.close();
            } finally {
                if (temp != null) temp.delete();
            }
        }
    }

    final class Reader implements Closeable {
        private final DataInputStream in;
        private final ArrayDeque<Open> open = new ArrayDeque<>();
        private int index = -1;
        /** What the entries so far are about: items, bytes to copy, and bytes to compare afterwards. */
        int items;
        long bytes, checks;

        Reader() throws IOException {
            InputStream i = memory != null ? new ByteArrayInputStream(memory) : new FileInputStream(file);
            in = new DataInputStream(new BufferedInputStream(i, 1 << 16));
        }

        /** The next entry, or null behind the last one. */
        Entry next() throws IOException {
            int act = in.readUnsignedByte();
            if (act == 0) return null;
            Entry e = new Entry(Entry.Act.values()[(act & ~(BEFORE | NOTE | CODE)) - 1]);
            int has = in.readUnsignedByte();
            e.folder = (has & FOLDER) != 0;
            e.remove = (has & REMOVE) != 0;
            e.root = (has & ROOT) != 0;
            e.there = (has & THERE) != 0;
            e.thereFolder = (has & THERE_FOLDER) != 0;
            if (e.act == Entry.Act.END) {
                Open o = open.pop();
                e.from(o.a, o.from).to(o.b, o.to);
            } else if ((has & SHORT) != 0) {
                Open o = open.peek();
                String name = in.readUTF();
                e.from(o.a, FilePath.join(o.from, name)).to(o.b, (has & NO_TO) != 0 ? null : FilePath.join(o.to, name));
            } else {
                e.a = in.readUnsignedByte();
                e.b = in.readUnsignedByte();
                String from = in.readUTF();
                e.from = from.isEmpty() ? null : from;
                if ((has & NO_TO) == 0) e.to = in.readUTF();
            }
            e.size = in.readLong();
            e.modified = in.readLong();
            if ((act & BEFORE) != 0) e.before = in.readLong();
            if ((act & NOTE) != 0) e.note = in.readUTF();
            if ((act & CODE) != 0) e.code = in.readUnsignedByte();
            if (e.there) {
                e.thereSize = in.readLong();
                e.thereModified = in.readLong();
            }
            if ((has & KEEPERS) != 0) {
                int n = in.readInt();
                for (int i = 0; i < n; i++) {
                    e.keep(new Entry.Keeper(in.readUnsignedByte(), in.readUTF(), in.readLong(), in.readLong()));
                }
            }
            if (e.opens()) open.push(new Open(e));
            index++;
            if (e.act != Entry.Act.END) items++;
            if (e.copies()) bytes += Math.max(0, e.size);
            if (e.checks()) checks += Math.max(0, e.size);
            return e;
        }

        /** The number of the entry that next() returned last. */
        int index() {
            return index;
        }

        /** Skips what is left of the folder that was opened last, its END included. */
        void leaveFolder() throws IOException {
            for (int depth = open.size(); open.size() >= depth; ) {
                if (next() == null) return;
            }
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }
}
