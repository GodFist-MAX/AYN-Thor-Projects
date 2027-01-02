package dev.thorfiles.view;

import android.graphics.Bitmap;

import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Draws pages of a PDF file in the background, what shows now first, and keeps them for a while. */
final class PdfPages implements Closeable {
    /** A page that is stretched to width × height, and the part of it that is needed. */
    static final class Piece {
        final int page, width, height, left, top, w, h;

        Piece(int page, int width, int height, int left, int top, int w, int h) {
            this.page = page;
            this.width = width;
            this.height = height;
            this.left = left;
            this.top = top;
            this.w = w;
            this.h = h;
        }

        /** All of the page. */
        Piece(int page, int width, int height) {
            this(page, width, height, 0, 0, width, height);
        }

        long pixels() {
            return (long) w * h;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Piece)) return false;
            Piece p = (Piece) o;
            return page == p.page && width == p.width && height == p.height && left == p.left && top == p.top && w == p.w && h == p.h;
        }

        @Override
        public int hashCode() {
            return Objects.hash(page, width, height, left, top, w, h);
        }
    }

    private static final long MOST_PIXELS = 40_000_000, MOST_SMALL = 6_000_000;

    private final Pdf pdf;
    private final Runnable drawn;
    // These belong to the main thread.
    private final LinkedHashMap<Piece, Bitmap> have = new LinkedHashMap<>(16, 0.75f, true), small = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Piece, Runnable> asked = new HashMap<>();
    private final Set<Piece> failed = new HashSet<>();
    private List<Piece> wanted = Collections.emptyList();
    // These are guarded by this.
    private final ArrayDeque<Piece> first = new ArrayDeque<>(), later = new ArrayDeque<>();
    private boolean closed;

    /** drawn: a new piece is there, on the main thread. */
    PdfPages(Pdf pdf, Runnable drawn) {
        this.pdf = pdf;
        this.drawn = drawn;
        new Thread(this::run, "pages").start();
    }

    private void run() {
        while (true) {
            Piece p;
            synchronized (this) {
                while (!closed && first.isEmpty() && later.isEmpty()) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (closed) return;
                p = first.isEmpty() ? later.pop() : first.poll();
            }
            Bitmap b = null;
            try {
                b = pdf.draw(p.page, p.width, p.height, p.left, p.top, p.w, p.h);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                // The page stays empty.
            }
            Bitmap got = b;
            Work.main(() -> there(p, got));
        }
    }

    private void there(Piece p, Bitmap b) {
        synchronized (this) {
            if (closed) return;
        }
        Runnable then = asked.remove(p);
        if (b == null) {
            failed.add(p);
        } else if (then != null) {
            small.put(p, b);
            trim(small, MOST_SMALL, Collections.emptyList());
        } else {
            have.put(p, b);
            trim(have, MOST_PIXELS, wanted);
        }
        if (then != null) then.run();
        else drawn.run();
    }

    private static void trim(LinkedHashMap<Piece, Bitmap> all, long most, List<Piece> keep) {
        long sum = 0;
        for (Piece p : all.keySet()) sum += p.pixels();
        for (Iterator<Piece> i = all.keySet().iterator(); sum > most && i.hasNext(); ) {
            Piece p = i.next();
            if (keep.contains(p)) continue;
            sum -= p.pixels();
            i.remove();
        }
    }

    /** What shows now and what may come next, the most urgent first. What was asked for before that doesn't count any more. */
    void want(List<Piece> all) {
        if (all.equals(wanted)) return;
        wanted = new ArrayList<>(all);
        synchronized (this) {
            first.clear();
            for (Piece p : all) if (!have.containsKey(p) && !failed.contains(p)) first.add(p);
            notifyAll();
        }
    }

    /** Null if it isn't there yet. */
    Bitmap get(Piece p) {
        return have.get(p);
    }

    boolean failed(Piece p) {
        return failed.contains(p);
    }

    /** A small one for a list. Null if it isn't there yet; then there runs as soon as it is. */
    Bitmap small(Piece p, Runnable there) {
        Bitmap b = small.get(p);
        if (b != null || failed.contains(p) || asked.put(p, there) != null) return b;
        synchronized (this) {
            later.push(p);
            if (later.size() > 40) asked.remove(later.removeLast());
            notifyAll();
        }
        return null;
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
        pdf.close();
    }
}
