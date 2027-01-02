package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class SourcesTest {
    private static final AtomicInteger NEXT = new AtomicInteger();

    /** Stands for an open archive: it can't be read any more once it is closed. */
    private static class Archive implements FileSource {
        private final String id;
        private final FileSource parent;
        private final AtomicInteger closed = new AtomicInteger();

        Archive(String id, FileSource parent) {
            this.id = id;
            this.parent = parent;
        }

        void read() {
            Check.that(closed.get() == 0, id + " was closed while someone worked with it");
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public Spot inside() {
            return new Spot(parent, "/a.zip");
        }

        @Override
        public void close() {
            closed.incrementAndGet();
            if (parent instanceof Archive) Sources.release(parent);
        }

        @Override
        public Set<Can> can() {
            return Collections.emptySet();
        }

        @Override
        public FileItem stat(String path, Stop stop) {
            return null;
        }

        @Override
        public void list(String folder, Consumer<FileItem> out, Stop stop) {
        }

        @Override
        public SeekableByteChannel open(String path, Stop stop) throws IOException {
            throw new IOException("nothing in here");
        }

        @Override
        public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
            throw new IOException("nothing in here");
        }

        @Override
        public void makeFolder(String path, Stop stop) {
        }

        @Override
        public void move(String from, String to, Stop stop) {
        }

        @Override
        public boolean copyInside(String from, String to, Stop stop) {
            return false;
        }

        @Override
        public void delete(String path, Stop stop) {
        }

        @Override
        public void setTime(String path, long modified, Stop stop) {
        }

        @Override
        public Space space(String path, Stop stop) {
            return null;
        }

        @Override
        public Closeable watch(String folder, Runnable changed) {
            return null;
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
}
