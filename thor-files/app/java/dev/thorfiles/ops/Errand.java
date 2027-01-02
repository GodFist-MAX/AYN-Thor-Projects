package dev.thorfiles.ops;

import dev.thorfiles.fs.Stop;

import java.io.IOException;

/** Work of another part of the app, such as making an archive. It runs in the queue, on a thread of its own. */
public interface Errand {
    void run(Report report) throws IOException;

    /** What the work tells and asks while it runs. */
    interface Report {
        /** Hand it to every call that can hang. */
        Stop stop();

        /** Waits while the job is paused, and throws when it was stopped. Call it often. */
        void rest() throws IOException;

        void total(int items, long bytes);

        void begin(String path, long size);

        void moved(long bytes);

        void done(int items);

        /** An item that did not work out, while the rest goes on. The detail is a sentence for the user. */
        void problem(Problem.Why why, String source, String path, String detail);

        /** Files in this folder changed. */
        void changed(String source, String folder);

        /** Shows a question and waits for the answer. Throws when the user stops the job. */
        Choice ask(Question question) throws IOException;
    }
}
