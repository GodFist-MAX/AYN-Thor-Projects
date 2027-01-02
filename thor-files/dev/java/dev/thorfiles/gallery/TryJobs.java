package dev.thorfiles.gallery;

import dev.thorfiles.app.Jobs;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.util.ArrayList;
import java.util.List;

/** Copies single files without any care, to try the panes before the real queue is there. */
final class TryJobs implements Jobs {
    private static void each(FileSource from, List<String> paths, FileSource to, String folder, boolean move) {
        Work.run(stop -> {
            for (String p : paths) {
                String goal = FilePath.join(folder, FilePath.name(p));
                if (move) from.move(p, goal, stop);
                else copy(from, p, to, goal, stop);
            }
            Events.changed(from.id(), FilePath.parent(paths.get(0)));
            Events.changed(to.id(), folder);
            return null;
        }, x -> Say.it((move ? "Moved " : "Copied ") + paths.size()), Say::failed);
    }

    private static void copy(FileSource from, String p, FileSource to, String goal, Stop stop) throws IOException {
        FileItem i = from.stat(p, stop);
        if (i.folder) {
            to.makeFolder(goal, stop);
            List<FileItem> in = new ArrayList<>();
            from.list(p, in::add, stop);
            for (FileItem c : in) copy(from, c.path, to, FilePath.join(goal, c.name), stop);
            return;
        }
        try (InputStream in = Channels.newInputStream(from.open(p, stop)); FileSink out = to.write(goal, i.size, false, stop)) {
            in.transferTo(out);
            out.commit();
        }
    }

    @Override
    public void copy(FileSource from, List<String> paths, FileSource to, String folder) {
        each(from, paths, to, folder, false);
    }

    @Override
    public void move(FileSource from, List<String> paths, FileSource to, String folder) {
        each(from, paths, to, folder, true);
    }

    @Override
    public void trash(FileSource from, List<String> paths) {
        Say.it("Not in the gallery.");
    }

    @Override
    public void rename(FileSource source, String path) {
        Say.it("Not in the gallery.");
    }

    @Override
    public List<Done> quietly(List<Step> steps, boolean move, boolean keepBoth, Progress p, Stop stop) {
        return new ArrayList<>();
    }

    @Override
    public void start(String title, Job job) {
        Say.it("Not in the gallery.");
    }

    @Override
    public void restore(String trashed, Stop stop) throws IOException {
        throw new SourceException(SourceException.Kind.UNSUPPORTED, "The gallery can't bring anything back from the trash.");
    }

    @Override
    public void tidy(Stop stop) {
    }
}
