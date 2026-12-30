package dev.crossbeat.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Objects;

/** What the tests share: checks, fixtures, and a folder of its own for each test. */
abstract class Test {
    /** The music-core folder. */
    static File core;

    /** Empty when a test starts, and deleted after it. */
    File dir;

    interface Action {
        void run() throws Exception;
    }

    static void eq(Object want, Object got) {
        if (!Objects.equals(want, got)) throw new AssertionError("wanted " + want + ", got " + got);
    }

    static void yes(boolean b) {
        eq(true, b);
    }

    static void no(boolean b) {
        eq(false, b);
    }

    static void between(double least, double most, double got) {
        if (!(got >= least && got <= most)) throw new AssertionError("wanted " + least + " to " + most + ", got " + got);
    }

    /** Checks that it throws a MusicException with this code, whose message can be shown as it is. */
    static MusicException fails(String code, Action a) throws Exception {
        try {
            a.run();
        } catch (MusicException e) {
            eq(code, e.code);
            yes(e.getMessage().matches("[A-Z][^\\n]{10,250}\\.") && !e.getMessage().contains("Exception"));
            return e;
        }
        throw new AssertionError("wanted a MusicException with the code " + code);
    }

    static byte[] fixture(String name) throws IOException {
        return Files.readAllBytes(new File(core, "test/fixtures/" + name).toPath());
    }

    static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
