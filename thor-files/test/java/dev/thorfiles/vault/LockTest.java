package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Locking a vault, at any moment. */
public class LockTest {
    private final FakeDisk disk = new FakeDisk();
    private final Vault vault = TamperTest.create(disk);
    private final byte[] data = SourceContract.bytes(200_000, 1);

    public LockTest() throws IOException {
        vault.makeFolder("/f", Stop.NEVER);
        TamperTest.write(vault, "/f/a", data);
    }

    @Test
    public void afterwardsNothingWorks() throws IOException {
        KeyFile k = vault.keyFile();
        vault.close();
        vault.close();
        int steps = disk.steps();
        for (Check.Body b : Arrays.<Check.Body>asList(
                () -> vault.stat("/f/a", Stop.NEVER), () -> vault.list("/f", i -> { }, Stop.NEVER), () -> vault.open("/f/a", Stop.NEVER),
                () -> vault.write("/f/b", 1, false, Stop.NEVER), () -> vault.makeFolder("/g", Stop.NEVER),
                () -> vault.move("/f", "/g", Stop.NEVER), () -> vault.delete("/f/a", Stop.NEVER),
                () -> vault.setTime("/f/a", 1, Stop.NEVER), vault::master,
                () -> vault.changePassword("x".toCharArray(), PasswordTest.QUICK), () -> Checkup.run(vault, (p, n, of) -> { }, Stop.NEVER))) {
            Check.fails(Kind.LOCKED, b);
        }
        Check.same(steps, disk.steps(), "accesses to the storage");
        Check.that(k.open("a password".toCharArray()) != null, "the key file itself still works");
    }

    /** The keys are overwritten, so whoever still needs them has to finish first. */
    @Test
    public void whatIsRunningKeepsItsKeys() throws Exception {
        CountDownLatch inside = new CountDownLatch(1), go = new CountDownLatch(1), closed = new CountDownLatch(1);
        disk.duringRead = () -> {
            inside.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
        AtomicReference<Object> got = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                got.set(vault.stat("/f", Stop.NEVER));
            } catch (Throwable e) {
                got.set(e);
            }
        });
        t.start();
        inside.await();
        new Thread(() -> {
            vault.close();
            closed.countDown();
        }).start();
        Check.that(!closed.await(200, TimeUnit.MILLISECONDS), "the lock waits");
        go.countDown();
        t.join();
        closed.await();
        Check.that(got.get() instanceof FileItem && ((FileItem) got.get()).folder, "what was running got its answer: " + got);
        Check.fails(Kind.LOCKED, () -> vault.stat("/f", Stop.NEVER));
    }

    /** The storage only says that the file is closed. Whoever reads it has to hear why. */
    @Test
    public void inTheMiddleOfARead() throws IOException {
        StopSwitch stop = new StopSwitch();
        SeekableByteChannel one = vault.open("/f/a", stop), two = vault.open("/f/a", Stop.NEVER);
        disk.duringRead = stop::stop;
        Check.fails(StoppedException.class, () -> one.read(ByteBuffer.allocate(100_000)));
        ByteBuffer b = ByteBuffer.allocate(data.length);
        Check.same(data.length, two.read(b), "the other one goes on");
        two.position(0);
        b.clear();
        // Only the end of the files, because the keys stay until this read is over.
        disk.duringRead = () -> new Thread(vault::close).start();
        try {
            while (two.read(b) > 0) Thread.sleep(1);
            Check.same(data, b.array(), "it was faster than the lock");
        } catch (IOException e) {
            Check.same(Kind.LOCKED, ((SourceException) e).kind);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void whatWasBeingWrittenIsGone() throws IOException {
        FileSink out = vault.write("/f/new", -1, false, Stop.NEVER);
        out.write(data);
        vault.close();
        Check.fails(Kind.LOCKED, () -> out.write(data));
        Check.fails(Kind.LOCKED, out::commit);
        out.close();
        Check.that(disk.files().stream().noneMatch(f -> f.startsWith("new/")), "nothing unfinished is left");
    }
}
