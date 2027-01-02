package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Stop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Written for the review: many files of a folder get new names at once, in chains and in circles, all of them free in the
 * end. Each file has to get its name without a question, also when the app ends in the middle, and its old one with Undo.
 */
public final class ReviewRenameTest {
    private static final String[] NAMES = {"a", "b", "c", "d", "A", "B", "a (1)", "b (1)", "a (2)", "A (1)"};

    private static final Map<String, Integer> KINDS = Collections.synchronizedMap(new TreeMap<>());

    private final int count = Integer.getInteger("review.count", 400);
    private final long seed = Long.getLong("review.seed", 1);

    @Test
    public void smallAndCapitalAreTheSame() throws Exception {
        run(true, false);
    }

    @Test
    public void smallAndCapitalAreTwo() throws Exception {
        run(false, false);
    }

    @Test
    public void smallAndCapitalAreTheSameAndTheAppEnds() throws Exception {
        run(true, true);
    }

    @Test
    public void smallAndCapitalAreTwoAndTheAppEnds() throws Exception {
        run(false, true);
    }

    /** Three photos have their numbers from last time, one is new, and the newest stands first in the list. */
    @Test
    public void photosGetNewNumbers() throws Exception {
        World w = new World();
        try {
            w.a.noCase = true;
            List<FileItem> items = new ArrayList<>();
            Set<String> there = new HashSet<>();
            String[] newestFirst = {"IMG_4711.jpg", "Trip (3).jpg", "Trip (2).jpg", "Trip (1).jpg"};
            for (int i = 0; i < newestFirst.length; i++) {
                String path = "/Pictures/" + newestFirst[i];
                w.a.file(path, "photo " + (4 - i), 9000 - 1000 * i);
                items.add(new FileItem(path, false, false, 7, 9000 - 1000 * i));
                there.add(newestFirst[i]);
            }
            BatchRename rules = new BatchRename();
            rules.pattern = "Trip (" + BatchRename.NUMBER + ")";
            rules.digits = 1;
            Map<String, String> names = rules.work(items, Collections.singletonMap("/Pictures", there), Stop.NEVER).paths();
            w.ops.rename(w.a.id(), names);
            w.rest();
            Check.same("a/Pictures/Trip (1).jpg=photo 4, a/Pictures/Trip (2).jpg=photo 3, a/Pictures/Trip (3).jpg=photo 2, a/Pictures/Trip (4).jpg=photo 1", w.files());
        } finally {
            w.close();
        }
    }

    private void run(boolean noCase, boolean crash) throws Exception {
        List<String> wrong = new ArrayList<>();
        int bad = 0;
        KINDS.clear();
        for (long s = seed; s < seed + count; s++) {
            String w = scene(new Random(s), noCase, crash);
            if (w == null) continue;
            bad++;
            if (wrong.size() < 4 && w.contains(System.getProperty("review.kind", ""))) wrong.add("seed " + s + ": " + w);
        }
        if (bad > 0) throw new AssertionError(bad + " of " + count + " are wrong: " + KINDS + "\n" + String.join("\n\n", wrong));
    }

    private static String key(String name, boolean noCase) {
        return noCase ? name.toLowerCase(Locale.ROOT) : name;
    }

    private static String scene(Random r, boolean noCase, boolean crash) throws Exception {
        World w = new World();
        try {
            w.a.noCase = noCase;
            List<String> free = new ArrayList<>();
            Collections.addAll(free, NAMES);
            Collections.shuffle(free, r);
            Map<String, String> there = new LinkedHashMap<>();
            Set<String> used = new HashSet<>();
            for (String n : free) {
                if (there.size() < 2 + r.nextInt(4) && used.add(key(n, noCase))) {
                    there.put(n, "was " + n);
                    w.a.file("/r/" + n, "was " + n, 1000);
                }
            }
            // Some of them change, each to a name that is free in the end.
            List<String> some = new ArrayList<>(there.keySet());
            Collections.shuffle(some, r);
            some = some.subList(0, 1 + r.nextInt(some.size()));
            Set<String> taken = new HashSet<>();
            for (String n : there.keySet()) if (!some.contains(n)) taken.add(key(n, noCase));
            Map<String, String> names = new LinkedHashMap<>(), wanted = new TreeMap<>();
            for (String n : there.keySet()) if (!some.contains(n)) wanted.put("a/r/" + n, "was " + n);
            for (String n : some) {
                List<String> may = new ArrayList<>();
                // Mostly names that others have at the moment.
                for (String m : NAMES) if (!taken.contains(key(m, noCase)) && (there.containsKey(m) || r.nextInt(3) == 0)) may.add(m);
                if (may.isEmpty()) for (String m : NAMES) if (!taken.contains(key(m, noCase))) may.add(m);
                String to = may.get(r.nextInt(may.size()));
                taken.add(key(to, noCase));
                names.put("/r/" + n, "/r/" + to);
                wanted.put("a/r/" + to, "was " + n);
            }
            w.user = q -> Choice.SKIP;
            String before = w.files();
            if (crash) w.crashAt(1 + r.nextInt(40));
            Job j = w.ops.rename(w.a.id(), names);
            w.rest();
            String in = "";
            if (crash && !w.script.dead()) return null; // It was done before that.
            if (w.script.dead()) {
                w.restart();
                in = "\nafter the app ended: " + w.files();
                List<Job> open = new ArrayList<>();
                for (Job x : w.ops.jobs()) if (x.canGoOn()) open.add(x);
                for (Job x : open) w.ops.goOn(x);
                w.rest();
                j = w.ops.jobs().isEmpty() ? null : w.ops.jobs().get(0);
                if (j == null || j.kind != Job.Kind.RENAME) return null; // It hadn't begun.
            }
            List<String> all = new ArrayList<>();
            for (Map.Entry<String, String> e : wanted.entrySet()) all.add(e.getKey() + "=" + e.getValue());
            String want = String.join(", ", all), got = w.files();
            if (!want.equals(got) || !w.asked.isEmpty()) {
                // Lost: a content is nowhere. Mixed up: a file has the name that another one should have.
                String kind = "NUMBERED";
                for (Map.Entry<String, String> e : w.tree().entrySet()) {
                    String should = wanted.get(e.getKey());
                    if (should != null && !e.getValue().startsWith(should + " @")) kind = "MIXED UP";
                }
                for (String c : there.values()) if (!got.contains(c)) kind = "LOST";
                w.ops.undo(j);
                w.rest();
                kind += before.equals(w.files()) ? ", Undo is right " : ", Undo is WRONG: " + w.files() + " ";
                KINDS.merge(kind.replaceAll(": .*", ""), 1, Integer::sum);
                return kind + names + "\nbefore: " + before + in + "\nwanted: " + want + "\ngot:    " + got + "\nasked: " + asked(w) + World.story(w);
            }
            if (!j.canUndo()) return names.entrySet().stream().allMatch(e -> e.getKey().equals(e.getValue())) ? null : names + " can't be undone" + World.story(w);
            w.ops.undo(j);
            w.rest();
            if (!before.equals(w.files()) || !w.asked.isEmpty()) return names + "\nbefore: " + before + "\nand after Undo: " + w.files() + "\nasked: " + asked(w) + World.story(w);
            return null;
        } finally {
            w.close();
        }
    }

    private static String asked(World w) {
        StringBuilder b = new StringBuilder();
        for (Question q : w.asked) b.append(q.kind).append(' ').append(q.coming == null ? null : q.coming.item.path).append(" -> ").append(q.there == null ? null : q.there.item.path).append("; ");
        return b.toString();
    }
}
