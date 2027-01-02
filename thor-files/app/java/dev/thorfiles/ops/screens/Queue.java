package dev.thorfiles.ops.screens;

import dev.thorfiles.app.Jobs;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ops.Choice;
import dev.thorfiles.ops.Errand;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ops.Problem;
import dev.thorfiles.ops.Way;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Texts;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The engine as the other parts see it. */
public final class Queue implements Jobs {
    @Override
    public void copy(FileSource from, List<String> paths, FileSource to, String folder) {
        Hub.ops().copy(from.id(), paths, to.id(), folder);
    }

    @Override
    public void move(FileSource from, List<String> paths, FileSource to, String folder) {
        Hub.ops().move(from.id(), paths, to.id(), folder);
    }

    @Override
    public void trash(FileSource from, List<String> paths) {
        Runnable go = () -> Hub.ops().trash(from.id(), paths);
        // Where nothing can be brought back, the job itself asks.
        if (!Hub.prefs().is(Hub.ASK, false) || !from.can().contains(Can.MOVE) || from.can().contains(Can.TRASH)) {
            go.run();
            return;
        }
        String what = paths.size() == 1 ? "“" + FilePath.name(paths.get(0)) + "”" : Texts.count(paths.size(), "item", "items");
        new Ask("Move " + what + " into the trash?").icon(Icons.TRASH).main("Move into the trash", go).cancel("Cancel").show();
    }

    @Override
    public void rename(FileSource source, String path) {
        NameBox.rename(new Spot(source, path), null);
    }

    @Override
    public List<Done> quietly(List<Step> steps, boolean move, boolean keepBoth, Progress p, Stop stop) throws StoppedException {
        List<Way> ways = new ArrayList<>();
        for (Step s : steps) {
            Way w = Way.of(s.from.source.id(), s.from.path).like(s.item);
            ways.add(s.to == null ? w : w.to(s.to.source.id(), s.to.path));
        }
        List<Ops.Result> results = Hub.ops().quietly(ways, move, keepBoth ? Choice.KEEP_BOTH : Choice.SKIP, p::done, stop);
        List<Done> all = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) all.add(done(steps.get(i), results.get(i)));
        return all;
    }

    private static Done done(Step s, Ops.Result r) {
        Spot at = s.to != null && r.done && r.to != null ? new Spot(s.to.source, r.to) : null;
        boolean fine = r.done && (r.why == null || r.why.note());
        return new Done(s, at, fine ? null : r.why == null ? "Something with this name is already there." : Phrases.why(r));
    }

    @Override
    public void start(String title, Job job) {
        Hub.ops().work(title, Collections.emptyList(), Collections.emptyList(), report -> job.run(new Told(report), report.stop()));
    }

    /** The progress of another part's work. It gives sums, and the engine wants to know what has come since the last time. */
    private static final class Told implements Progress {
        private final Errand.Report report;
        private long bytes, files;

        Told(Errand.Report report) {
            this.report = report;
        }

        @Override
        public void total(long allBytes, long allFiles) {
            report.total((int) Math.min(Integer.MAX_VALUE, Math.max(0, allFiles)), Math.max(0, allBytes));
            rest();
        }

        @Override
        public void done(long doneBytes, long doneFiles) {
            synchronized (this) {
                if (doneBytes >= 0) {
                    report.moved(doneBytes - bytes);
                    bytes = doneBytes;
                }
                if (doneFiles >= 0) {
                    report.done((int) (doneFiles - files));
                    files = doneFiles;
                }
            }
            rest();
        }

        @Override
        public void now(String what) {
            report.begin(what, -1);
            rest();
        }

        @Override
        public void problem(Spot file, String why) {
            report.problem(Problem.Why.OTHER, file.source.id(), file.path, why);
        }

        /** Here a pause begins. A stop comes to the job through its own {@link Stop}. */
        private void rest() {
            try {
                report.rest();
            } catch (IOException e) {
                // Stopped.
            }
        }
    }
}
