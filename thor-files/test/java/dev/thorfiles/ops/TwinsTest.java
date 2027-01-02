package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;

/**
 * Several files at the same time that want the same name at the target. None of them may get lost. -Dtest.rounds=300 tries
 * more orders in which the threads can take turns.
 */
public final class TwinsTest {
    private static void rounds(boolean move, boolean noCase) throws Exception {
        Lab.each(Lab.number("test.rounds", 60), round -> {
            World w = new World(4);
            w.user = q -> Choice.KEEP_BOTH;
            w.all = true;
            w.b.noCase = noCase;
            w.b.folder("/out");
            List<String> picked = new ArrayList<>();
            TreeSet<String> all = new TreeSet<>();
            for (int i = 0; i < 6; i++) {
                String[] two = noCase ? new String[] {"/in/X" + i + ".TXT", "/in/x" + i + ".txt"} : new String[] {"/one/x" + i + ".txt", "/two/x" + i + ".txt"};
                for (String p : two) {
                    w.a.file(p, "content of " + p, 50_000);
                    picked.add(p);
                    all.add("content of " + p);
                }
            }
            // The threads take turns in another order in each round.
            Random random = new Random(round);
            for (int point = 1; point < 1000; point++) {
                int wait = random.nextInt(8);
                w.script.at(point, () -> {
                    try {
                        if (wait < 3) Thread.sleep(wait);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            Job job = move ? w.ops.move(w.a.id(), picked, w.b.id(), "/out") : w.ops.copy(w.a.id(), picked, w.b.id(), "/out");
            w.rest();
            Check.same(all, w.contents(), "what is there in round " + round + World.story(job));
            if (!move) for (String p : all) Check.that(w.files().contains("/out/") && copies(w, p) == 2, p + " arrived, or the job says that it didn't, in round " + round + World.story(job));
            w.close();
        });
    }

    private static long copies(World w, String text) {
        return w.tree().values().stream().filter(t -> t.startsWith(text + " @")).count();
    }

    @Test(seconds = 300)
    public void sameNamesFromTwoFoldersMoved() throws Exception {
        rounds(true, false);
    }

    @Test(seconds = 300)
    public void sameNamesFromTwoFoldersCopied() throws Exception {
        rounds(false, false);
    }

    @Test(seconds = 300)
    public void namesThatOnlyDifferInTheirCaseMoved() throws Exception {
        rounds(true, true);
    }

    @Test(seconds = 300)
    public void namesThatOnlyDifferInTheirCaseCopied() throws Exception {
        rounds(false, true);
    }
}
