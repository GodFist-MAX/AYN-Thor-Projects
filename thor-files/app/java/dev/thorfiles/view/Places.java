package dev.thorfiles.view;

import dev.thorfiles.fs.Spot;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Where the user stopped in a film, a song or a book, so that it goes on there. Any thread may use it. */
public final class Places {
    /** A place in a file. What the numbers mean is up to the viewer: milliseconds, a page, a paragraph. */
    public static final class Place {
        public final long at, of;
        /** When it was kept, in milliseconds since 1970. */
        public final long time;
        /** What the user picked for this file, such as the subtitles. */
        public final Map<String, String> with;

        public Place(long at, long of, long time, Map<String, String> with) {
            this.at = at;
            this.of = of;
            this.time = time;
            this.with = with == null ? new HashMap<>() : new HashMap<>(with);
        }
    }

    /** A place and the file that it belongs to. With another size it is another file. */
    private static final class Entry {
        final long size;
        final Place place;

        Entry(long size, Place place) {
            this.size = size;
            this.place = place;
        }
    }

    private static final int MOST = 1000, LONGEST = 1 << 16, VERSION = 3, MAGIC = 0x504C4143;

    private final File file;
    /** By what {@link Spot#save} says. The one that was used last stands at the end. */
    private final Map<String, Entry> all = new LinkedHashMap<>();
    /** The same for what lies in a private place. It is gone when that is locked, or when the app ends. */
    private final Map<String, Entry> here = new HashMap<>();
    /** Locked ones. What was open there says its last place just after that. */
    private final Set<String> shut = new HashSet<>();
    private long changes, written;
    private final Object writing = new Object();

    /** Reads what is there. A file that can't be read counts as empty. */
    public Places(File file) {
        this.file = file;
        if (!file.exists()) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) return;
            int n = in.readInt();
            for (int i = 0; i < n && i < MOST; i++) {
                String key = text(in);
                long size = in.readLong(), at = in.readLong(), of = in.readLong(), time = in.readLong();
                Map<String, String> with = new HashMap<>();
                for (int k = in.readUnsignedByte(); k > 0; k--) with.put(in.readUTF(), in.readUTF());
                all.put(key, new Entry(size, new Place(at, of, time, with)));
            }
        } catch (IOException e) {
            // What was read so far is good: the file is only ever replaced as a whole.
        }
    }

    /** A path in an archive in an archive can be longer than what writeUTF takes. */
    private static String text(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > LONGEST) throw new EOFException();
        byte[] b = new byte[n];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    /** Whether this is the file, or something in the folder, or in an archive that lies there. saved: see {@link Spot#save}. */
    public static boolean isAt(String saved, String source, String path) {
        return !Spot.moved(saved, source, path, source, path + "?").equals(saved);
    }

    /** Null if nothing is known about the file. */
    public synchronized Place get(Spot spot, long size) {
        for (Spot s = spot; s != null; s = s.source.inside()) shut.remove(s.source.id());
        String k = spot.save();
        Entry e = here.containsKey(k) ? here.get(k) : all.get(k);
        return e == null || e.size != size ? null : e.place;
    }

    /** Takes note of a place; null forgets it. {@link #write} keeps it for good. */
    public synchronized void put(Spot spot, long size, Place place) {
        String k = spot.save();
        if (k.length() > LONGEST / 3) return;
        if (spot.isPrivate()) {
            for (Spot s = spot; s != null; s = s.source.inside()) if (shut.contains(s.source.id())) return;
            if (place == null) here.remove(k);
            else here.put(k, new Entry(size, place));
            return;
        }
        if (all.remove(k) == null && place == null) return;
        if (place != null) all.put(k, new Entry(size, place));
        while (all.size() > MOST) all.remove(all.keySet().iterator().next());
        changes++;
    }

    /** Forgets a file, or everything in a folder. */
    public synchronized void forget(String source, String path) {
        if (all.keySet().removeIf(k -> isAt(k, source, path))) changes++;
        here.keySet().removeIf(k -> isAt(k, source, path));
    }

    /** A file or a folder has another path now. hidden: it lies in a private place there. */
    public synchronized void moved(String source, String from, String toSource, String to, boolean hidden) {
        Map<String, Entry> there = new LinkedHashMap<>();
        for (Map<String, Entry> m : Arrays.asList(all, here)) {
            for (String k : new ArrayList<>(m.keySet())) {
                String now = Spot.moved(k, source, from, toSource, to);
                if (!now.equals(k)) there.put(now, m.remove(k));
            }
        }
        if (there.isEmpty()) return;
        (hidden ? here : all).putAll(there);
        changes++;
    }

    /** Forgets what is only known until the source is locked. */
    public synchronized void locked(String source) {
        here.keySet().removeIf(k -> isAt(k, source, "/"));
        shut.add(source);
    }

    public synchronized void clear() {
        all.clear();
        here.clear();
        changes++;
    }

    /** Writes everything to the storage if something changed. Blocks. */
    public void write() throws IOException {
        synchronized (writing) {
            Map<String, Entry> now;
            long state;
            synchronized (this) {
                if (changes == written) return;
                now = new LinkedHashMap<>(all);
                state = changes;
            }
            File part = new File(file.getPath() + ".part");
            try (FileOutputStream f = new FileOutputStream(part); DataOutputStream out = new DataOutputStream(new BufferedOutputStream(f))) {
                out.writeInt(MAGIC);
                out.writeInt(VERSION);
                out.writeInt(now.size());
                for (Map.Entry<String, Entry> e : now.entrySet()) {
                    Place p = e.getValue().place;
                    byte[] key = e.getKey().getBytes(StandardCharsets.UTF_8);
                    out.writeInt(key.length);
                    out.write(key);
                    out.writeLong(e.getValue().size);
                    out.writeLong(p.at);
                    out.writeLong(p.of);
                    out.writeLong(p.time);
                    int n = Math.min(255, p.with.size());
                    out.writeByte(n);
                    for (Map.Entry<String, String> w : p.with.entrySet()) {
                        if (n-- == 0) break;
                        out.writeUTF(w.getKey());
                        out.writeUTF(w.getValue().length() > 2000 ? "" : w.getValue());
                    }
                }
                out.flush();
                f.getFD().sync();
            }
            if (!part.renameTo(file)) throw new IOException("can't replace " + file.getName());
            synchronized (this) {
                written = state;
            }
        }
    }

    // ---------- films and songs ----------

    /** Shorter films start at the beginning again. */
    public static final long LONG_MS = 5 * 60_000;
    private static final long START_MS = 15_000, END_MS = 60_000, BACK_MS = 3_000;

    /** Whether a film of this length goes on where it stopped. Songs do only if they are as long as a book or a show. */
    public static boolean goesOn(long length, boolean sound) {
        return length >= (sound ? 20 * 60_000 : LONG_MS);
    }

    /** What to keep for a film that stands at this time; null if it starts at the beginning next time. */
    public static Place film(long at, long length, Map<String, String> with, long now) {
        boolean seen = at > length - Math.max(END_MS / 4, Math.min(END_MS * 5, length / 20));
        if (at < START_MS || seen) return with == null || with.isEmpty() ? null : new Place(0, length, now, with);
        return new Place(at, length, now, with);
    }

    /** Where to go on: a little before, so that one finds back into it. 0 if it starts at the beginning. */
    public static long start(Place p, long length) {
        if (p == null || p.at < START_MS || p.at >= length) return 0;
        return Math.max(0, p.at - BACK_MS);
    }
}
