package dev.thorfiles.app;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.List;

/**
 * The queue for everything that changes files. All calls return at once. The queue asks its own questions, shows its
 * progress, and says which folders have changed.
 */
public interface Jobs {
    /** Long work of a part, with the progress, pause, cancel and notification that a copy has. */
    interface Job {
        void run(Progress p, Stop stop) throws IOException;
    }

    interface Progress {
        /** How much there is to do. -1 for what isn't known. */
        void total(long bytes, long files);

        /** How much is done so far. */
        void done(long bytes, long files);

        /** What it is working on, such as a file's name. */
        void now(String what);

        /** This one is left out, and the rest goes on. Why is one sentence for the user. The queue shows them all at the end. */
        default void problem(Spot file, String why) {
        }
    }

    /**
     * Copies files and folders into a folder of any source, in the order of the list, and what is in a folder in the order
     * in which its source lists it. A target folder that isn't there yet is made, and undo takes it away again.
     */
    void copy(FileSource from, List<String> paths, FileSource to, String folder);

    void move(FileSource from, List<String> paths, FileSource to, String folder);

    /** Into the trash, or for good where there is none, after a question. */
    void trash(FileSource from, List<String> paths);

    /** Asks for the new name. */
    void rename(FileSource source, String path);

    /**
     * What {@link #quietly} does with one file: it goes from there to exactly this path. Without a "to", it goes into the
     * trash, and where there is none, it stays as it is.
     */
    final class Step {
        public final Spot from, to;
        /** The file as it was when somebody decided this. If its size or time is different now, it stays as it is. */
        public final FileItem item;

        public Step(Spot from, FileItem item, Spot to) {
            this.from = from;
            this.item = item;
            this.to = to;
        }
    }

    /** What became of a {@link Step}. */
    final class Done {
        public final Step step;
        /** Where the file is now, which can have another name. Null if nothing happened with it, and for one in the trash. */
        public final Spot at;
        /**
         * A place went away in the middle of this step, so nobody knows yet where the file is, and it can be whole at both
         * ends. {@link #tidy} leaves it at one of them once the place is back. Until then, {@link #at} is null.
         */
        public boolean open;
        /** Why nothing happened, or what is left to say, in one sentence for the user. Null if it worked. */
        public final String why;
        /** For a file that is in the trash now: the text with which {@link #restore} brings it back. Null if only the place's own app can do that. */
        public String trashed;

        public Done(Step step, Spot at, String why) {
            this.step = step;
            this.at = at;
            this.why = why;
        }
    }

    /**
     * For rules: copies or moves single files without a question, on the thread that calls it, also while no activity
     * exists. Nothing is ever replaced. If something has the name already, the file stays where it is, or with keepBoth it
     * gets another name. Missing folders are made. It doesn't count as the user's last step, so undo leaves it alone: the
     * caller keeps the results and can send the files back with the steps the other way round.
     *
     * <p>A step without a "to" puts its file into the trash, also without a question, and only if the file is still as in
     * the step. Nothing is deleted for good: where there is no trash, the file stays, and {@link Done#why} says so.
     *
     * <p>A job from {@link #start} can call this from its own work, as often as it likes. It then doesn't wait for a turn,
     * because the job has one already, and it pauses and stops with that job. What it reports to p counts from 0 in each
     * call. While the app doesn't show, Android allows no foreground service, and this goes on without one.
     */
    List<Done> quietly(List<Step> steps, boolean move, boolean keepBoth, Progress p, Stop stop) throws StoppedException;

    /**
     * The title says what it does, without names from a private source, because it shows on the lock screen. When the job
     * ends well and left nothing out, the queue says nothing: the part knows best what came out of it.
     */
    void start(String title, Job job);

    /**
     * Brings a file back that {@link #quietly} has put into the trash, to where it was. The text is {@link Done#trashed}. It
     * never replaces anything: EXISTS. If the file isn't in the trash any more: NOT_FOUND.
     */
    void restore(String trashed, Stop stop) throws IOException;

    /**
     * Cleans up after every step that is {@link Done#open}, also from before a restart, as far as the places are back, and
     * waits for that. Whoever has such a step calls this before looking where its file is.
     */
    void tidy(Stop stop) throws StoppedException;
}
