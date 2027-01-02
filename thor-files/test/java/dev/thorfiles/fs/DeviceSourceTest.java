package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public class DeviceSourceTest {
    private final File root = Check.folder();
    private final DeviceSource s = new DeviceSource("device", "Internal storage", root, null);

    @Test
    public void keepsTheContract() throws IOException {
        SourceContract.writing(s, "/");
        s.makeFolder("/Download", Stop.NEVER);
        SourceContract.writing(s, "/Download");
    }

    @Test
    public void linksAreNotFolders() throws IOException {
        s.makeFolder("/real", Stop.NEVER);
        SourceContract.write(s, "/real/a.txt", new byte[] {1, 2}, false);
        try {
            Files.createSymbolicLink(new File(root, "link").toPath(), new File(root, "real").toPath());
        } catch (FileSystemException e) {
            return; // Android's shared storage has no links.
        }
        Files.createSymbolicLink(new File(root, "broken").toPath(), new File(root, "nowhere").toPath());
        Files.createSymbolicLink(new File(root, "out").toPath(), new File("/").toPath());
        FileItem i = s.stat("/link", Stop.NEVER);
        Check.that(i.link && !i.folder, "a link isn't a folder");
        Check.same("/real", s.follow("/link", Stop.NEVER));
        Check.same(null, s.follow("/broken", Stop.NEVER));
        Check.same(null, s.follow("/out", Stop.NEVER));
        Check.same(4, SourceContract.list(s, "/").size());
        s.move("/link", "/moved link", Stop.NEVER);
        s.delete("/moved link", Stop.NEVER);
        Check.same(new byte[] {1, 2}, SourceContract.read(s, "/real/a.txt"), "what the link led to");
    }

    @Test
    public void aPulledCardIsOfflineAndNotEmpty() throws IOException {
        File card = new File(root, "card");
        Check.that(card.mkdir(), "card");
        DeviceSource sd = new DeviceSource("card-1234", "SD card", card, null);
        SourceContract.write(sd, "/a.txt", new byte[] {1}, false);
        Check.same(null, sd.stat("/b.txt", Stop.NEVER));
        Check.that(new File(card, "a.txt").delete() && card.delete(), "pulled");
        Check.fails(SourceException.Kind.OFFLINE, () -> sd.stat("/a.txt", Stop.NEVER));
        Check.fails(SourceException.Kind.OFFLINE, () -> sd.list("/", i -> { }, Stop.NEVER));
        Check.fails(SourceException.Kind.OFFLINE, () -> sd.open("/a.txt", Stop.NEVER));
        Check.fails(SourceException.Kind.OFFLINE, () -> sd.write("/a.txt", 1, false, Stop.NEVER));
        Check.fails(SourceException.Kind.OFFLINE, () -> sd.space("/", Stop.NEVER));
    }

    @Test
    public void noPathLeavesTheRoot() {
        Check.fails(IllegalArgumentException.class, () -> s.stat("/../etc/passwd", Stop.NEVER));
        Check.fails(IllegalArgumentException.class, () -> s.open("/a/../../etc/passwd", Stop.NEVER));
        Check.same(null, s.pathOf(new File("/etc/passwd")));
        Check.same("/x/y", s.pathOf(new File(root, "x/y")));
        Check.same("/", s.pathOf(root));
    }

    @Test
    public void namesThatDoNotFit() throws IOException {
        Check.fails(SourceException.Kind.BAD_NAME, () -> s.makeFolder("/a\nb", Stop.NEVER));
        Check.fails(SourceException.Kind.BAD_NAME, () -> s.write("/" + "ü".repeat(128), 1, false, Stop.NEVER));
        for (String n : new String[] {"/12:30.txt", "/what?.txt", "/a\\b"}) {
            try {
                SourceContract.write(s, n, new byte[] {1}, false);
                Check.same(new byte[] {1}, SourceContract.read(s, n));
                s.move(n, n + ".old", Stop.NEVER);
                s.delete(n + ".old", Stop.NEVER);
            } catch (SourceException e) {
                Check.same(SourceException.Kind.BAD_NAME, e.kind, e.getMessage()); // Android's shared storage.
                Check.fails(SourceException.Kind.BAD_NAME, () -> s.write(n, 1, false, Stop.NEVER));
                Check.fails(SourceException.Kind.BAD_NAME, () -> s.makeFolder(n, Stop.NEVER));
            }
        }
        Check.same(new String[0], root.list(), "what is left");
    }

    @Test
    public void onlyTheCaseOfANameChanges() throws IOException {
        byte[] data = SourceContract.bytes(500, 3);
        SourceContract.write(s, "/photo.jpg", data, false);
        s.move("/photo.jpg", "/Photo.JPG", Stop.NEVER);
        Check.same(new String[] {"Photo.JPG"}, root.list());
        Check.same(data, SourceContract.read(s, "/Photo.JPG"));
        s.makeFolder("/album", Stop.NEVER);
        s.move("/Photo.JPG", "/album/photo.jpg", Stop.NEVER);
        s.makeFolder("/Album~", Stop.NEVER); // The name that the way there would take.
        s.move("/album", "/Album", Stop.NEVER);
        String[] there = root.list();
        Arrays.sort(there);
        Check.same(new String[] {"Album", "Album~"}, there);
        Check.same(data, SourceContract.read(s, "/Album/photo.jpg"));
    }

    /** FAT32 refuses such a rename for some of these, so this needs a card, see {@code TEST_AT} in {@code test.sh}. */
    @Test
    public void onlyTheCaseOfAShortNameChanges() throws IOException {
        byte[] data = SourceContract.bytes(500, 4);
        for (String[] way : new String[][] {{"/IMG_0001.JPG", "/img_0001.jpg"}, {"/ÄPFEL.TXT", "/äpfel.txt"}, {"/éTÉ.TXT", "/Été.txt"}}) {
            SourceContract.write(s, way[0], data, false);
            s.move(way[0], way[1], Stop.NEVER);
            Check.same(new String[] {way[1].substring(1)}, root.list());
            s.move(way[1], way[0], Stop.NEVER);
            Check.same(new String[] {way[0].substring(1)}, root.list());
            Check.same(data, SourceContract.read(s, way[0]));
            s.delete(way[0], Stop.NEVER);
        }
        s.makeFolder("/ÄPFEL", Stop.NEVER);
        SourceContract.write(s, "/ÄPFEL/IMG_0001.JPG", data, false);
        s.move("/ÄPFEL", "/äpfel", Stop.NEVER);
        Check.same(new String[] {"äpfel"}, root.list());
        Check.same(data, SourceContract.read(s, "/äpfel/IMG_0001.JPG"));
    }

    /** What a place answers when it can't write the list of a folder's names to the disk, and whether files are in danger then. */
    @Test
    public void onlyLostStorageMakesASaveFail() {
        for (String s : new String[] {"I/O error", "Input/output error", "Structure needs cleaning", "No such device", "No such device or address",
                "Transport endpoint is not connected", "Software caused connection abort", "Read-only file system"}) {
            Check.that(DeviceSource.isLost(new IOException(s)), s);
        }
        for (String s : new String[] {"Invalid argument", "Operation not supported on transport endpoint", "Function not implemented", "Permission denied",
                "Operation not permitted", "Bad file descriptor", "Is a directory", "Inappropriate ioctl for device", "Force failed", null}) {
            Check.that(!DeviceSource.isLost(new IOException(s)), String.valueOf(s));
        }
    }

    /** Only FAT32 has such a limit, so this needs a card, see {@code TEST_AT} in {@code test.sh}. */
    @Test
    public void whatIsTooBigForTheFileSystemIsToldBeforeTheWork() throws IOException {
        Space space = s.space("/", Stop.NEVER);
        if (space.biggestFile < 0 || space.free <= space.biggestFile) return;
        Check.fails(SourceException.Kind.TOO_BIG, () -> s.write("/disc.iso", space.biggestFile + 1, false, Stop.NEVER));
        s.write("/disc.iso", space.biggestFile, false, Stop.NEVER).close();
        Check.same(new String[0], root.list(), "what is left");
    }

    @Test
    public void aFolderDoesNotGoIntoItself() throws IOException {
        s.makeFolder("/a", Stop.NEVER);
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> s.move("/a", "/a/b", Stop.NEVER));
        Check.same(1, SourceContract.list(s, "/").size());
    }

    @Test
    public void onlyOneOfManyWritersGetsTheName() throws Exception {
        int n = 16;
        CountDownLatch go = new CountDownLatch(1), done = new CountDownLatch(n);
        AtomicInteger won = new AtomicInteger(), lost = new AtomicInteger();
        for (int i = 0; i < n; i++) {
            byte[] data = SourceContract.bytes(2000, i);
            new Thread(() -> {
                try (FileSink out = s.write("/same.bin", data.length, false, Stop.NEVER)) {
                    out.write(data);
                    go.await();
                    out.commit();
                    won.incrementAndGet();
                } catch (SourceException e) {
                    if (e.kind == SourceException.Kind.EXISTS) lost.incrementAndGet();
                } catch (IOException | InterruptedException ignored) {
                    // Counts as neither, which the check below finds.
                }
                done.countDown();
            }).start();
        }
        Thread.sleep(50);
        go.countDown();
        done.await();
        Check.same(1, won.get(), "writers that got the name");
        Check.same(n - 1, lost.get(), "writers that were told");
        Map<String, FileItem> all = SourceContract.list(s, "/");
        Check.same(1, all.size());
        Check.same(2000L, all.get("same.bin").size);
    }

    @Test
    public void stopEndsReadingAndWriting() throws IOException {
        SourceContract.write(s, "/a.bin", SourceContract.bytes(100, 1), false);
        StopSwitch stop = new StopSwitch();
        SeekableByteChannel in = s.open("/a.bin", stop);
        FileSink out = s.write("/b.bin", 10, false, stop);
        stop.stop();
        Check.fails(StoppedException.class, () -> in.read(ByteBuffer.allocate(1)));
        Check.fails(StoppedException.class, () -> out.write(1));
        Check.fails(StoppedException.class, out::commit);
        out.close();
        Check.same(1, SourceContract.list(s, "/").size(), "files after the stop");
    }

    @Test
    public void aFileComesWithItsTime() throws IOException {
        DeviceSource s = new DeviceSource("device", "Here", Check.folder(), null);
        long t = 1_400_000_000_000L;
        try (FileSink out = s.write("/old photo.jpg", 3, false, Stop.NEVER)) {
            out.setTime(t);
            out.write(new byte[] {1, 2, 3});
            out.commit();
        }
        Check.that(Math.abs(s.stat("/old photo.jpg", Stop.NEVER).modified - t) <= 2000, "the time that was set before the first byte");
    }

    /** On Android's shared storage, only root sees whether the disk has the same dates as the source. */
    @Test
    public void filesKeepTheirTimes() throws IOException {
        long first = 1_400_000_000_000L, second = 1_300_000_000_000L;
        write("/a.txt", first, false);
        write("/there.txt", second, false);
        s.move("/a.txt", "/b.txt", Stop.NEVER);
        from(first, "/b.txt", "moved");
        s.move("/b.txt", "/B.TXT", Stop.NEVER);
        from(first, "/B.TXT", "only its letters changed");
        write("/there.txt", first, true);
        from(first, "/there.txt", "replaced by a newer one");
        write("/there.txt", second, true);
        from(second, "/there.txt", "replaced by an older one");
        write("/there.txt", -1, true);
        from(System.currentTimeMillis(), "/there.txt", "saved without a time");
        from(first, "/B.TXT", "the other one");
    }

    private void write(String path, long time, boolean replace) throws IOException {
        try (FileSink out = s.write(path, 1, replace, Stop.NEVER)) {
            out.write(1);
            if (time >= 0) out.setTime(time);
            out.commit();
        }
    }

    private void from(long time, String path, String what) throws IOException {
        long got = s.stat(path, Stop.NEVER).modified;
        Check.that(Math.abs(got - time) <= 2000, what + ": " + got + " and not " + time);
    }
}
