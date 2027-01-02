package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;

/**
 * As in TwinsTest, several files want the same name at the same time. Here something has it already, or they come from two
 * jobs. Everything that was there before has to be somewhere afterwards, in the trash or out of it. ReviewRealNamesTest
 * shows the same with real files and without the waits. -Dtest.rounds=300 tries more orders.
 */
public final class ReviewTwinsTest {
    private interface Play {
        void with(World w) throws Exception;
    }

    /** Lets the threads take turns in another order in each round. */
    private static void shake(World w, int round) {
        Random random = new Random(round);
        for (int point = 1; point < 3000; point++) {
            int wait = random.nextInt(8);
            if (wait < 3) w.script.at(point, () -> {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
    }

    private static void rounds(Play before, Play jobs) throws Exception {
        int rounds = Lab.number("test.rounds", 60);
        List<String> bad = Collections.synchronizedList(new ArrayList<>());
        Lab.each(rounds, round -> {
            World w = new World(4);
            w.all = true;
            w.b.folder("/out");
            before.with(w);
            TreeSet<String> all = w.contents();
            shake(w, round);
            jobs.with(w);
            w.rest();
            TreeSet<String> missing = new TreeSet<>(all);
            missing.removeAll(w.contents());
            if (!missing.isEmpty()) bad.add("\nround " + round + ": lost " + missing + "\n" + w.files() + World.story(w));
            w.close();
        });
        Check.that(bad.isEmpty(), bad.size() + " of " + rounds + " rounds lost something." + (bad.isEmpty() ? "" : bad.get(0)));
    }

    private static List<String> twins() {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 6; i++) Collections.addAll(all, "/one/x" + i + ".txt", "/two/x" + i + ".txt");
        return all;
    }

    private static void twins(World w, boolean old) {
        int n = 0;
        for (String p : twins()) w.a.file(p, "content of " + p, 50_000 + 10_000 * n++);
        if (old) for (int i = 0; i < 6; i++) w.b.file("/out/x" + i + ".txt", "old " + i, 900_000 + 10_000 * i);
    }

    private static void replace(World w) {
        w.user = q -> q.forever ? Choice.KEEP_BOTH : Choice.REPLACE;
    }

    @Test(seconds = 300)
    public void twoReplaceTheSameFileCopied() throws Exception {
        rounds(w -> {
            replace(w);
            twins(w, true);
        }, w -> w.ops.copy(w.a.id(), twins(), w.b.id(), "/out"));
    }

    @Test(seconds = 300)
    public void twoReplaceTheSameFileMoved() throws Exception {
        rounds(w -> {
            replace(w);
            twins(w, true);
        }, w -> w.ops.move(w.a.id(), twins(), w.b.id(), "/out"));
    }

    @Test(seconds = 300)
    public void twoReplaceTheSameFileIntoItsOwnTrash() throws Exception {
        rounds(w -> {
            replace(w);
            w.b.can(Can.TRASH);
            twins(w, true);
        }, w -> w.ops.move(w.a.id(), twins(), w.b.id(), "/out"));
    }

    @Test(seconds = 300)
    public void twoCopiedByThePlaceItself() throws Exception {
        rounds(w -> {
            w.user = q -> Choice.KEEP_BOTH;
            w.a.can(Can.COPY_INSIDE).folder("/out");
            twins(w, false);
        }, w -> w.ops.copy(w.a.id(), twins(), w.a.id(), "/out"));
    }

    /** The user copies "x.txt", which gets a number, while a rule brings a file that has exactly this name. */
    @Test(seconds = 300)
    public void aRuleAndACopyWithTheSameNumberedName() throws Exception {
        rounds(w -> {
            w.user = q -> Choice.KEEP_BOTH;
            for (int i = 0; i < 6; i++) {
                w.a.file("/in/x" + i + ".txt", "from the user " + i, 50_000 + 10_000 * i).file("/rule/x" + i + " (1).txt", "from the rule " + i, 250_000 + 10_000 * i);
                w.b.file("/out/x" + i + ".txt", "old " + i, 900_000 + 10_000 * i);
            }
        }, w -> {
            List<String> user = new ArrayList<>();
            List<Way> rule = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                user.add("/in/x" + i + ".txt");
                rule.add(Way.of(w.a.id(), "/rule/x" + i + " (1).txt").to(w.b.id(), "/out/x" + i + " (1).txt"));
            }
            w.ops.move(w.a.id(), user, w.b.id(), "/out");
            w.ops.quietly(Job.Kind.MOVE, rule, Choice.KEEP_BOTH).startNow();
        });
    }

    /** Two jobs of which one only changes names, and the other one copies to where the names lead. */
    @Test(seconds = 300)
    public void aMoveOnOneDiskAndACopyWithTheSameNumberedName() throws Exception {
        rounds(w -> {
            w.user = q -> Choice.KEEP_BOTH;
            for (int i = 0; i < 6; i++) {
                w.b.file("/in/x" + i + ".txt", "moved " + i, 50_000 + 10_000 * i).file("/out/x" + i + ".txt", "old " + i, 900_000 + 10_000 * i);
                w.a.file("/rule/x" + i + " (1).txt", "copied " + i, 250_000 + 10_000 * i);
            }
        }, w -> {
            List<String> user = new ArrayList<>(), other = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                user.add("/in/x" + i + ".txt");
                other.add("/rule/x" + i + " (1).txt");
            }
            w.ops.move(w.b.id(), user, w.b.id(), "/out");
            w.ops.move(w.a.id(), other, w.b.id(), "/out").startNow();
        });
    }
}
