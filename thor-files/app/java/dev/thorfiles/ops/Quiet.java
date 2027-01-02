package dev.thorfiles.ops;

import dev.thorfiles.app.Jobs;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.util.ArrayList;
import java.util.List;

/** The quiet work that rules ask the queue for, in the words of {@link Jobs}. */
public final class Quiet {
    private Quiet() {
    }

    public static List<Jobs.Done> quietly(Ops ops, List<Jobs.Step> steps, boolean move, boolean keepBoth, Jobs.Progress p, Stop stop) throws StoppedException {
        List<Way> ways = new ArrayList<>();
        for (Jobs.Step s : steps) {
            Way w = Way.of(s.from.source.id(), s.from.path).like(s.item);
            ways.add(s.to == null ? w : w.to(s.to.source.id(), s.to.path));
        }
        List<Ops.Result> results = ops.quietly(ways, move, keepBoth ? Choice.KEEP_BOTH : Choice.SKIP, p::done, stop);
        List<Jobs.Done> all = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) all.add(done(steps.get(i), results.get(i)));
        return all;
    }

    private static Jobs.Done done(Jobs.Step s, Ops.Result r) {
        Jobs.Done d = new Jobs.Done(s, s.to == null || r.to == null ? null : new Spot(s.to.source, r.to), Phrases.why(r));
        d.open = r.open;
        d.trashed = s.to == null ? Receipt.of(r, s.item) : null;
        return d;
    }
}
