package dev.thorfiles.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import android.util.LruCache;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The small pictures of files. A {@link ThumbMaker} makes them, and they are kept in memory and in the app's cache. Those
 * of private places stay in memory and go away when the place is locked. For a list: ask in bind, and bind the row again
 * when told. Only for the main thread.
 */
public final class Thumbs {
    private static final int SMALL = 128, LARGE = 384, WORKERS = 3, QUEUE = 80;
    private static final long CACHE = 250_000_000, DAY = 24 * 60 * 60 * 1000L;
    private static final String PREFS = "panes", SHOW = "thumbs", FAR = "thumbs-far";

    private static final LruCache<String, Bitmap> MEMORY = new LruCache<String, Bitmap>((int) Math.min(Runtime.getRuntime().maxMemory() / 8, 64_000_000)) {
        @Override
        protected int sizeOf(String key, Bitmap b) {
            return b.getAllocationByteCount();
        }
    };
    /** Files without a picture, so that nobody tries again and again. */
    private static final Set<String> NONE = ConcurrentHashMap.newKeySet();
    /** The newest ones come first, because they are what the user looks at now. */
    private static final Deque<Job> JOBS = new ArrayDeque<>();
    private static final Map<String, Job> WAITING = new HashMap<>();
    private static int working, written;

    private static final class Job {
        final String key;
        final FileSource source;
        final FileItem file;
        final int size;
        final ThumbMaker maker;
        final boolean secret;
        final List<Runnable> then = new ArrayList<>();
        final StopSwitch stop = new StopSwitch();

        Job(String key, FileSource source, FileItem file, int size, ThumbMaker maker) {
            this.key = key;
            this.source = source;
            this.file = file;
            this.size = size;
            this.maker = maker;
            secret = new Spot(source, file.path).isPrivate();
        }
    }

    private Thumbs() {
    }

    static void start() {
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> drop(source));
            }

            @Override
            public void forget(String source, String path) {
                Work.main(() -> drop(source));
                Work.run(() -> delete(new File(folder(source), path(path))));
            }
        });
        Work.later(30_000, () -> Work.run(Thumbs::tidy));
    }

    /** Whether this file may have one: the user wants them, a part can make it, and looking at it costs nothing. */
    public static boolean fits(FileSource source, FileItem file) {
        if (file.folder || file.link || file.size == 0 || !Prefs.of(PREFS).is(SHOW, true)) return false;
        if (source.can().contains(Can.FAR) && !Prefs.of(PREFS).is(FAR, false)) return false;
        return Registry.get().thumbMaker(file) != null;
    }

    /**
     * The picture, for an edge of about this many pixels, if it is in memory. Otherwise null, and then runs once it is
     * there. If many others come after it, it is given up without a word; a list asks again when the row shows again.
     */
    public static Bitmap get(FileSource source, FileItem file, int pixels, Runnable then) {
        if (!fits(source, file)) return null;
        int size = pixels <= SMALL ? SMALL : LARGE;
        String key = source.id() + "\n" + file.path + "\n" + file.size + "\n" + file.modified + "\n" + size;
        Bitmap b = MEMORY.get(key);
        if (b != null || NONE.contains(key)) return b;
        Job j = WAITING.get(key);
        if (j == null) {
            j = new Job(key, source, file, size, Registry.get().thumbMaker(file));
            WAITING.put(key, j);
        } else {
            JOBS.remove(j);
        }
        j.then.add(then);
        if (!j.stop.stopped()) JOBS.addFirst(j);
        while (JOBS.size() > QUEUE) WAITING.remove(JOBS.removeLast().key);
        next();
        // A smaller one is better than none until then.
        return size == LARGE ? MEMORY.get(key.substring(0, key.lastIndexOf('\n') + 1) + SMALL) : null;
    }

    private static void next() {
        if (working >= WORKERS || JOBS.isEmpty()) return;
        Job j = JOBS.removeFirst();
        working++;
        Work.run(stop -> make(j), b -> {
            working--;
            WAITING.remove(j.key);
            if (!j.stop.stopped()) {
                if (b == null) {
                    NONE.add(j.key);
                } else {
                    MEMORY.put(j.key, b);
                    for (Runnable r : j.then) r.run();
                }
            }
            next();
        }, e -> {
            working--;
            WAITING.remove(j.key);
            // A missing card or a closed vault may be back in a moment. A broken picture stays broken.
            if (!(e instanceof StoppedException) && !j.source.can().contains(Can.FAR)) NONE.add(j.key);
            next();
        });
    }

    private static Bitmap make(Job j) throws IOException {
        File kept = j.secret ? null : new File(folder(j.source.id()), path(j.file.path) + "-" + j.size + "-" + hash(j.file.size + " " + j.file.modified));
        if (kept != null && kept.isFile()) {
            Bitmap b = BitmapFactory.decodeFile(kept.getPath());
            if (b != null) {
                long now = System.currentTimeMillis();
                if (now - kept.lastModified() > DAY) kept.setLastModified(now);
                return b;
            }
        }
        FileSource s = Sources.hold(j.source);
        Bitmap b;
        try {
            b = j.maker.make(s, j.file, j.size, j.stop);
        } finally {
            Sources.release(s);
        }
        if (b != null && Math.max(b.getWidth(), b.getHeight()) > j.size * 2) {
            double f = j.size / (double) Math.max(b.getWidth(), b.getHeight());
            b = Bitmap.createScaledBitmap(b, Math.max(1, (int) (b.getWidth() * f)), Math.max(1, (int) (b.getHeight() * f)), true);
        }
        if (b != null && kept != null) keep(b, kept);
        return b;
    }

    private static void keep(Bitmap b, File to) {
        File part = new File(to.getPath() + ".part");
        to.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(part)) {
            if (!b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 82, out)) return;
        } catch (IOException e) {
            part.delete();
            return;
        }
        part.renameTo(to);
        if (++written % 500 == 0) tidy();
    }

    // The cache. Its folders have the same tree as the files, with hashes for the names, so that one branch can be deleted.

    private static File all() {
        return new File(Deck.context().getCacheDir(), "thumbs");
    }

    private static File folder(String source) {
        return new File(all(), hash(source));
    }

    private static String path(String path) {
        StringBuilder s = new StringBuilder();
        for (String name : path.split("/")) if (!name.isEmpty()) s.append(s.length() == 0 ? "" : "/").append(hash(name));
        return s.toString();
    }

    private static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder h = new StringBuilder();
            for (int i = 0; i < 7; i++) h.append(String.format("%02x", d[i]));
            return h.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void drop(String source) {
        String start = source + "\n";
        for (String k : MEMORY.snapshot().keySet()) if (k.startsWith(start) || k.contains(source)) MEMORY.remove(k);
        NONE.removeIf(k -> k.startsWith(start) || k.contains(source));
        for (Job j : new ArrayList<>(WAITING.values())) {
            if (!j.key.contains(source)) continue;
            j.stop.stop();
            JOBS.remove(j);
            WAITING.remove(j.key);
        }
    }

    /** A file's pictures, or all of a folder's. */
    private static void delete(File branch) {
        File[] own = branch.getParentFile() == null ? null : branch.getParentFile().listFiles((d, n) -> n.startsWith(branch.getName() + "-"));
        if (own != null) for (File f : own) f.delete();
        if (branch.isDirectory()) walk(branch, 0);
    }

    /** How much they take now. Not on the main thread. */
    public static long used() {
        long[] sum = new long[1];
        each(all(), (f, a) -> sum[0] += a.size());
        return sum[0];
    }

    /** Deletes all of them. Not on the main thread. */
    public static void clear() {
        walk(all(), 0);
        Work.main(() -> {
            MEMORY.evictAll();
            NONE.clear();
        });
    }

    private static void tidy() {
        if (used() > CACHE) walk(all(), CACHE * 3 / 4);
    }

    private interface Each {
        void file(Path f, BasicFileAttributes a);
    }

    private static void each(File in, Each what) {
        if (!in.isDirectory()) return;
        try {
            Files.walkFileTree(in.toPath(), new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                    what.file(f, a);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path f, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            Log.w("FileDeck", "The cache of small pictures can't be read", e);
        }
    }

    /** Deletes the ones that nobody has looked at for the longest time, until no more than this much is left. */
    private static void walk(File in, long left) {
        Map<Path, BasicFileAttributes> files = new HashMap<>();
        each(in, files::put);
        List<Path> oldest = new ArrayList<>(files.keySet());
        oldest.sort(Comparator.comparing(f -> files.get(f).lastModifiedTime()));
        long sum = 0;
        for (BasicFileAttributes a : files.values()) sum += a.size();
        for (Path f : oldest) {
            if (sum <= left && left > 0) return;
            sum -= files.get(f).size();
            f.toFile().delete();
        }
    }
}
