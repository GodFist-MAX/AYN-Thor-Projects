package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;

/** Files on their way from a service, and those that wait on this device before they go there. */
public class ReadingTest {
    private static StandIn.Item put(ServicesTest.Place p, String name, byte[] data) throws IOException {
        SourceContract.write(p.branch, "/box/" + name, data, false);
        for (StandIn.Item i : p.standIn.items.values()) if (i.name.equals(name)) return i;
        throw new AssertionError(name);
    }

    private static byte[] read(SeekableByteChannel c, long at, int length) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(length);
        c.position(at);
        while (b.hasRemaining() && c.read(b) >= 0) Thread.yield();
        return Arrays.copyOf(b.array(), b.position());
    }

    /** As a video player reads: the start, the index at the end, then from somewhere in the middle. */
    @Test
    public void readsAnyPartWithFewRequests() throws Exception {
        ServicesTest.each(p -> {
            byte[] data = SourceContract.bytes(21_000_000, 1);
            put(p, "film.mp4", data);
            try (SeekableByteChannel c = p.branch.open("/box/film.mp4", Stop.NEVER)) {
                Check.same(21_000_000L, c.size());
                p.server.calls.clear();
                int[][] parts = {{0, 4096}, {20_990_000, 10_000}, {7_000_000, 300_000}, {7_300_000, 200_000}, {4096, 100}, {20_999_999, 1}};
                for (int[] q : parts) Check.same(Arrays.copyOfRange(data, q[0], q[0] + q[1]), read(c, q[0], q[1]), "at " + q[0]);
                // OneDrive gives each part its own way first, and pCloud the first one.
                Check.that(p.server.calls.size() <= 10, p.server.calls.size() + " requests: " + p.server.calls);
                Check.same(0, read(c, 21_000_000, 10).length);
                Check.same(0, read(c, 99_000_000, 10).length);

                Random r = new Random(5);
                for (int n = 0; n < 40; n++) {
                    int at = r.nextInt(data.length), length = Math.min(data.length - at, r.nextInt(200_000));
                    Check.same(Arrays.copyOfRange(data, at, at + length), read(c, at, length), at + "+" + length);
                }
                c.close();
                Check.fails(ClosedChannelException.class, () -> c.read(ByteBuffer.allocate(1)));
            }
            p.server.calls.clear();
            Check.same(data, SourceContract.read(p.branch, "/box/film.mp4"));
            Check.that(p.server.calls.size() <= 8, p.server.calls.size() + " requests in order: " + p.server.calls);
        });
    }

    /** Right after a list, as when a folder with pictures shows its previews. */
    @Test
    public void readsASmallFileWithOneRequest() throws Exception {
        ServicesTest.each(p -> {
            for (int n = 0; n < 5; n++) put(p, n + ".jpg", SourceContract.bytes(100_000 + n, n));
            SourceContract.list(p.branch, "/box");
            p.server.calls.clear();
            for (int n = 0; n < 5; n++) Check.same(SourceContract.bytes(100_000 + n, n), SourceContract.read(p.branch, "/box/" + n + ".jpg"));
            int each = p.standIn instanceof PCloudStandIn ? 3 : p.standIn instanceof MicrosoftStandIn && !((MicrosoftStandIn) p.standIn).work ? 2 : 1;
            Check.that(p.server.calls.size() <= 5 * each, p.server.calls.size() + " requests: " + p.server.calls);
        });
    }

    @Test
    public void noticesThatAFileHasChanged() throws Exception {
        ServicesTest.each(p -> {
            StandIn.Item i = put(p, "a.bin", SourceContract.bytes(3_000_000, 1));
            SeekableByteChannel c = p.branch.open("/box/a.bin", Stop.NEVER);
            read(c, 0, 1000);
            // Shorter now, and somebody has written it again.
            i.data = SourceContract.bytes(2_500_000, 2);
            i.version++;
            p.server.hangUp();
            Kind k = Check.fails(SourceException.class, () -> read(c, 2_000_000, 1000)).kind;
            Check.that(k == Kind.DAMAGED || k == Kind.NOT_FOUND, "said as " + k);
            c.close();
            Check.same(i.data, SourceContract.read(p.branch, "/box/a.bin"), "opened again, it is the new one");

            // A small one that changed after the list is asked for again by itself.
            StandIn.Item s = put(p, "s.txt", new byte[] {1, 2, 3});
            SourceContract.list(p.branch, "/box");
            s.data = new byte[] {4, 5};
            s.version++;
            Check.same(new byte[] {4, 5}, SourceContract.read(p.branch, "/box/s.txt"));
        });
    }

    @Test
    public void noticesDamageOnTheWay() throws Exception {
        ServicesTest.each(p -> {
            byte[] data = SourceContract.bytes(2_000_000, 1), other = data.clone();
            other[1_234_567] ^= 4;
            StandIn.Item i = put(p, "a.bin", data);
            SourceContract.list(p.branch, "/box");
            try (SeekableByteChannel c = p.branch.open("/box/a.bin", Stop.NEVER)) {
                Check.same(Arrays.copyOf(data, 1000), read(c, 0, 1000));
                if (p.standIn instanceof PCloudStandIn) {
                    p.server.instead(q -> q.path.equals("/checksumfile"), Server.Answer.json(200, Json.of("result", 0, "sha1", "00".repeat(20))));
                } else {
                    i.data = other;
                }
                Check.fails(Kind.DAMAGED, () -> {
                    for (int at = 0; at < data.length; at += 50_000) read(c, at, 50_000);
                });
            }
        });
    }

    @Test
    public void stopsInTheMiddle() throws Exception {
        ServicesTest.each(p -> {
            put(p, "a.bin", SourceContract.bytes(9_000_000, 1));
            StopSwitch stop = new StopSwitch();
            try (SeekableByteChannel c = p.branch.open("/box/a.bin", stop)) {
                read(c, 0, 10);
                stop.stop();
                Check.fails(StoppedException.class, () -> read(c, 5_000_000, 10));
            }
            StopSwitch again = new StopSwitch();
            FileSink out = p.branch.write("/box/b.bin", 9_000_000, false, again);
            out.write(new byte[8_000_000]);
            again.stop();
            Check.fails(StoppedException.class, () -> {
                out.write(new byte[1_000_000]);
                out.commit();
            });
            out.close();
            Check.same(1, SourceContract.list(p.branch, "/box").size());
        });
    }

    /** OneDrive and pCloud want to know the size first, so a file without one waits here until it is complete. */
    @Test
    public void keepsWaitingFilesEncrypted() throws Exception {
        for (ServicesTest.Place one : Arrays.asList(ServicesTest.microsoft(false), ServicesTest.pcloud())) {
            try (ServicesTest.Place p = one) {
                File spool = Check.folder();
                p.branch = p.standIn.branch(spool);
                byte[] line = "a line that anybody could read\n".getBytes(), data = new byte[12_000_000];
                for (int i = 0; i < data.length; i++) data[i] = line[i % line.length];
                try (FileSink out = p.branch.write("/box/a.txt", -1, false, Stop.NEVER)) {
                    out.write(data, 0, 11_000_000);
                    File[] waiting = spool.listFiles();
                    Check.same(1, waiting.length);
                    String there = new String(Files.readAllBytes(waiting[0].toPath()), "ISO-8859-1");
                    Check.that(there.length() > 10_000_000 && !there.contains("anybody"), "nobody can read it");
                    out.write(data, 11_000_000, 1_000_000);
                    out.commit();
                }
                Check.same(0, spool.listFiles().length);
                Check.same(data, SourceContract.read(p.branch, "/box/a.txt"));

                FileSink given = p.branch.write("/box/b.txt", -1, false, Stop.NEVER);
                given.write(data, 0, 9_000_000);
                given.close();
                Check.same(0, spool.listFiles().length, "given up");
                Check.same(null, p.branch.stat("/box/b.txt", Stop.NEVER));

                Files.write(new File(spool, "upload1.tmp").toPath(), new byte[3]);
                Spool.clear(spool);
                Check.same(0, spool.listFiles().length, "what an earlier run has left behind");
            }
        }
    }

    @Test
    public void saysWhenThereIsNoRoom() throws Exception {
        ServicesTest.each(p -> {
            Server.Answer full = p.standIn instanceof PCloudStandIn ? Server.Answer.json(200, Json.of("result", 2008, "error", "User is over quota."))
                    : p.standIn instanceof GoogleStandIn ? Server.Answer.json(403, Json.parse("{\"error\":{\"code\":403,\"errors\":[{\"reason\":\"storageQuotaExceeded\"}]}}"))
                    : p.standIn instanceof DropboxStandIn ? Server.Answer.json(409, Json.parse("{\"error_summary\":\"path/insufficient_space/..\",\"error\":{\".tag\":\"path\"}}"))
                    : Server.Answer.json(507, Json.parse("{\"error\":{\"code\":\"quotaLimitReached\"}}"));
            p.server.instead(c -> c.path.contains("pload"), full);
            String why = Check.fails(Kind.NO_SPACE, () -> SourceContract.write(p.branch, "/box/a.bin", new byte[] {1}, false)).getMessage();
            Check.same(p.name() + " is full.", why);
        });
    }
}
