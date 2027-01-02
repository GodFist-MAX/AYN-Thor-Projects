package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.EmptySource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.Callable;

/** What is from a locked place doesn't show, although its source is there all the time. */
public final class ReachTest {
    /** As a vault: it keeps its place in {@link Sources} while it is locked, and only calls to it fail. */
    private static final class Safe extends MemorySource {
        private final boolean hidden;
        boolean locked;
        int calls;

        Safe(String id, boolean hidden) {
            super(id);
            this.hidden = hidden;
        }

        @Override
        public Set<Can> can() {
            return hidden ? EnumSet.of(Can.WRITE, Can.PRIVATE) : EnumSet.of(Can.WRITE);
        }

        @Override
        public FileItem stat(String path, Stop stop) throws IOException {
            calls++;
            if (locked) throw new SourceException(SourceException.Kind.LOCKED, "It is locked.");
            return super.stat(path, stop);
        }
    }

    /** Stands in for the app. What it runs is what the user does when the question comes. */
    private static Reach.Asker asker(Runnable answer) {
        return new Reach.Asker() {
            @Override
            public <T> T ask(FileSource source, Callable<T> call, Stop stop) throws IOException {
                try {
                    return call.call();
                } catch (SourceException e) {
                    if (e.kind != SourceException.Kind.LOCKED) throw e;
                } catch (Exception e) {
                    throw new IOException(e);
                }
                answer.run();
                try {
                    return call.call();
                } catch (IOException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IOException(e);
                }
            }
        };
    }

    private final File drafts = new File(Check.folder(), "drafts");
    private final EditFileTest.TestKeys keys = new EditFileTest.TestKeys();

    private EditFile.Left unsaved(Safe in, String path) throws Exception {
        in.put(path, "abc".getBytes(StandardCharsets.UTF_8));
        EditFile f = EditFile.open(in, path, drafts, keys, null, null, null, Stop.NEVER);
        f.doc.replace(0, 0, "1", TextDoc.Kind.OTHER);
        f.close(true);
        Draft.settle();
        return EditFile.left(drafts, keys).get(0);
    }

    @Test
    public void aLockedPlaceIsThereButNotOpen() throws Exception {
        Safe safe = new Safe("safe-1", true);
        Sources.maker("safe", id -> safe);
        try {
            EditFile.Left l = unsaved(safe, "/Letters/draft.txt");
            Check.that(l.hidden, "the draft knows that its file is private");
            Check.same("/Letters/draft.txt", Reach.of(l, null, Stop.NEVER).path);
            safe.locked = true;
            Sources.release(Sources.hold("safe-1"));
            Check.fails(SourceException.Kind.LOCKED, () -> Reach.of(l, null, Stop.NEVER));
            Check.fails(SourceException.Kind.LOCKED, () -> Reach.of(l, asker(() -> { }), Stop.NEVER));
            Spot in = new Spot(new EmptySource("archive:" + new Spot(safe, "/a.zip").save(), new Spot(safe, "/a.zip")), "/b.txt");
            Check.fails(SourceException.Kind.LOCKED, () -> Reach.check(in, null, Stop.NEVER));
            Check.same(safe, Reach.of(l, asker(() -> safe.locked = false), Stop.NEVER).source);
            Reach.check(in, null, Stop.NEVER);
        } finally {
            Sources.maker("safe", null);
            Sources.drop("safe-1");
        }
        // Taken off the list. What the draft says about itself is all that is known then.
        EditFile.Left l = EditFile.left(drafts, keys).get(0);
        Check.same(null, Reach.of(l, asker(() -> { }), Stop.NEVER));
        Check.that(l.hidden, "still private");
    }

    /** The news that a file went into a vault come before the news where it lies there, and the app can end in between. */
    @Test
    public void aTextWhoseFileWentAwayIsLostUntilItsNewPlaceIsKnown() throws Exception {
        Safe disk = new Safe("disk-1", false), safe = new Safe("safe-1", true);
        Sources.maker("disk", id -> disk);
        Sources.maker("safe", id -> safe);
        try {
            EditFile.Left l = unsaved(disk, "/plan.txt");
            Check.that(!Reach.isLost(l, Stop.NEVER), "not private");
            l.hide();
            EditFile.Left hidden = EditFile.left(drafts, keys).get(0);
            Check.same(null, Reach.of(hidden, asker(() -> { }), Stop.NEVER));
            Check.that(Reach.isLost(hidden, Stop.NEVER), "lost");
            Check.that(Reach.isKnown(hidden.source), "the place that it left is still there");

            hidden.moved(new Spot(safe, "/plan.txt"));
            EditFile.Left there = EditFile.left(drafts, keys).get(0);
            Check.same(safe, Reach.of(there, null, Stop.NEVER).source);
            Check.that(!Reach.isLost(there, Stop.NEVER), "found");
            safe.locked = true;
            Check.that(!Reach.isLost(there, Stop.NEVER), "only locked");
            Sources.maker("safe", null);
            Sources.drop("safe-1");
            Check.that(Reach.isLost(there, Stop.NEVER), "its vault is gone");
            Check.that(!Reach.isKnown(there.source), "not in the list any more");
        } finally {
            for (String s : new String[] {"disk", "safe"}) {
                Sources.maker(s, null);
                Sources.drop(s + "-1");
            }
        }
    }

    @Test
    public void otherPlacesGetNoCall() throws Exception {
        Safe far = new Safe("far-1", false);
        Sources.maker("far", id -> far);
        try {
            EditFile.Left l = unsaved(far, "/notes.txt");
            Check.same(false, l.hidden);
            far.locked = true;
            far.calls = 0;
            Check.same("/notes.txt", Reach.of(l, null, Stop.NEVER).path);
            Check.same(0, far.calls);
        } finally {
            Sources.maker("far", null);
            Sources.drop("far-1");
        }
    }

    @Test
    public void aTextFromAnArchiveNeedsItsPassword() throws Exception {
        SourceException.Kind[] says = {SourceException.Kind.LOCKED};
        Spot zip = new Spot(new EmptySource("disk", null), "/a.zip");
        Spot in = new Spot(new EmptySource("archive:" + zip.save(), zip) {
            @Override
            public SeekableByteChannel open(String path, Stop stop) throws IOException {
                throw new SourceException(says[0], "");
            }
        }, "/b.txt");
        Check.fails(SourceException.Kind.LOCKED, () -> Reach.checkArchive(in, asker(() -> { }), Stop.NEVER));
        says[0] = SourceException.Kind.NOT_FOUND;
        Reach.checkArchive(in, asker(() -> { }), Stop.NEVER);
        Reach.checkArchive(zip, asker(() -> { }), Stop.NEVER);
    }
}
