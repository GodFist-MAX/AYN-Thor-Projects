package dev.thorfiles.ops;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Since when things are in the trash. The dates in there come from the device's clock, which somebody can set ahead for a
 * game, and which begins years ago after an empty battery. So the days count from the first look that had the time from the
 * network.
 */
public final class TrashAge {
    /** What is on a card that was away for so long counts anew. */
    private static final long LONGEST = 366 * 24 * 3_600_000L;

    private final File file;

    public TrashAge(File folder) {
        file = new File(folder, "trash");
    }

    /** What has been in the trash of this place for at least so long. "all" is everything in there, and "now" comes from the network. */
    public synchronized List<Trash.Item> over(String source, List<Trash.Item> all, long now, long age) {
        Map<String, Map<String, Long>> seen = read();
        Map<String, Long> before = seen.getOrDefault(source, Collections.emptyMap()), after = new HashMap<>();
        List<Trash.Item> over = new ArrayList<>();
        for (Trash.Item i : all) {
            long since = Math.min(now, before.getOrDefault(i.item.path, now));
            after.put(i.item.path, since);
            if (now - since >= age) over.add(i);
        }
        if (after.equals(before)) return over;
        seen.put(source, after);
        seen.values().removeIf(m -> m.isEmpty() || Collections.max(m.values()) < now - LONGEST);
        try {
            SmallFile.write(file, out -> {
                out.writeInt(seen.size());
                for (Map.Entry<String, Map<String, Long>> s : seen.entrySet()) {
                    out.writeUTF(s.getKey());
                    out.writeInt(s.getValue().size());
                    for (Map.Entry<String, Long> i : s.getValue().entrySet()) {
                        out.writeUTF(i.getKey());
                        out.writeLong(i.getValue());
                    }
                }
            });
        } catch (IOException e) {
            // What is new counts from a later look then.
        }
        return over;
    }

    /** By the source and the path. If it can't be read, everything counts anew. */
    private Map<String, Map<String, Long>> read() {
        Map<String, Map<String, Long>> seen = new HashMap<>();
        if (!file.exists()) return seen;
        try (DataInputStream in = SmallFile.read(file)) {
            for (int sources = in.readInt(); sources > 0; sources--) {
                Map<String, Long> items = new HashMap<>();
                String source = in.readUTF();
                for (int n = in.readInt(); n > 0; n--) items.put(in.readUTF(), in.readLong());
                seen.put(source, items);
            }
            return seen;
        } catch (IOException e) {
            return new HashMap<>();
        }
    }
}
