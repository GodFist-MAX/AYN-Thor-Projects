package dev.thorfiles.view;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Work;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** The picture that shows and the ones beside it, read one after the other in the background. */
final class Photos {
    private final FileSource source;
    private final Consumer<Photo> there;
    private final Map<String, Photo> ready = new HashMap<>();
    private List<FileItem> wanted = Collections.emptyList();
    private int w, h;
    private StopSwitch reading;
    /** The one that is being read, and the one that shows. */
    private String now, shown;

    /** there: one more was read, or can't be. */
    Photos(FileSource source, Consumer<Photo> there) {
        this.source = source;
        this.there = there;
    }

    private static String key(FileItem f) {
        return f.path + "\n" + f.size + "\n" + f.modified;
    }

    /** Null while it isn't read yet. */
    Photo get(FileItem f) {
        return ready.get(key(f));
    }

    /** The ones to keep, the most important first, for a display of this size. The others go away. */
    void want(List<FileItem> files, int w, int h) {
        wanted = files;
        this.w = w;
        this.h = h;
        Set<String> keys = new HashSet<>();
        for (FileItem f : files) keys.add(key(f));
        String front = files.isEmpty() ? null : key(files.get(0));
        // Nobody was asked for its password while it was only the next one.
        if (front != null && !front.equals(shown) && ready.containsKey(front) && ready.get(front).locked) ready.remove(front);
        shown = front;
        ready.entrySet().removeIf(e -> {
            if (keys.contains(e.getKey())) return false;
            e.getValue().close();
            return true;
        });
        boolean first = front != null && !ready.containsKey(front) && !front.equals(now);
        if (reading != null && (first || !keys.contains(now))) stop();
        next();
    }

    private void stop() {
        reading.stop();
        reading = null;
        now = null;
    }

    private void next() {
        if (reading != null) return;
        for (FileItem f : wanted) {
            if (ready.containsKey(key(f))) continue;
            read(f);
            return;
        }
    }

    private void read(FileItem f) {
        now = key(f);
        int w = this.w, h = this.h;
        boolean ask = now.equals(shown);
        reading = Work.run(stop -> {
            Spot held = new Spot(source, f.path).hold();
            try {
                if (ask) FileScreen.unlock(held, stop);
                return Photo.read(held, f, w, h, stop);
            } finally {
                held.release();
            }
        }, this::done, e -> done(Photo.failed(f, e)));
    }

    private void done(Photo p) {
        ready.put(now, p);
        reading = null;
        now = null;
        there.accept(p);
        next();
    }

    void close() {
        if (reading != null) stop();
        for (Photo p : ready.values()) p.close();
        ready.clear();
        wanted = Collections.emptyList();
    }
}
