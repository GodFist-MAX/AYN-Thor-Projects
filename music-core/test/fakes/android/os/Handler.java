package android.os;

import java.util.ArrayList;
import java.util.List;

/** The main thread's queue. A test runs it with {@link #pass}, so nothing has to wait for a clock. */
public class Handler {
    private static final class Task {
        final Runnable run;
        final long at;

        Task(Runnable run, long at) {
            this.run = run;
            this.at = at;
        }
    }

    private static final List<Task> TASKS = new ArrayList<>();
    private static long now;

    public Handler(Looper looper) {
    }

    public boolean post(Runnable run) {
        return postDelayed(run, 0);
    }

    public boolean postDelayed(Runnable run, long ms) {
        synchronized (TASKS) {
            int i = TASKS.size();
            while (i > 0 && TASKS.get(i - 1).at > now + ms) i--;
            TASKS.add(i, new Task(run, now + ms));
        }
        return true;
    }

    public void removeCallbacks(Runnable run) {
        synchronized (TASKS) {
            TASKS.removeIf(t -> t.run == run);
        }
    }

    /** Lets this much time pass, and runs what is due. */
    public static void pass(long ms) {
        long until = now + ms;
        for (; ; ) {
            Task next;
            synchronized (TASKS) {
                next = TASKS.isEmpty() || TASKS.get(0).at > until ? null : TASKS.remove(0);
            }
            if (next == null) break;
            now = Math.max(now, next.at);
            next.run.run();
        }
        now = until;
    }
}
