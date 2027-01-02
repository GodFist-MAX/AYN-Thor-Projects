package dev.thorfiles.ops;

import dev.thorfiles.Check;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** What the tests of this part share: folders of the app's own, many cases side by side, and a switch for large numbers. */
final class Lab {
    static final boolean ANDROID = "Dalvik".equals(System.getProperty("java.vm.name"));
    private static final int SIDE_BY_SIDE = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()));

    interface Each {
        void at(int i) throws Exception;
    }

    private Lab() {
    }

    /**
     * A new folder for what the app keeps for itself. Inside Android it isn't in the shared storage, where the app never has
     * its log and where each flush takes several times as long. Whoever asks for it there gives it to {@link #drop}.
     */
    static File own() {
        if (!ANDROID) return Check.folder();
        try {
            return Files.createTempDirectory(new File(System.getProperty("test.files")).getParentFile().toPath(), "own").toFile();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void drop(File own) {
        if (!ANDROID) return;
        File[] all = own.listFiles();
        if (all != null) for (File f : all) drop(f);
        own.delete();
    }

    /** Runs it for 0 to n - 1, several at the same time, because each has a world of its own. The first failure ends it. */
    static void each(int n, Each body) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(SIDE_BY_SIDE);
        try {
            CompletionService<Void> done = new ExecutorCompletionService<>(pool);
            for (int i = 0; i < n; i++) {
                int at = i;
                done.submit(() -> {
                    body.at(at);
                    return null;
                });
            }
            for (int i = 0; i < n; i++) done.take().get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error) throw (Error) e.getCause();
            throw (Exception) e.getCause();
        } finally {
            pool.shutdownNow();
        }
    }

    /** A number that can be made larger: with -Dtest.many=100000 on a computer, or "setprop debug.test.many 100000" inside Android. */
    static int number(String name, int normal) throws IOException {
        if (!ANDROID) return Integer.getInteger(name, normal);
        Process p = new ProcessBuilder("getprop", "debug." + name).start();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String s = r.readLine();
            return s == null || s.trim().isEmpty() ? normal : Integer.parseInt(s.trim());
        }
    }
}
