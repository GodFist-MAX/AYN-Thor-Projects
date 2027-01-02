package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class SourcesTest {
    private static final AtomicInteger NEXT = new AtomicInteger();

    /** Stands for an open archive: it can't be read any more once it is closed. */
    private static class Archive extends EmptySource {
        private final FileSource parent;
        private final AtomicInteger closed = new AtomicInteger();

        Archive(String id, FileSource parent) {
            super(id, new Spot(parent, "/a.zip"));
            this.parent = parent;
        }

        void read() {
            Check.that(closed.get() == 0, id() + " was closed while someone worked with it");
        }

        @Override
        public void close() {
            closed.incrementAndGet();
            if (parent instanceof Archive) Sources.release(parent);
        }
    }

    private final String kind = "test" + NEXT.incrementAndGet();
    private final FileSource device = new DeviceSource(kind + "x", "Device", Check.folder(), null);

    @Test
    public void theLastHolderCloses() throws IOException {
        Sources.maker(kind, id -> new Archive(id, device));
        Archive tab = (Archive) Sources.hold(kind + "-a");
        Archive copy = (Archive) Sources.hold(tab);
        Check.that(tab == copy, "both work with the same source");
        Sources.release(tab);
        copy.read();
        Sources.release(copy);
        Check.same(1, tab.closed.get(), "closed once");
        Archive again = (Archive) Sources.hold(kind + "-a");
        Check.that(again != tab, "a closed source isn't handed out again");
        Archive late = (Archive) Sources.hold(tab);
        Check.that(late == again, "who still has the closed one gets the new one");
        Sources.release(again);
        Sources.release(late);
        Check.same(1, again.closed.get());
    }

    @Test
    public void aSourceOfItsOwnStaysOpen() throws IOException {
        FileSource s = Sources.put(device);
        Sources.release(Sources.hold(s.id()));
        Check.that(Sources.hold(s.id()) == device, "still the same");
        Sources.drop(s.id());
    }

    @Test
    public void anOldHolderDoesNotCloseTheNewSource() throws IOException {
        Sources.maker(kind, id -> new Archive(id, device));
        Archive old = (Archive) Sources.hold(kind + "-a");
        Sources.drop(kind + "-a");
        Check.same(1, old.closed.get());
        Archive now = (Archive) Sources.hold(kind + "-a");
        Sources.release(old);
        now.read();
        Sources.release(now);
        Check.same(1, now.closed.get());
        Check.same(1, old.closed.get());
    }

    @Test
    public void anArchiveInAnArchiveKeepsTheOuterOneOpen() throws IOException {
        Sources.maker(kind, id -> new Archive(id, id.endsWith("inner") ? Sources.hold(kind + "-outer") : device));
        Archive outer = (Archive) Sources.hold(kind + "-outer");
        Archive inner = (Archive) Sources.hold(kind + "-inner");
        Sources.release(outer);
        outer.read();
        Sources.release(inner);
        Check.same(1, outer.closed.get());
        Check.same(1, inner.closed.get());
    }

    /** A copy out of an archive starts while the archive's tab is being closed. */
    @Test
    public void aCopyGoesOnWhileItsTabCloses() throws Exception {
        AtomicInteger made = new AtomicInteger(), closed = new AtomicInteger();
        Sources.maker(kind, id -> {
            made.incrementAndGet();
            return new Archive(id, device) {
                @Override
                public void close() {
                    super.close();
                    closed.incrementAndGet();
                }
            };
        });
        String id = kind + "-a";
        int workers = 6, rounds = 20_000;
        CyclicBarrier together = new CyclicBarrier(workers);
        CountDownLatch done = new CountDownLatch(workers);
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        for (int w = 0; w < workers; w++) {
            boolean knowsTheSource = w % 2 == 0;
            new Thread(() -> {
                try {
                    FileSource seen = Sources.get(id);
                    for (int i = 0; i < rounds && wrong.get() == null; i++) {
                        if (i % 500 == 0) together.await();
                        Archive mine = (Archive) (knowsTheSource ? Sources.hold(seen) : Sources.hold(id));
                        mine.read();
                        if (i % 7 == 0) Thread.yield();
                        mine.read();
                        Sources.release(mine);
                        seen = mine;
                    }
                } catch (Throwable t) {
                    wrong.compareAndSet(null, t);
                    together.reset();
                }
                done.countDown();
            }).start();
        }
        done.await();
        if (wrong.get() != null) throw new AssertionError(wrong.get());
        Check.that(made.get() > 100, "the archive was opened again and again: " + made.get());
        Check.same(made.get(), closed.get(), "each one that was opened is closed");
        for (FileSource s : Sources.open()) Check.that(!s.id().equals(id), "nothing stays open");
    }

    private static FileSource keptIn(String id, File folder) {
        return new EmptySource(id, null) {
            @Override
            public File keptIn() {
                return folder;
            }
        };
    }

    @Test
    public void findsWhatKeepsItsFilesInAFolder() throws IOException {
        File top = Check.folder(), vault = new File(top, "a/vault"), other = new File(top, "b");
        Check.that(new File(vault, "in").mkdirs() && other.mkdirs(), "the folders");
        File link = new File(other, "link");
        try {
            Files.createSymbolicLink(link.toPath(), new File(top, "a").toPath());
        } catch (FileSystemException e) {
            // Android's shared storage has no links, but two paths: /sdcard and /storage/emulated/0.
            link = new File(top, "a").getCanonicalFile();
        }
        FileSource one = Sources.put(keptIn(kind + "-1", vault)), two = Sources.put(keptIn(kind + "-2", new File(link, "vault")));
        FileSource gone = Sources.put(keptIn(kind + "-3", new File(top, "c/vault")));
        List<FileSource> both = Arrays.asList(one, two);
        for (File f : new File[] {vault, new File(top, "a"), link}) {
            List<FileSource> found = Sources.keptIn(f);
            Check.that(found.containsAll(both), f + " holds both, by whichever path they know it");
            Check.that(!found.contains(gone), f + " doesn't hold the third one");
        }
        Check.that(Sources.keptIn(top).containsAll(Arrays.asList(one, two, gone)), "everything lies in the top folder");
        for (File f : new File[] {new File(vault, "in"), new File(top, "a/vaul"), new File(top, "a/vault2")}) {
            Check.that(Collections.disjoint(Sources.keptIn(f), Arrays.asList(one, two, gone)), f + " holds none of them");
        }
        for (FileSource s : Arrays.asList(one, two, gone)) Sources.drop(s.id());
    }
}
