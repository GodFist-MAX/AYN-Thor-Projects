package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;

public class WipedTest {
    private static final int BLOCK = 1 << 20;

    @Test
    public void nothingIsLeftToBringBack() throws IOException {
        for (int size : new int[] {0, 1, 15, BLOCK - 1, BLOCK, BLOCK + 1, 3 * BLOCK + 17}) {
            File in = Check.folder(), f = new File(in, "photo.jpg");
            byte[] old = SourceContract.bytes(size, size);
            Files.write(f.toPath(), old);
            // What was opened before still shows what is in the same place on the storage.
            FileChannel c = FileChannel.open(f.toPath());
            try {
                Wiped.delete(f, Stop.NEVER);
                Check.same(0, in.list().length, "files that are left");
                byte[] now = all(c, size);
                int same = 0;
                for (int i = 0; i < size; i++) if (now[i] == old[i]) same++;
                // By chance, one of 256.
                Check.that(same < 12 + size / 128, same + " of " + size + " bytes are still there");
            } finally {
                close(c);
            }
        }
    }

    /** Android's shared storage answers with an error, because the file is deleted. */
    private static void close(FileChannel c) {
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }

    private static byte[] all(FileChannel c, int size) throws IOException {
        Check.same((long) size, c.size());
        ByteBuffer b = ByteBuffer.allocate(size);
        while (b.hasRemaining() && c.read(b, b.position()) > 0) Thread.yield();
        Check.same(size, b.position());
        return b.array();
    }

    @Test
    public void aStopBeforeItLeavesTheFile() throws IOException {
        File in = Check.folder(), f = new File(in, "a");
        Files.write(f.toPath(), new byte[] {1, 2, 3});
        StopSwitch s = new StopSwitch();
        s.stop();
        Check.fails(StoppedException.class, () -> Wiped.delete(f, s));
        Check.same(new byte[] {1, 2, 3}, Files.readAllBytes(f.toPath()));
        Check.same(1, in.list().length);
    }

    @Test
    public void aStopInTheMiddleStillDeletes() throws IOException {
        File in = Check.folder(), f = new File(in, "a");
        Files.write(f.toPath(), new byte[5 * BLOCK]);
        Wiped.delete(f, new Stop() {
            private int asked;

            @Override
            public boolean stopped() {
                return asked++ > 2;
            }

            @Override
            public void onStop(Runnable close) {
            }
        });
        Check.same(0, in.list().length);
    }

    @Test
    public void aFileThatIsGoneAlreadyIsFine() throws IOException {
        File in = Check.folder();
        Wiped.delete(new File(in, "gone"), Stop.NEVER);
        Check.same(0, in.list().length);
    }
}
