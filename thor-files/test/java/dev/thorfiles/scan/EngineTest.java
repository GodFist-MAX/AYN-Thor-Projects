package dev.thorfiles.scan;

import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;

/** What holds for all engines, whatever they are at. */
public final class EngineTest {
    private static final Runnable NOTHING = () -> { };

    private static void await(String what, Callable<Boolean> done) throws Exception {
        for (long end = System.nanoTime() + 20_000_000_000L; !done.call(); Thread.sleep(0, 100_000)) {
            if (System.nanoTime() > end) throw new AssertionError("never: " + what);
        }
    }

    private static boolean isFree(Place p) {
        return p.busy.get() == 0 && p.atOnce.get() == 0 && p.channels.get() == 0;
    }

    private static Place place() {
        Place p = new Place("engine", Can.PRIVATE, Can.WATCH, Can.SPACE);
        p.fill("/left", 1, 3, 3, 100);
        p.fill("/right", 1, 3, 3, 100);
        return p;
    }

    private static Engine begin(Place p, int which) {
        if (which == 0) {
            FolderSizes s = new FolderSizes();
            s.show(p, "/", x -> { });
            return s;
        }
        if (which == 1) {
            Search s = new Search(Collections.singletonList(p.spot("/")), null, NOTHING);
            s.start();
            s.ask(Query.ALL.inside("anything"));
            return s;
        }
        if (which == 2) {
            Analysis a = new Analysis(Collections.singletonList(p.spot("/")), null, NOTHING);
            a.start();
            return a;
        }
        Compare c = new Compare(p.spot("/left"), p.spot("/right"), true, true, null, NOTHING);
        c.start();
        c.show(EnumSet.allOf(Compare.State.class));
        return c;
    }

    /** Locked, taken out, at rest or closed: the source is given back at once, so that a card can go and a vault is shut. */
    @Test(seconds = 240)
    public void givesItsSourcesBackAtAnyMoment() throws Exception {
        Random random = new Random(11);
        List<Engine> all = new ArrayList<>();
        for (int i = 0; i < 2400; i++) {
            Place p = place();
            int which = i % 4, how = random.nextInt(4);
            Engine e = begin(p, which);
            all.add(e);
            for (long until = System.nanoTime() + random.nextInt(1_500_000); System.nanoTime() < until; ) Thread.onSpinWait();
            if (how == 0) Events.locked(p.id());
            else if (how == 1) e.leave(p.id());
            else if (how == 2) e.rest(true);
            else e.close();
            String round = "round " + i + ", engine " + which + ", way " + how;
            await("nothing works with it, " + round, () -> isFree(p));
            if (how == 2 && random.nextBoolean()) {
                e.rest(false);
                e.rest(true);
                await("nor after another rest, " + round, () -> isFree(p));
            }
            e.close();
            await("nothing watches it, " + round, () -> isFree(p) && p.watched().isEmpty());
        }
    }
}
