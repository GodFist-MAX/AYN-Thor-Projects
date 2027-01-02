package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deleted and replaced files. They stay on their own volume, so that deleting is only a new name: it takes no time
 * and no room. Everything that is known about them lies next to them, so the trash of an SD card still works in
 * another device and after the app was installed anew:
 *
 * <pre>
 * .thorfiles/trash/20270102T032455123Z-7/1/photo.jpg    the file, under its own name
 * .thorfiles/trash/20270102T032455123Z-7/1.from         the folder that it was in
 * </pre>
 */
public final class Trash {
    private static final String APP = ".thorfiles", BIN = "trash", FROM = ".from";
    private static final String MARK = "/" + APP + "/" + BIN;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'");

    private Trash() {
    }

    /** One deleted file or folder. */
    public static final class Item {
        public final String source;
        /** Where it lies now. */
        public final FileItem item;
        /** Where it was, or null if that isn't known any more. */
        public final String was;
        /** When it was deleted, or -1. */
        public final long deleted;

        Item(String source, FileItem item, String was, long deleted) {
            this.source = source;
            this.item = item;
            this.was = was;
            this.deleted = deleted;
        }
    }

    /** The trash folder of a volume. */
    public static String home(String volume) {
        return FilePath.join(FilePath.join(volume, APP), BIN);
    }

    /** Whether a path lies in a trash. */
    public static boolean holds(String path) {
        return path.contains(MARK + "/");
    }

    /** The job that brought the item at this path into the trash, or 0. */
    static long maker(String path) {
        int at = path.indexOf(MARK + "/");
        if (at < 0) return 0;
        String bundle = path.substring(at + MARK.length() + 1).split("/")[0];
        try {
            return Long.parseLong(bundle.substring(bundle.indexOf('-') + 1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Whether a path is a trash or a folder around it, which must not be deleted as a whole. */
    static boolean around(String path, String volume) {
        return FilePath.isIn(path, home(volume));
    }

    /** Everything in the trash of this volume. Folders that can't be read are left out. */
    public static List<Item> list(FileSource s, String volume, Stop stop) throws IOException {
        Halt halt = new Halt();
        Runnable end = halt::stop;
        stop.onStop(end);
        try {
            return list(s, volume, halt);
        } finally {
            stop.forget(end);
        }
    }

    static List<Item> list(FileSource s, String volume, Halt halt) throws IOException {
        List<Item> all = new ArrayList<>();
        try (Halt.Call call = halt.call()) {
            String home = home(volume);
            if (s.stat(home, call) == null) return all;
            for (FileItem bundle : Reach.children(s, home, halt)) {
                halt.rest();
                if (!bundle.folder) continue;
                long deleted = time(bundle.name);
                Map<String, String> was = new HashMap<>();
                List<FileItem> parts = Reach.children(s, bundle.path, halt);
                for (FileItem p : parts) {
                    if (!p.folder && p.name.endsWith(FROM)) {
                        was.put(p.name.substring(0, p.name.length() - FROM.length()), origin(s, p, volume, halt));
                    }
                }
                for (FileItem p : parts) {
                    if (!p.folder) continue;
                    String folder = was.get(p.name);
                    for (FileItem i : Reach.children(s, p.path, halt)) {
                        all.add(new Item(s.id(), i, folder == null ? null : FilePath.join(folder, i.name), deleted));
                    }
                }
            }
        }
        return all;
    }

    /** Reads where the items of a folder came from. An unreadable note costs only the way back, never the file. */
    private static String origin(FileSource s, FileItem note, String volume, Halt halt) {
        if (note.size > 1 << 16) return null;
        try (Halt.Call call = halt.call(); Reading in = new Reading(s, note.path, call)) {
            ByteBuffer b = ByteBuffer.allocate(1 << 16);
            while (b.hasRemaining() && in.read(b) >= 0) halt.rest();
            String path = new String(b.array(), 0, b.position(), StandardCharsets.UTF_8);
            if (!path.endsWith("\n")) return null;
            path = path.substring(0, path.length() - 1);
            // The note lies on a card that anybody can write to. clean() refuses a path that leads out of the volume.
            return path.isEmpty() ? volume : FilePath.clean(volume + "/" + path);
        } catch (IOException e) {
            return null;
        }
    }

    static long time(String bundle) {
        int dash = bundle.indexOf('-');
        if (dash < 0) return -1;
        try {
            return LocalDateTime.parse(bundle.substring(0, dash), TIME).toInstant(ZoneOffset.UTC).toEpochMilli();
        } catch (DateTimeException e) {
            return -1;
        }
    }

    /** After items left the trash: removes what was only there to hold them. "folder" is where such an item lay. */
    static void tidy(FileSource s, String folder, Halt halt) throws IOException {
        if (!holds(folder) || !empty(s, folder, halt)) return;
        Reach.delete(s, folder, halt);
        if (Reach.stat(s, folder + FROM, halt) != null) Reach.delete(s, folder + FROM, halt);
        String bundle = FilePath.parent(folder);
        if (holds(bundle) && empty(s, bundle, halt)) Reach.delete(s, bundle, halt);
    }

    /** Removes what a job prepared for items that it then didn't bring: empty folders, and notes that belong to none. */
    static void sweep(FileSource s, String volume, long job, Halt halt) throws IOException {
        String home = home(volume);
        if (Reach.stat(s, home, halt) == null) return;
        for (FileItem bundle : Reach.children(s, home, halt)) {
            if (!bundle.folder || !bundle.name.endsWith("-" + job)) continue;
            List<FileItem> files = Reach.all(s, bundle.path, halt);
            Set<String> used = new HashSet<>();
            for (FileItem i : files) {
                if (i.folder && (!empty(s, i.path, halt) || !deleted(s, i.path, halt))) used.add(i.name + FROM);
            }
            for (FileItem i : files) if (!i.folder && !used.contains(i.name)) Reach.delete(s, i.path, halt);
            if (used.isEmpty()) deleted(s, bundle.path, halt);
        }
    }

    /** Deletes a folder that looks empty. Where a server hides files, it stays: an old file may lie in it that no list shows. */
    private static boolean deleted(FileSource s, String folder, Halt halt) throws IOException {
        try {
            Reach.delete(s, folder, halt);
            return true;
        } catch (SourceException e) {
            if (e.kind != SourceException.Kind.UNSUPPORTED && e.kind != SourceException.Kind.EXISTS) throw e;
            return false;
        }
    }

    /** Only an empty folder is ever deleted. Some servers would delete a full one with everything in it. */
    static boolean empty(FileSource s, String folder, Halt halt) throws IOException {
        boolean[] any = {false};
        try (Halt.Call call = halt.call()) {
            if (s.stat(folder, call) == null) return false;
            s.list(folder, i -> any[0] = true, call);
        }
        halt.rest();
        return !any[0];
    }

    static void ensure(FileSource s, String folder, Halt halt) throws IOException {
        FileItem there = Reach.stat(s, folder, halt);
        if (there != null) {
            if (there.folder) return;
            throw new SourceException(SourceException.Kind.EXISTS, "A file called " + there.name + " is in the way of the trash.");
        }
        String parent = FilePath.parent(folder);
        if (parent != null) ensure(s, parent, halt);
        try {
            Reach.makeFolder(s, folder, halt);
        } catch (SourceException e) {
            if (e.kind != SourceException.Kind.EXISTS) throw e;
        }
    }

    /** What one job puts into the trash of one volume. */
    static final class Bundle {
        private final FileSource s;
        private final String volume, path;
        private final Halt halt;
        private final Map<String, String> folders = new HashMap<>();
        private int count;

        Bundle(FileSource s, String volume, long job, Halt halt) {
            this.s = s;
            this.volume = volume;
            this.halt = halt;
            path = FilePath.join(home(volume), TIME.format(LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC)) + "-" + job);
        }

        /** Where to move this item. Makes the folder for it, and the note with the place that it came from. */
        synchronized String place(String item) throws IOException {
            String from = FilePath.parent(item), name = FilePath.name(item);
            String folder = folders.get(from);
            while (true) {
                if (folder == null) {
                    folder = open(from);
                    folders.put(from, folder);
                }
                String to = FilePath.join(folder, name);
                if (Reach.stat(s, to, halt) == null) return to;
                folder = null;
            }
        }

        /** Something came back out of this folder, which then may not be there any more. */
        synchronized void forget(String folder) {
            folders.values().remove(folder);
        }

        private String open(String from) throws IOException {
            ensure(s, path, halt);
            // After an interruption the same job begins to count anew, and with a fast clock in the same folder.
            String folder;
            do folder = FilePath.join(path, String.valueOf(++count));
            while (Reach.stat(s, folder, halt) != null);
            ByteArrayOutputStream note = new ByteArrayOutputStream();
            String inVolume = volume.equals("/") ? from.substring(1) : from.equals(volume) ? "" : from.substring(volume.length() + 1);
            note.write((inVolume + "\n").getBytes(StandardCharsets.UTF_8));
            try (Halt.Call call = halt.call(); FileSink out = s.write(folder + FROM, note.size(), true, call)) {
                note.writeTo(out);
                out.commit();
            }
            Reach.makeFolder(s, folder, halt);
            return folder;
        }
    }
}
