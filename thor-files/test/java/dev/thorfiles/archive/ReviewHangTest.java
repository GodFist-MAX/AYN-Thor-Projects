package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.StopSwitch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Small archives whose list never came to its end. A stop didn't help, and all that asked the same archive later waited as well. */
public final class ReviewHangTest {
    private static final String TITLE = "異世界に転生したら最強の魔法使いになっていた件について詳しく説明します".repeat(3);

    /** The names at the top. Says where it hangs if that takes longer than five seconds, and two more after a stop. */
    private static List<String> names(byte[] file, String name) throws Exception {
        StopSwitch stop = new StopSwitch();
        FutureTask<List<String>> list = new FutureTask<>(() -> {
            List<FileItem> all = new ArrayList<>();
            MemorySource.archive(file, name).list("/", all::add, stop);
            List<String> names = new ArrayList<>();
            for (FileItem i : all) names.add(i.name);
            return names;
        });
        Thread t = new Thread(list, "list");
        t.setDaemon(true);
        t.start();
        try {
            return list.get(5, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            throw e;
        } catch (TimeoutException e) {
            stop.stop();
            t.join(2000);
            StringBuilder at = new StringBuilder();
            for (StackTraceElement s : t.getStackTrace()) if (at.length() < 400) at.append("\n      at ").append(s);
            throw new AssertionError(name + " of " + file.length + " bytes: still being read after 5 s" + (at.length() == 0 ? ", until it was stopped" : " and 2 s after a stop" + at));
        }
    }

    private static void allDiffer(int count, List<String> names) {
        Check.same(count, names.size(), names.toString());
        Check.same((long) count, names.stream().distinct().count(), names.toString());
    }

    // The number for a name that is taken was cut off again.

    /** Honest names that differ only at their end. Windows allows 255 letters. These have about 110 letters, which are more than 255 bytes. */
    @Test
    public void twoLongJapaneseNames() throws Exception {
        allDiffer(2, names(new MadeZip().file(TITLE + "第1話.txt", "one").file(TITLE + "第2話.txt", "two").bytes(), "a.zip"));
    }

    @Test
    public void threeLongJapaneseNames() throws Exception {
        allDiffer(3, names(new MadeZip().file(TITLE + "第1話.txt", "one").file(TITLE + "第2話.txt", "two").file(TITLE + "第3話.txt", "three").bytes(), "a.zip"));
    }

    @Test
    public void threeEqualLongNames() throws Exception {
        String name = "n".repeat(251) + ".txt";
        allDiffer(3, names(new MadeZip().file(name, "one").file(name, "two").file(name, "three").bytes(), "a.zip"));
    }

    /** In a .tar, a name that comes again stands for a newer version of the same file. These are three files, and two of them vanished without a word. */
    @Test
    public void threeLongJapaneseNamesInATar() throws Exception {
        MadeTar t = new MadeTar();
        for (int i = 1; i <= 3; i++) {
            t.add('L', "././@LongLink", "", (TITLE + "第" + i + "話.txt\0").getBytes(StandardCharsets.UTF_8));
            t.file("short", "text " + i);
        }
        allDiffer(3, names(t.bytes(), "a.tar"));
    }

    /** Two folders with such names became one. In a .tar, the second 001.jpg took the place of the first. */
    @Test
    public void twoLongJapaneseFoldersInATar() throws Exception {
        MadeTar t = new MadeTar();
        for (int i = 1; i <= 2; i++) {
            t.add('L', "././@LongLink", "", (TITLE + "第" + i + "巻/001.jpg\0").getBytes(StandardCharsets.UTF_8));
            t.file("short", "picture " + i);
        }
        allDiffer(2, names(t.bytes(), "a.tar"));
    }

    // Counting up in steps of 4 GB to a size that the file only claims.

    /** The end says that the list is 4 GB in front of where it is, as in a .zip of more than 4 GB from a packer that only knows small numbers. */
    private static byte[] wrapped(MadeZip z) {
        byte[] zip = z.bytes();
        int end = zip.length - 22 - 20 - 56;
        long list = Feed.i64(zip, end + 48) - (1L << 32);
        for (int i = 0; i < 8; i++) zip[end + 48 + i] = (byte) (list >> 8 * i);
        return zip;
    }

    private static void ends(byte[] zip) throws Exception {
        try {
            Check.that(names(zip, "a.zip") != null, "it has a list");
        } catch (IOException e) {
            Check.that(true, "it may say that the archive is damaged");
        }
    }

    /** A file that claims to take almost 2^63 bytes. The place of the next one overflowed, so this had no end at all. */
    @Test
    public void aPackedSizeNear2To63() throws Exception {
        ends(wrapped(new MadeZip().large().claims(0, Long.MAX_VALUE - 40).file("a", "x").file("b", "y")));
    }

    /** The same with a file that claims to lie there. */
    @Test
    public void aPlaceNear2To63() throws Exception {
        ends(wrapped(new MadeZip().large().file("a", "x").at(Long.MAX_VALUE - 100).file("b", "y").at(0).file("c", "x")));
    }

    /** A thousand lines that claim the same. Each took two billion steps. */
    @Test
    public void aThousandPackedSizesNear2To63() throws Exception {
        MadeZip z = new MadeZip().large();
        for (int i = 0; i < 1000; i++) {
            z.claims(0, Long.MAX_VALUE);
            if (i > 0) z.at(0);
            z.file("f" + i, "x");
        }
        ends(z.bytes());
    }
}
