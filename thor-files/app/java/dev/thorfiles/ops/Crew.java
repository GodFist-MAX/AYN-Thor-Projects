package dev.thorfiles.ops;

import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.ArrayDeque;

/** Threads that copy small files next to each other. With only one, everything happens in order on the caller's own thread. */
final class Crew implements AutoCloseable {
    interface Task {
        void run() throws IOException;
    }

    private final ArrayDeque<Task> queue = new ArrayDeque<>();
    private final Thread[] threads;
    private int busy;
    private boolean over;
    private Throwable failure;

    Crew(String name, int size) {
        threads = new Thread[size > 1 ? size : 0];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(this::work, name + "-" + i);
            threads[i].setDaemon(true);
            threads[i].start();
        }
    }

    /** Hands over a small task, or does it right here. Throws what has stopped one of the threads. */
    void take(boolean small, Task t) throws IOException {
        if (!small || threads.length == 0) {
            check();
            t.run();
            return;
        }
        synchronized (this) {
            while (queue.size() >= threads.length * 2 && failure == null) pause();
            check();
            queue.add(t);
            notifyAll();
        }
    }

    /** Waits until everything is done. */
    synchronized void finish() throws IOException {
        while ((busy > 0 || !queue.isEmpty()) && failure == null) pause();
        check();
    }

    private void pause() throws IOException {
        try {
            wait();
        } catch (InterruptedException e) {
            throw new StoppedException();
        }
    }

    private synchronized void check() throws IOException {
        if (failure instanceof IOException) throw (IOException) failure;
        if (failure instanceof Error) throw (Error) failure;
        if (failure != null) throw (RuntimeException) failure;
    }

    private void work() {
        while (true) {
            Task t;
            synchronized (this) {
                while (queue.isEmpty() && !over) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (over) return;
                t = queue.poll();
                busy++;
                notifyAll();
            }
            Throwable bad = null;
            try {
                t.run();
            } catch (Throwable x) {
                bad = x;
            }
            synchronized (this) {
                busy--;
                if (bad != null) {
                    if (failure == null) failure = bad;
                    over = true;
                }
                notifyAll();
            }
        }
    }

    /** Waits for what is being written at this moment, so that whoever cleans up finds no thread at work. */
    @Override
    public void close() {
        synchronized (this) {
            over = true;
            notifyAll();
        }
        boolean interrupted = false;
        for (Thread t : threads) {
            while (t.isAlive()) {
                try {
                    t.join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
