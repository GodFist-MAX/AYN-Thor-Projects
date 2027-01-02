package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.RectF;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Work;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** The pictures in a document. They are read one after the other in the background, and the ones used last are kept. */
final class DocPictures implements Typeset.Pictures, Closeable {
    private static final long MOST_PIXELS = 24_000_000;

    /** A picture and the size that it has in the document. */
    private static final class Read {
        final Bitmap bitmap;
        final int width, height;

        Read(Bitmap bitmap, int width, int height) {
            this.bitmap = bitmap;
            this.width = width;
            this.height = height;
        }
    }

    private final Documents all;
    private final int most;
    private final Consumer<String> there;
    // These belong to the main thread.
    private final LinkedHashMap<String, Bitmap> have = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, int[]> sizes = new HashMap<>();
    private final Set<String> failed = new HashSet<>(), coming = new HashSet<>();
    private Collection<String> near = Collections.emptyList();
    // These are guarded by this.
    private final ArrayDeque<String> wanted = new ArrayDeque<>();
    private boolean closed;
    /** So many pixels wide and high at most. They get smaller if many of them are seen at once. */
    private volatile int side;

    /** It closes the document in the end. most: so many pixels wide and high at most. there: a picture came, or can't be read. */
    DocPictures(Documents all, int most, Consumer<String> there) {
        this.all = all;
        this.most = side = most;
        this.there = there;
        new Thread(this::run, "pictures").start();
    }

    private void run() {
        while (true) {
            String name;
            synchronized (this) {
                while (!closed && wanted.isEmpty()) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (closed) break;
                name = wanted.poll();
            }
            Read r = read(name);
            Work.main(() -> came(name, r));
        }
        try {
            all.close();
        } catch (IOException e) {
            // Nothing was written, so nothing is lost.
        }
    }

    private Read read(String name) {
        try {
            byte[] b = all.doc.pictures.get(name);
            if (b == null || b.length == 0) return null;
            if (Svg.is(new ByteArrayInputStream(b))) {
                Svg s = Svg.read(new ByteArrayInputStream(b), Stop.NEVER);
                float by = Math.min(2, side / (float) Math.max(s.width, s.height));
                return new Read(s.draw(new RectF(0, 0, s.width, s.height), by, Stop.NEVER), s.width, s.height);
            }
            return Photo.small(b, side, Read::new);
        } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
            return null;
        }
    }

    private void came(String name, Read r) {
        synchronized (this) {
            if (closed) return;
        }
        coming.remove(name);
        if (r == null) {
            failed.add(name);
        } else {
            sizes.put(name, new int[] {r.width, r.height});
            have.put(name, r.bitmap);
            long sum = 0;
            for (Bitmap b : have.values()) sum += pixels(b);
            for (Iterator<Map.Entry<String, Bitmap>> i = have.entrySet().iterator(); sum > MOST_PIXELS && i.hasNext(); ) {
                Map.Entry<String, Bitmap> e = i.next();
                if (e.getKey().equals(name) || near.contains(e.getKey())) continue;
                sum -= pixels(e.getValue());
                i.remove();
            }
        }
        there.accept(name);
    }

    private static long pixels(Bitmap b) {
        return (long) b.getWidth() * b.getHeight();
    }

    @Override
    public Bitmap get(String name) {
        Bitmap b = have.get(name);
        if (b == null) ask(name);
        return b;
    }

    private void ask(String name) {
        if (failed.contains(name) || !coming.add(name)) return;
        synchronized (this) {
            wanted.addFirst(name);
            notifyAll();
        }
    }

    /** These show now or soon. What was wanted before that and isn't any more is given up. */
    void want(Set<String> names) {
        near = names;
        side = (int) Math.min(most, Math.sqrt(MOST_PIXELS / (double) Math.max(1, names.size())));
        synchronized (this) {
            for (Iterator<String> i = wanted.iterator(); i.hasNext(); ) {
                String n = i.next();
                if (names.contains(n)) continue;
                i.remove();
                coming.remove(n);
            }
            for (String n : names) if (!have.containsKey(n) && !failed.contains(n) && coming.add(n)) wanted.addLast(n);
            notifyAll();
        }
    }

    @Override
    public int[] size(String name) {
        return sizes.get(name);
    }

    @Override
    public boolean failed(String name) {
        return failed.contains(name);
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
    }
}
