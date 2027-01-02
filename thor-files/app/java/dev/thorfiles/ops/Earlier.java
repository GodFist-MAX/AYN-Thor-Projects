package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The copies that the first tries of a move have made and checked. A second one needs all of them, because the originals
 * go together or not at all, and it doesn't make them again.
 */
final class Earlier {
    private final Map<String, Order.Item> picked = new HashMap<>();
    private final Sums pairs = new Sums();
    /** Where a copy is, if that isn't the path that it would get now. */
    private final Map<Long, String> elsewhere = new HashMap<>();

    /** From the last try to the first one. */
    Earlier(Job job, List<Job> before) throws IOException {
        for (Order.Item i : job.order.items) picked.put(job.order.sources.get(i.a) + "\n" + i.from, i);
        for (Job old : before) {
            old.log.read(r -> {
                if (r.type != Record.Type.CHECKED) return;
                String a = old.order.sources.get(r.a), b = old.order.sources.get(r.b);
                long size = Brought.size(r);
                pairs.add(pair(a, r.from, size, r.before, b, r.to, Brought.copySize(r), r.modified));
                if (!r.to.equals(expected(a, r.from))) elsewhere.putIfAbsent(original(a, r.from, size, r.before), r.to);
            });
        }
    }

    private String expected(String source, String path) {
        for (String p = path; p != null; p = FilePath.parent(p)) {
            Order.Item i = picked.get(source + "\n" + p);
            if (i != null) return i.target() + path.substring(p.length());
        }
        return null;
    }

    private static long original(String source, String path, long size, long modified) {
        return Sums.of(source + "\n" + path, size, modified);
    }

    private static long pair(String a, String from, long size, long modified, String b, String to, long copySize, long copyModified) {
        return Sums.of(a + "\n" + from + "\n" + b + "\n" + to, from.length(), to.length(), size, modified, copySize, copyModified);
    }

    /** Where the copy of this file is, if there is one. "to" is the path that it would get now. */
    String path(String source, FileItem item, String to) {
        return elsewhere.getOrDefault(original(source, item.path, item.size, item.modified), to);
    }

    /** Whether the one is the checked copy of the other, and neither has changed since. */
    boolean has(String a, FileItem item, String b, FileItem copy) {
        return pairs.has(pair(a, item.path, item.size, item.modified, b, copy.path, copy.size, copy.modified));
    }
}
