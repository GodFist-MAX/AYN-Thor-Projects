package dev.thorfiles.rules;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.NewFile;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The files that a rule has taken. It takes each of them once. If one comes back unchanged, then the user or another rule
 * has put it there, and it stays. So no file goes in a circle, and a copy that was deleted isn't made again.
 *
 * <p>Only a number is kept for each file, which says nothing about its name. It counts for one target: with another one,
 * the rule looks at all files anew.
 */
final class Seen {
    private static final int MOST = 100_000;
    private final File file;
    private final String goal;
    private final Set<Long> marks = new LinkedHashSet<>();
    private boolean changed;

    Seen(File file, Rule r) {
        this.file = file;
        goal = r.act + "\n" + r.target() + "\n";
        if (!file.exists()) return;
        try (DataInputStream in = new DataInputStream(Files.newInputStream(file.toPath()))) {
            byte[] b = new byte[(int) Math.min(file.length(), MOST * 8L)];
            in.readFully(b);
            for (int i = 0; i + 8 <= b.length; i += 8) {
                long m = 0;
                for (int j = 0; j < 8; j++) m = m << 8 | b[i + j] & 0xff;
                marks.add(m);
            }
        } catch (IOException e) {
            // Then it looks at the target alone, and a file that is there already isn't taken either.
        }
    }

    /** The same path, size and time give the same number. An SD card can only keep every other second. */
    long mark(String source, FileItem i) {
        long h = 0xcbf29ce484222325L;
        String s = goal + source + "\n" + i.path + "\n" + i.size + "\n" + Math.floorDiv(i.modified, 2000L);
        for (int j = 0; j < s.length(); j++) h = (h ^ s.charAt(j)) * 0x100000001b3L;
        h = (h ^ h >>> 33) * 0xff51afd7ed558ccdL;
        return h ^ h >>> 33;
    }

    boolean has(String source, FileItem i) {
        return marks.contains(mark(source, i));
    }

    void add(String source, FileItem i) {
        long m = mark(source, i);
        // To the end of the line, so that the oldest ones go first.
        marks.remove(m);
        marks.add(m);
        changed = true;
    }

    void remove(String source, FileItem i) {
        if (marks.remove(mark(source, i))) changed = true;
    }

    void save() throws IOException {
        if (!changed) return;
        for (Iterator<Long> i = marks.iterator(); marks.size() > MOST; ) {
            i.next();
            i.remove();
        }
        ByteArrayOutputStream all = new ByteArrayOutputStream(marks.size() * 8);
        DataOutputStream out = new DataOutputStream(all);
        for (long m : marks) out.writeLong(m);
        NewFile.write(file, all.toByteArray());
        changed = false;
    }
}
