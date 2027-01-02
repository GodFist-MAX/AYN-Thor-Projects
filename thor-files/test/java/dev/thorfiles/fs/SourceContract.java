package dev.thorfiles.fs;

import dev.thorfiles.Check;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * What every {@link FileSource} has to keep to. A part calls these from a test of its own: {@link #writing} with an
 * empty folder of a source that can be written, {@link #reading} with a source and the files that are known to be in it.
 */
public final class SourceContract {
    private SourceContract() {
    }

    public static byte[] bytes(int length, long seed) {
        byte[] b = new byte[length];
        new Random(seed).nextBytes(b);
        return b;
    }

    public static byte[] read(FileSource s, String path) throws IOException {
        try (SeekableByteChannel in = s.open(path, new StopSwitch())) {
            ByteBuffer b = ByteBuffer.allocate((int) in.size());
            while (b.hasRemaining() && in.read(b) >= 0) Thread.yield();
            return b.array();
        }
    }

    public static void write(FileSource s, String path, byte[] data, boolean replace) throws IOException {
        try (FileSink out = s.write(path, data.length, replace, new StopSwitch())) {
            out.write(data);
            out.commit();
        }
    }

    public static Map<String, FileItem> list(FileSource s, String folder) throws IOException {
        Map<String, FileItem> all = new HashMap<>();
        s.list(folder, i -> all.put(i.name, i), new StopSwitch());
        return all;
    }

    /** Files by their path, with their bytes. */
    public static void reading(FileSource s, Map<String, byte[]> files) throws IOException {
        Check.same("/", s.stat("/", Stop.NEVER).path, "the root");
        Check.that(s.stat("/", Stop.NEVER).folder, "the root is a folder");
        Check.same(null, s.stat("/there is no such file", Stop.NEVER), "a missing file");
        Check.fails(SourceException.Kind.NOT_FOUND, () -> s.open("/there is no such file", Stop.NEVER));
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            String path = f.getKey();
            byte[] data = f.getValue();
            FileItem i = s.stat(path, Stop.NEVER);
            Check.that(i != null && !i.folder, path + " is a file");
            Check.that(i.size == data.length || i.size == -1, path + " has " + i.size + " bytes instead of " + data.length);
            FileItem listed = list(s, FilePath.parent(path)).get(i.name);
            Check.that(listed != null, path + " is in the list of its folder");
            Check.same(path, listed.path);
            Check.same(data, read(s, path), path);
            try (SeekableByteChannel in = s.open(path, Stop.NEVER)) {
                Check.same((long) data.length, in.size(), "the size of the open file");
                Random r = new Random(path.hashCode());
                for (int n = 0; n < 12 && data.length > 0; n++) {
                    int at = r.nextInt(data.length), len = Math.min(data.length - at, 1 + r.nextInt(5000));
                    ByteBuffer b = ByteBuffer.allocate(len);
                    in.position(at);
                    while (b.hasRemaining() && in.read(b) >= 0) Thread.yield();
                    byte[] part = new byte[len];
                    System.arraycopy(data, at, part, 0, len);
                    Check.same(part, b.array(), path + " from byte " + at);
                }
                in.position(data.length);
                Check.same(-1, in.read(ByteBuffer.allocate(1)), "after the end");
            }
        }
        StopSwitch stopped = new StopSwitch();
        stopped.stop();
        Check.fails(StoppedException.class, () -> s.list("/", i -> { }, stopped));
    }

    /** The folder has to be empty, and is empty again afterwards. */
    public static void writing(FileSource s, String folder) throws IOException {
        String at = folder.equals("/") ? "" : folder;
        byte[] small = bytes(10, 1), big = bytes(3_000_001, 2);

        write(s, at + "/small.bin", small, false);
        write(s, at + "/big one.bin", big, false);
        write(s, at + "/empty.txt", new byte[0], false);
        Map<String, byte[]> files = new HashMap<>();
        files.put(at + "/small.bin", small);
        files.put(at + "/big one.bin", big);
        files.put(at + "/empty.txt", new byte[0]);
        reading(s, files);

        Check.fails(SourceException.Kind.EXISTS, () -> write(s, at + "/small.bin", big, false));
        Check.same(small, read(s, at + "/small.bin"), "a file that must not be replaced");
        write(s, at + "/small.bin", big, true);
        Check.same(big, read(s, at + "/small.bin"), "a file that was replaced");

        try (FileSink out = s.write(at + "/half.bin", 100, false, Stop.NEVER)) {
            out.write(small);
            Check.same(null, s.stat(at + "/half.bin", Stop.NEVER), "nothing shows before commit");
            String part = out.part();
            Check.that(part == null || FileSink.isPart(FilePath.name(part)) && folder.equals(FilePath.parent(part)), "the unfinished file: " + part);
        }
        Check.same(null, s.stat(at + "/half.bin", Stop.NEVER), "nothing shows without commit");
        try (FileSink out = s.write(at + "/half.bin", 100, false, Stop.NEVER)) {
            out.write(small);
            Check.fails(SourceException.Kind.DAMAGED, out::commit);
        }
        try (FileSink out = s.write(at + "/small.bin", 100, true, Stop.NEVER)) {
            out.write(small);
        }
        Check.same(big, read(s, at + "/small.bin"), "the old file stays when the new one isn't finished");
        List<String> left = new ArrayList<>(list(s, folder).keySet());
        left.removeIf(n -> !FileSink.isPart(n));
        Check.same(new ArrayList<String>(), left, "unfinished files left behind");

        try (FileSink out = s.write(at + "/unknown size.bin", -1, false, Stop.NEVER)) {
            for (byte b : small) out.write(b);
            out.commit();
        }
        Check.same(small, read(s, at + "/unknown size.bin"));
        s.delete(at + "/unknown size.bin", Stop.NEVER);

        s.makeFolder(at + "/Über uns", Stop.NEVER);
        Check.that(s.stat(at + "/Über uns", Stop.NEVER).folder, "a new folder");
        Check.fails(SourceException.Kind.EXISTS, () -> s.makeFolder(at + "/Über uns", Stop.NEVER));
        write(s, at + "/Über uns/日本.txt", small, false);
        Check.same(small, read(s, at + "/Über uns/日本.txt"));
        Check.fails(SourceException.Kind.EXISTS, () -> s.delete(at + "/Über uns", Stop.NEVER));
        Check.same(small, read(s, at + "/Über uns/日本.txt"), "a folder that isn't empty stays");
        Check.fails(SourceException.Kind.NOT_FOUND, () -> write(s, at + "/no folder/x.txt", small, false));
        Check.fails(SourceException.Kind.NOT_FOUND, () -> s.delete(at + "/nothing here", Stop.NEVER));

        if (s.can().contains(Can.MOVE)) {
            Check.fails(SourceException.Kind.EXISTS, () -> s.move(at + "/small.bin", at + "/big one.bin", Stop.NEVER));
            Check.fails(SourceException.Kind.EXISTS, () -> s.move(at + "/small.bin", at + "/Über uns", Stop.NEVER));
            s.move(at + "/small.bin", at + "/Über uns/moved.bin", Stop.NEVER);
            Check.same(null, s.stat(at + "/small.bin", Stop.NEVER));
            Check.same(big, read(s, at + "/Über uns/moved.bin"));
            s.move(at + "/Über uns/moved.bin", at + "/Über uns/MOVED.bin", Stop.NEVER);
            Check.that(list(s, at + "/Über uns").containsKey("MOVED.bin"), "only the case of a name changed");
            s.move(at + "/Über uns", at + "/Renamed", Stop.NEVER);
            Check.same(small, read(s, at + "/Renamed/日本.txt"), "a folder moves with what is in it");
            Check.fails(SourceException.Kind.NOT_FOUND, () -> s.move(at + "/nothing here", at + "/x", Stop.NEVER));
            s.move(at + "/Renamed/MOVED.bin", at + "/small.bin", Stop.NEVER);
            s.move(at + "/Renamed", at + "/Über uns", Stop.NEVER);
        }
        if (s.can().contains(Can.SET_TIME)) {
            long t = 1_500_000_000_000L;
            s.setTime(at + "/small.bin", t, Stop.NEVER);
            long got = s.stat(at + "/small.bin", Stop.NEVER).modified;
            Check.that(Math.abs(got - t) <= 2000, "the time of a file: " + got);
        }
        if (s.can().contains(Can.TRASH)) {
            write(s, at + "/thrown away.txt", small, false);
            String note = s.trash(at + "/thrown away.txt", Stop.NEVER);
            Check.same(null, s.stat(at + "/thrown away.txt", Stop.NEVER), "a file in the trash");
            if (note != null) {
                s.restore(note, Stop.NEVER);
                Check.same(small, read(s, at + "/thrown away.txt"), "a file from the trash");
                s.delete(at + "/thrown away.txt", Stop.NEVER);
            }
        } else {
            Check.fails(SourceException.Kind.UNSUPPORTED, () -> s.trash(at + "/small.bin", Stop.NEVER));
        }
        if (s.can().contains(Can.SPACE)) {
            Space room = s.space(folder, Stop.NEVER);
            Check.that(room == null || room.total > 0 && room.free <= room.total, "the room makes sense");
        }
        s.delete(at + "/Über uns/日本.txt", Stop.NEVER);
        s.delete(at + "/Über uns", Stop.NEVER);
        for (String path : files.keySet()) s.delete(path, Stop.NEVER);
        Check.same(0, list(s, folder).size(), "what is left");
    }
}
