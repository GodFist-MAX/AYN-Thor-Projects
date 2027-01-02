package dev.thorfiles.ui;

import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Work that must not hold up the screen, and the way back to the main thread. */
public final class Work {
    public interface Task<T> {
        T run(Stop stop) throws Exception;
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> new Thread(() -> {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "work"));

    private Work() {
    }

    /**
     * Runs the task in the background, then done or failed on the main thread. Once the returned switch is pressed on
     * the main thread, neither of them runs any more.
     */
    public static <T> StopSwitch run(Task<T> task, Consumer<T> done, Consumer<Exception> failed) {
        StopSwitch stop = new StopSwitch();
        POOL.execute(() -> {
            try {
                T result = task.run(stop);
                main(() -> {
                    if (!stop.stopped()) done.accept(result);
                });
            } catch (StoppedException e) {
                // Nobody waits for it.
            } catch (Exception e) {
                fail(stop, failed, e);
            } catch (OutOfMemoryError | StackOverflowError | LinkageError e) {
                // A file that was made to be harmful, or a build that lacks something. The app itself is fine.
                fail(stop, failed, new IOException(e instanceof LinkageError ? "This build can't do that." : "There isn't enough memory for that.", e));
            }
        });
        return stop;
    }

    private static void fail(Stop stop, Consumer<Exception> failed, Exception e) {
        main(() -> {
            if (!stop.stopped()) failed.accept(e);
        });
    }

    /** Runs something in the background that nobody waits for. */
    public static void run(Runnable r) {
        POOL.execute(r);
    }

    public static boolean isMain() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    /** Runs on the main thread: right away if this is it, otherwise soon. */
    public static void main(Runnable r) {
        if (isMain()) r.run();
        else MAIN.post(r);
    }

    public static void later(long milliseconds, Runnable r) {
        MAIN.postDelayed(r, milliseconds);
    }

    /** Takes a {@link #later} back. */
    public static void never(Runnable r) {
        MAIN.removeCallbacks(r);
    }
}
