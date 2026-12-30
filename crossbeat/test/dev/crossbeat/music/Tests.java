package dev.crossbeat.music;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Runs every test and ends with 1 when one fails. A test is a method that one of these classes adds, and that isn't
 * static or private and takes nothing. Each gets an object of its own.
 */
public final class Tests {
    private static final List<Class<? extends Test>> CLASSES = Arrays.asList(ToneTest.class, BackdropTest.class,
            LibraryTest.class, NavTest.class, TextsTest.class, ArtTest.class, ExtensionFilesTest.class, PlaybackTest.class,
            VersesTest.class, SongbookTest.class, SplitTest.class);

    private Tests() {}

    public static void main(String[] args) {
        try {
            System.exit(run() ? 0 : 1);
        } catch (Throwable e) {
            // The app's own threads would keep a run alive that broke off.
            e.printStackTrace(System.out);
            System.exit(1);
        }
    }

    private static boolean run() throws Exception {
        int passed = 0;
        List<String> failed = new ArrayList<>();
        for (Class<? extends Test> c : CLASSES) {
            Method[] methods = c.getDeclaredMethods();
            Arrays.sort(methods, Comparator.comparing(Method::getName));
            int before = passed;
            for (Method m : methods) {
                if (m.isSynthetic() || m.getParameterCount() > 0 || m.getName().equals("end")
                        || (m.getModifiers() & (Modifier.STATIC | Modifier.PRIVATE)) != 0) continue;
                String name = c.getSimpleName() + "." + m.getName();
                Path dir = Files.createTempDirectory("crossbeat-test");
                Test test = c.getDeclaredConstructor().newInstance();
                test.dir = dir.toFile();
                try {
                    m.invoke(test);
                    passed++;
                } catch (InvocationTargetException e) {
                    failed.add(name);
                    System.out.println("FAILED " + name);
                    e.getCause().printStackTrace(System.out);
                } finally {
                    test.end();
                    delete(dir);
                }
            }
            System.out.println(c.getSimpleName() + ": " + (passed - before) + " passed");
        }
        System.out.println(passed + " tests passed, " + failed.size() + " failed" + (failed.isEmpty() ? "" : ": " + String.join(", ", failed)));
        return failed.isEmpty();
    }

    private static void delete(Path dir) throws IOException {
        List<File> all;
        try (Stream<Path> files = Files.walk(dir)) {
            all = files.map(Path::toFile).collect(Collectors.toList());
        }
        for (int i = all.size() - 1; i >= 0; i--) all.get(i).delete();
    }
}
