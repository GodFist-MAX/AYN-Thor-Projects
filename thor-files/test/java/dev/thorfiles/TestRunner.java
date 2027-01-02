package dev.thorfiles;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs every {@link Test} in a folder of classes, or in the classes that a text file names:
 * TestRunner folder-or-file [part of a class or method name ...].
 */
public final class TestRunner {
    private TestRunner() {
    }

    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);
        List<String> wanted = Arrays.asList(args).subList(1, args.length);
        List<String> names = new ArrayList<>();
        if (root.isFile()) names.addAll(Files.readAllLines(root.toPath()));
        else collect(root, "", names);
        names.sort(Comparator.naturalOrder());
        int good = 0;
        List<String> bad = new ArrayList<>();
        ExecutorService runner = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "test");
            t.setDaemon(true);
            return t;
        });
        for (String name : names) {
            Class<?> c = Class.forName(name);
            Method[] methods = c.getDeclaredMethods();
            Arrays.sort(methods, Comparator.comparing(Method::getName));
            for (Method m : methods) {
                Test test = m.getAnnotation(Test.class);
                String title = name.substring("dev.thorfiles.".length()) + "." + m.getName();
                if (test == null || !wanted.isEmpty() && wanted.stream().noneMatch(title::contains)) continue;
                long t0 = System.nanoTime();
                Throwable why = run(runner, c, m, test.seconds());
                long ms = (System.nanoTime() - t0) / 1_000_000;
                Check.cleanUp();
                System.out.println((why == null ? "ok    " : "FAIL  ") + title + " (" + ms + " ms)");
                if (why == null) {
                    good++;
                } else {
                    bad.add(title + ": " + why);
                    why.printStackTrace(System.out);
                }
            }
        }
        System.out.println();
        for (String b : bad) System.out.println("FAIL  " + b);
        System.out.println(good + " passed, " + bad.size() + " failed");
        System.exit(bad.isEmpty() && good > 0 ? 0 : 1);
    }

    private static Throwable run(ExecutorService runner, Class<?> c, Method m, int seconds) {
        Future<?> f = runner.submit(() -> {
            m.setAccessible(true);
            m.invoke(c.getDeclaredConstructor().newInstance());
            return null;
        });
        try {
            f.get(seconds, TimeUnit.SECONDS);
            return null;
        } catch (TimeoutException e) {
            f.cancel(true);
            return new AssertionError("still running after " + seconds + " seconds");
        } catch (ExecutionException e) {
            Throwable t = e.getCause();
            return t instanceof InvocationTargetException ? t.getCause() : t;
        } catch (InterruptedException e) {
            return e;
        }
    }

    private static void collect(File folder, String pack, List<String> names) {
        File[] all = folder.listFiles();
        if (all == null) return;
        for (File f : all) {
            String n = f.getName();
            if (f.isDirectory()) collect(f, pack + n + ".", names);
            else if (n.endsWith("Test.class") && !n.equals("Test.class")) names.add(pack + n.substring(0, n.length() - 6));
        }
    }
}
