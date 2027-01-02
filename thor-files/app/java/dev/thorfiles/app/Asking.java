package dev.thorfiles.app;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/** Has the parts ask the user what a source needs to know. Two who wait for the same source share one question. */
final class Asking {
    private static final Map<String, List<Consumer<Boolean>>> OPEN = new HashMap<>();

    private Asking() {
    }

    static boolean canSolve(FileSource source, Throwable why) {
        if (!Obstacle.is(why)) return false;
        for (Spot s = new Spot(source, "/"); s != null; s = s.source.inside()) if (Registry.get().solver(s.source.id()) != null) return true;
        return false;
    }

    static void solve(FileSource source, SourceException why, Consumer<Boolean> done) {
        if (source.inside() == null) ask(source, why, done);
        else Work.run(stop -> Obstacle.find(source, why, stop), o -> ask(o.source, o.why, done), e -> done.accept(false));
    }

    private static void ask(FileSource source, SourceException why, Consumer<Boolean> done) {
        Solver solver = Registry.get().solver(source.id());
        if (solver == null) {
            Say.failed(why);
            done.accept(false);
            return;
        }
        List<Consumer<Boolean>> waiting = OPEN.get(source.id());
        if (waiting != null) {
            waiting.add(done);
            return;
        }
        List<Consumer<Boolean>> all = new ArrayList<>();
        all.add(done);
        OPEN.put(source.id(), all);
        solver.solve(source, why, ok -> Work.main(() -> {
            if (!OPEN.remove(source.id(), all)) return;
            for (Consumer<Boolean> c : all) c.accept(ok);
        }));
    }

    static boolean solve(FileSource source, SourceException why, Stop stop) throws StoppedException {
        if (Work.isMain()) throw new IllegalStateException("the main thread can't wait for an answer");
        Obstacle in = Obstacle.find(source, why, stop);
        CountDownLatch answered = new CountDownLatch(1);
        boolean[] yes = {false};
        Runnable end = answered::countDown;
        stop.onStop(end);
        Work.main(() -> ask(in.source, in.why, ok -> {
            yes[0] = ok;
            answered.countDown();
        }));
        try {
            answered.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            stop.forget(end);
        }
        stop.check();
        return yes[0];
    }
}
