package dev.thorfiles.ops;

import dev.thorfiles.fs.FilePath;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** The files that a job reads and changes, to tell whether two jobs get in each other's way. */
final class Claims {
    private final Set<String> reads = new HashSet<>(), writes = new HashSet<>();

    static Claims of(Order o) {
        Claims c = new Claims();
        boolean reads = o.kind == Job.Kind.COPY || o.kind == Job.Kind.WORK;
        for (Order.Item i : o.items) {
            if (i.from != null) (reads ? c.reads : c.writes).add(key(o.sources.get(i.a), i.from));
            if (i.to != null) c.writes.add(key(o.sources.get(i.b), i.from == null || FilePath.parent(i.from) != null ? i.target() : i.to));
            if (i.keepers != null) for (Entry.Keeper k : i.keepers) c.reads.add(key(o.sources.get(k.source), k.path));
        }
        return c;
    }

    /** Upper and lower case count as the same, because nobody knows yet whether the place tells them apart. */
    private static String key(String source, String path) {
        return source + "\n" + path.toLowerCase(Locale.ROOT);
    }

    boolean meets(Claims other) {
        return touches(writes, other.writes) || touches(writes, other.reads) || touches(reads, other.writes);
    }

    boolean meets(String source, String path) {
        Claims c = new Claims();
        c.writes.add(key(source, path));
        return meets(c);
    }

    private static boolean touches(Set<String> a, Set<String> b) {
        return !a.isEmpty() && !b.isEmpty() && (isIn(a, b) || isIn(b, a));
    }

    /** Whether a path of the one is a path of the other, or lies in it. */
    private static boolean isIn(Set<String> paths, Set<String> folders) {
        for (String p : paths) {
            int at = p.indexOf('\n') + 1;
            for (String f = p.substring(at); f != null; f = FilePath.parent(f)) {
                if (folders.contains(p.substring(0, at) + f)) return true;
            }
        }
        return false;
    }
}
