package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

/** Several small files are copied at the same time, and something stops them all at some moment that is never quite the same. */
public final class SeveralAtOnceTest {
    private interface Trouble {
        void at(World w, int point);
    }

    private static void everywhere(String what, Trouble trouble) throws Exception {
        for (Cases.Case c : Cases.copying()) {
            for (int point = 1; point <= c.points + 2; point++) {
                for (int way = 0; way < 2; way++) {
                    String when = c.name + ", " + what + " at point " + point + " of " + c.points + ", way " + way;
                    World w = c.world(4);
                    trouble.at(w, point);
                    Job job = c.start(w);
                    w.rest();
                    w.a.offline = w.b.offline = false;
                    w.ops.poke();
                    w.restart();
                    c.whole(w, when);
                    job = w.ops.job(job.id);
                    if (way == 0 && job != null && job.canGoOn()) {
                        w.ops.goOn(job);
                        w.rest();
                        Check.same(Job.State.DONE, job.state(), when + " and going on" + World.story(w));
                        c.as(c.after, w, when + " and going on");
                    }
                    c.takeBack(w, when + " and undo");
                    w.close();
                }
            }
        }
    }

    @Test(seconds = 300)
    public void crash() throws Exception {
        everywhere("a crash", World::crashAt);
    }

    @Test(seconds = 300)
    public void pulledCard() throws Exception {
        everywhere("a pulled card", (w, point) -> {
            w.ops.options.patience = -1;
            w.script.at(point, () -> w.b.offline = true);
        });
    }

    @Test(seconds = 300)
    public void stop() throws Exception {
        everywhere("a stop", (w, point) -> w.script.at(point, () -> w.ops.jobs().get(0).stop()));
    }
}
