package dev.crossbeat.core;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Runs every test and ends with 1 when one fails. A test is a method of one of these classes that isn't static or
 * private and takes nothing. Each gets an object of its own.
 */
public final class Tests {
    private static final List<Class<? extends Test>> CLASSES = Arrays.asList(TrackTest.class, PlayQueueTest.class,
            JsonStreamTest.class, TikTokLinkTest.class, TikTokImportTest.class, TikTokStoreTest.class, ClassifierTest.class,
            RadioTest.class, YouTubeTest.class, SongMatchTest.class, GoogleAccountTest.class, HttpTest.class,
            YouTubePlayerTest.class, ExtensionsTest.class, LrcTest.class, EncodingTest.class, TagsTest.class,
            LrclibTest.class, LyricsFinderTest.class, LanguagesTest.class, RomanizationTest.class, LyricsTranslatorTest.class,
            GoogleEngineTest.class);

    private Tests() {
    }

    /** @param args the music-core folder */
    public static void main(String[] args) throws Exception {
        Test.core = new File(args[0]);
        int passed = 0;
        List<String> failed = new ArrayList<>();
        for (Class<? extends Test> c : CLASSES) {
            Method[] methods = c.getDeclaredMethods();
            Arrays.sort(methods, Comparator.comparing(Method::getName));
            int before = passed;
            for (Method m : methods) {
                if (m.isSynthetic() || m.getParameterCount() > 0 || (m.getModifiers() & (Modifier.STATIC | Modifier.PRIVATE)) != 0) continue;
                String name = c.getSimpleName() + "." + m.getName();
                File dir = Files.createTempDirectory("music-core-test").toFile();
                try {
                    Test test = c.getDeclaredConstructor().newInstance();
                    test.dir = dir;
                    m.invoke(test);
                    passed++;
                } catch (InvocationTargetException e) {
                    failed.add(name);
                    System.out.println("FAILED " + name);
                    e.getCause().printStackTrace(System.out);
                } finally {
                    Thread.interrupted();
                    Disk.delete(dir);
                }
            }
            System.out.println(c.getSimpleName() + ": " + (passed - before) + " passed");
        }
        System.out.println(passed + " tests passed, " + failed.size() + " failed" + (failed.isEmpty() ? "" : ": " + String.join(", ", failed)));
        System.exit(failed.isEmpty() ? 0 : 1);
    }
}
