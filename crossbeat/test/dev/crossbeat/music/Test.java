package dev.crossbeat.music;

import java.io.File;
import java.util.Objects;

/** What the tests share: checks, and a folder of its own for each test. */
abstract class Test {
    /** Empty when a test starts, and deleted after it. */
    File dir;

    /** Runs after the test, before its folder goes. */
    void end() throws Exception {}

    static void eq(Object want, Object got) {
        if (!Objects.equals(want, got)) throw new AssertionError("wanted " + want + ", got " + got);
    }

    static void yes(boolean b) {
        eq(true, b);
    }

    static void no(boolean b) {
        eq(false, b);
    }

    static void atLeast(double least, double got, String what) {
        if (!(got >= least)) throw new AssertionError(what + ": wanted at least " + least + ", got " + got);
    }
}
