package dev.thorfiles.archive;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** A single packed file, such as "notes.txt.gz". It looks like an archive with one file in it. */
final class Single extends Reader {
    /** So long the file waits for its size, in nanoseconds. Most are small enough for that. */
    private static final long QUICK = 300_000_000;

    private final Packed stream;
    private final Tree.Node item = new Tree.Node();
    private final String name;
    private boolean there;

    /** The head is that of a .gz, or null. */
    Single(Bytes file, Packed stream, Gunzip.Head head, Setup setup) {
        super(file, setup);
        this.stream = stream;
        item.modified = head != null && head.modified >= 0 ? head.modified : setup.modified;
        name = name(setup.name, head == null ? null : head.name);
    }

    /** "notes.txt" for "notes.txt.gz". Only if that leaves no ending, the name inside counts, because people rename the outer one. */
    private static String name(String outer, byte[] inner) {
        int dot = outer.lastIndexOf('.');
        String stem = dot > 0 ? outer.substring(0, dot) : outer + ".unpacked";
        if (outer.toLowerCase(Locale.ROOT).endsWith(".svgz")) stem += ".svg";
        if (inner == null || inner.length == 0 || dot > 0 && !FilePath.ending(stem).isEmpty()) return stem;
        String s = Encodings.utf8(inner);
        s = Names.fit(FilePath.name(s != null ? s : new String(inner, StandardCharsets.ISO_8859_1)));
        return s.isEmpty() ? stem : s;
    }

    @Override
    boolean step(Feed in) throws IOException {
        if (!there) {
            item.size = stream.measure(stop(), null, QUICK);
            add(name, true, false, item, true);
            there = true;
            return item.size < 0;
        }
        // Nothing in the file says how large it becomes, so it's unpacked once for that.
        item.size = stream.measure(stop(), setup.way, Long.MAX_VALUE);
        tree.changed(item);
        return false;
    }

    @Override
    Bytes bytes(Tree.Node file, Stop stop) {
        return this.file;
    }

    @Override
    String target(Tree.Node link, Stop stop) {
        return null;
    }

    @Override
    double speed() {
        return stream.speed();
    }
}
