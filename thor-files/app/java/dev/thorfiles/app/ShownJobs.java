package dev.thorfiles.app;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.List;

/** Tells the panes about every copy and move, whoever starts it, so that they can show where the files go. */
final class ShownJobs implements Jobs {
    private final Jobs real;

    ShownJobs(Jobs real) {
        this.real = real;
    }

    private static void show(FileSource from, List<String> paths, FileSource to, String folder) {
        Work.main(() -> Deck.home().fly(from, paths, to, folder));
    }

    @Override
    public void copy(FileSource from, List<String> paths, FileSource to, String folder) {
        show(from, paths, to, folder);
        real.copy(from, paths, to, folder);
    }

    @Override
    public void move(FileSource from, List<String> paths, FileSource to, String folder) {
        // First, because right after it the files may no longer be where they fly from.
        show(from, paths, to, folder);
        real.move(from, paths, to, folder);
    }

    @Override
    public void trash(FileSource from, List<String> paths) {
        real.trash(from, paths);
    }

    @Override
    public void rename(FileSource source, String path) {
        real.rename(source, path);
    }

    @Override
    public List<Done> quietly(List<Step> steps, boolean move, boolean keepBoth, Progress p, Stop stop) throws StoppedException {
        return real.quietly(steps, move, keepBoth, p, stop);
    }

    @Override
    public void start(String title, Job job) {
        real.start(title, job);
    }

    @Override
    public void restore(String trashed, Stop stop) throws IOException {
        real.restore(trashed, stop);
    }

    @Override
    public void tidy(Stop stop) throws StoppedException {
        real.tidy(stop);
    }
}
