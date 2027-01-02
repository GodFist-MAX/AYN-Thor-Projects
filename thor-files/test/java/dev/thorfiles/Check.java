package dev.thorfiles;

import dev.thorfiles.fs.SourceException;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** What tests check with, and where they put files. */
public final class Check {
    public interface Body {
        void run() throws Exception;
    }

    private static final List<Path> FOLDERS = new ArrayList<>();

    private Check() {
    }

    public static void that(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void same(Object wanted, Object got) {
        if (!Objects.deepEquals(wanted, got)) throw new AssertionError("wanted " + show(wanted) + " but got " + show(got));
    }

    public static void same(Object wanted, Object got, String what) {
        if (!Objects.deepEquals(wanted, got)) throw new AssertionError(what + ": wanted " + show(wanted) + " but got " + show(got));
    }

    /** The body has to throw this, and it is returned for a closer look. */
    public static <T extends Throwable> T fails(Class<T> type, Body body) {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("wanted a " + type.getSimpleName() + " but got " + t, t);
        }
        throw new AssertionError("wanted a " + type.getSimpleName() + " but nothing was thrown");
    }

    /** The body has to throw a SourceException of this kind. */
    public static SourceException fails(SourceException.Kind kind, Body body) {
        SourceException e = fails(SourceException.class, body);
        same(kind, e.kind, e.getMessage());
        return e;
    }

    /** A new empty folder that is deleted after the test. */
    public static synchronized File folder() {
        try {
            Path p = Files.createTempDirectory("thorfiles-test");
            FOLDERS.add(p);
            return p.toFile();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A sample from thor-files/test/files. Samples are made up and small. */
    public static File sample(String name) {
        return new File(System.getProperty("test.files"), name);
    }

    static synchronized void cleanUp() {
        for (Path p : FOLDERS) {
            try {
                Files.walkFileTree(p, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                        Files.delete(f);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                        Files.delete(d);
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException ignored) {
                // The system clears its folder for such files by itself.
            }
        }
        FOLDERS.clear();
    }

    private static String show(Object o) {
        if (o instanceof byte[]) {
            byte[] b = (byte[]) o;
            return b.length + " bytes " + Arrays.toString(Arrays.copyOf(b, Math.min(24, b.length)));
        }
        if (o instanceof Object[]) return Arrays.deepToString((Object[]) o);
        if (o instanceof int[]) return Arrays.toString((int[]) o);
        if (o instanceof long[]) return Arrays.toString((long[]) o);
        return o instanceof String ? "\"" + o + "\"" : String.valueOf(o);
    }
}
