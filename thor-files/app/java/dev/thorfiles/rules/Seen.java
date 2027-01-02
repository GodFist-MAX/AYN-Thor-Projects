package dev.thorfiles.rules;

import dev.thorfiles.fs.FileItem;

import java.io.File;
import java.io.IOException;

/**
 * The files that a rule has taken. It takes each of them once. If one comes back unchanged, then the user or another rule
 * has put it there, and it stays. So no file goes in a circle, and a copy that was deleted isn't made again.
 *
 * <p>It counts for one target: with another one, the rule looks at all files anew.
 */
final class Seen {
    private final Table marks;
    private final String goal;

    Seen(File file, Rule r) {
        marks = new Table(file, 0);
        goal = r.act + "\n" + r.target() + "\n";
    }

    /** The same path, size and time give the same number. An SD card can only keep every other second. */
    long mark(String source, FileItem i) {
        return Table.hash(goal + source + "\n" + i.path + "\n" + i.size + "\n" + Math.floorDiv(i.modified, 2000L));
    }

    boolean has(String source, FileItem i) {
        return marks.get(mark(source, i)) != null;
    }

    void add(String source, FileItem i) {
        marks.put(mark(source, i));
    }

    /** This version has left the target for a newer one. If the file goes back to it, it is copied again. */
    void remove(long mark) {
        marks.remove(mark);
    }

    void save() throws IOException {
        marks.save();
    }
}
