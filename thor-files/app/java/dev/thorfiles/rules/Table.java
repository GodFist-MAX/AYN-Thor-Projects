package dev.thorfiles.rules;

import dev.thorfiles.fs.NewFile;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A rule's memory for many files: some numbers for each of them, in one of the app's own files. A file goes by a number too,
 * which says nothing about its name.
 */
final class Table {
    private static final int MOST = 100_000;
    private static final long[] NOTHING = {};
    private final File file;
    private final int width;
    private final Map<Long, long[]> rows = new LinkedHashMap<>();
    private boolean changed;

    /** Width: how many numbers there are for each file. */
    Table(File file, int width) {
        this.file = file;
        this.width = width;
        if (!file.exists()) return;
        try (DataInputStream in = new DataInputStream(Files.newInputStream(file.toPath()))) {
            byte[] b = new byte[(int) Math.min(file.length(), MOST * 8L * (1 + width))];
            in.readFully(b);
            LongBuffer n = ByteBuffer.wrap(b).asLongBuffer();
            while (n.remaining() > width) {
                long key = n.get();
                long[] row = width == 0 ? NOTHING : new long[width];
                n.get(row);
                rows.put(key, row);
            }
        } catch (IOException e) {
            // Then the rule only knows what it sees at its target, and leaves that alone.
        }
    }

    /** The number of a text. Two texts practically never have the same one. */
    static long hash(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) h = (h ^ s.charAt(i)) * 0x100000001b3L;
        h = (h ^ h >>> 33) * 0xff51afd7ed558ccdL;
        return h ^ h >>> 33;
    }

    /** Null if nothing is known about it. */
    long[] get(long key) {
        return rows.get(key);
    }

    void put(long key, long... row) {
        // To the end of the line, so that the oldest ones go first.
        rows.remove(key);
        rows.put(key, width == 0 ? NOTHING : row);
        changed = true;
    }

    void remove(long key) {
        if (rows.remove(key) != null) changed = true;
    }

    void save() throws IOException {
        if (!changed) return;
        for (Iterator<Long> i = rows.keySet().iterator(); rows.size() > MOST; ) {
            i.next();
            i.remove();
        }
        ByteArrayOutputStream all = new ByteArrayOutputStream(rows.size() * 8 * (1 + width));
        DataOutputStream out = new DataOutputStream(all);
        for (Map.Entry<Long, long[]> e : rows.entrySet()) {
            out.writeLong(e.getKey());
            for (long n : e.getValue()) out.writeLong(n);
        }
        NewFile.write(file, all.toByteArray());
        changed = false;
    }
}
