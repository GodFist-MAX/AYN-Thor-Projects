package dev.thorfiles.rules;

import dev.thorfiles.app.Jobs;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.rules.Run.Entry;
import dev.thorfiles.rules.Run.Entry.State;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.util.Collections;

/**
 * Puts the new copy of a file in the place of the rule's copy from before, which goes into the trash. The new one has arrived
 * beside it by then. So there is a whole copy at every moment, and each step can be the last one before a break.
 */
final class Exchange {
    /** The queue says how far it is with one file, and here nobody asks. */
    private static final Jobs.Progress QUIET = new Jobs.Progress() {
        @Override
        public void total(long bytes, long files) {
        }

        @Override
        public void done(long bytes, long files) {
        }

        @Override
        public void now(String what) {
        }
    };

    private final Jobs jobs;
    private final Copies copies;
    private final long now;

    Exchange(Jobs jobs, Copies copies, long now) {
        this.jobs = jobs;
        this.copies = copies;
        this.now = now;
    }

    private Jobs.Done one(Spot from, FileItem item, Spot to, Stop stop) throws StoppedException {
        return jobs.quietly(Collections.singletonList(new Jobs.Step(from, item, to)), true, false, QUIET, stop).get(0);
    }

    /** Does what is left to do for a copy that {@link Entry#waits}. It can also have stopped in the middle of this before. */
    void end(Entry e, Spot original, Spot beside, Spot place, Stop stop) throws IOException {
        FileSource to = place.source;
        FileItem fresh = to.stat(beside.path, stop), old = to.stat(place.path, stop);
        if (fresh == null) {
            arrived(e, old);
            return;
        }
        if (old != null && !makesRoom(e, original, place, old, stop)) {
            takeAway(e, original, beside, fresh, stop);
            return;
        }
        Jobs.Done d = one(beside, fresh, place, stop);
        e.why = d.why == null ? "" : d.why;
        if (d.at == null) {
            // Otherwise it keeps the other name.
            if (to.stat(beside.path, stop) == null) arrived(e, to.stat(place.path, stop));
            return;
        }
        e.to = e.instead = d.at.save();
        FileItem there = to.stat(d.at.path, stop);
        if (there != null) e.modified = there.modified;
    }

    /** It isn't beside its place any more. So it is there, and nobody could say so, or somebody has deleted it. */
    private static void arrived(Entry e, FileItem there) {
        if (there == null || !Planner.same(there, e.size, e.modified)) return;
        e.to = e.instead;
        e.why = "";
    }

    private boolean makesRoom(Entry e, Spot original, Spot place, FileItem old, Stop stop) throws IOException {
        String to = place.source.id();
        if (!copies.made(original.source.id(), original.path, to, place.path) || !copies.isUnchanged(to, place.path, old)) {
            e.why = "Somebody has changed the copy from before, so that one stays.";
            return false;
        }
        Jobs.Done d = one(place, old, null, stop);
        if (d.trashed != null) e.trashed = d.trashed;
        FileItem there = place.source.stat(place.path, stop);
        if (there == null) return true;
        boolean refused = Planner.same(there, old.size, old.modified);
        if (refused) copies.refused(to, now);
        e.why = refused ? "The copy from before couldn't make room. " + (d.why == null ? "" : d.why) : "Something else has its name now.";
        return false;
    }

    /** The old copy stays, so the new one goes again. If that doesn't work, both are there. */
    private void takeAway(Entry e, Spot original, Spot beside, FileItem fresh, Stop stop) throws IOException {
        FileSource to = beside.source;
        String why = e.why;
        one(beside, fresh, null, stop);
        FileItem still = to.stat(beside.path, stop);
        // Without a trash it is deleted for good. That is only right while the original has every byte of it.
        if (still != null && equal(original, beside, stop)) {
            to.delete(beside.path, stop);
            Events.changed(to.id(), FilePath.parent(beside.path));
            still = null;
        }
        e.why = why;
        if (still != null) return;
        e.state = State.STAYED;
        e.to = e.instead;
    }

    /** Whether the same bytes are in both files. */
    static boolean equal(Spot a, Spot b, Stop stop) throws IOException {
        if (a.source.stat(a.path, stop) == null) return false;
        byte[] x = new byte[64 * 1024], y = new byte[x.length];
        try (InputStream one = Channels.newInputStream(a.source.open(a.path, stop)); InputStream other = Channels.newInputStream(b.source.open(b.path, stop))) {
            while (true) {
                stop.check();
                int n = fill(one, x), m = fill(other, y);
                if (n != m) return false;
                for (int i = 0; i < n; i++) if (x[i] != y[i]) return false;
                if (n < x.length) return true;
            }
        }
    }

    private static int fill(InputStream in, byte[] to) throws IOException {
        int n = 0;
        for (int got; n < to.length && (got = in.read(to, n, to.length - n)) > 0; ) n += got;
        return n;
    }
}
