package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceContract;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Every kind of work on a small tree, with what it looks like before and after, for tests in which something goes wrong. */
final class Cases {
    interface Setup {
        void make(World w);
    }

    interface Action {
        Job start(World w);
    }

    /** One kind of work that went well. */
    static final class Case {
        final String name;
        private final Setup setup;
        private final Action action;
        final boolean canUndo;
        /** An undo makes everything anew from the copies, and what the place has in its own trash stays there. */
        private boolean leaves;
        Map<String, String> before, after;
        /** Every content that may not get lost. */
        TreeSet<String> contents;
        int points;

        private Case(String name, boolean canUndo, Setup setup, Action action) {
            this.name = name;
            this.canUndo = canUndo;
            this.setup = setup;
            this.action = action;
        }

        World world() {
            return world(1);
        }

        World world(int threads) {
            World w = new World(threads);
            setup.make(w);
            return w;
        }

        Job start(World w) {
            return action.start(w);
        }

        /** What is true whenever nobody works: each file is as it was before or as it will be, and nothing is missing or half written. */
        void whole(World w, String when) {
            Check.that(w.parts().isEmpty(), when + ": unfinished files: " + w.parts() + World.story(w));
            for (Map.Entry<String, String> e : w.tree().entrySet()) {
                String path = e.getKey(), now = e.getValue();
                if (now.equals(before.get(path)) || now.equals(after.get(path))) continue;
                boolean aside = FilePath.name(path).contains(" (") && (before.containsValue(now) || after.containsValue(now));
                Check.that(aside, when + ": " + path + " is " + now + World.story(w));
            }
            TreeSet<String> missing = new TreeSet<>(contents);
            missing.removeAll(w.contents());
            Check.that(missing.isEmpty(), when + ": lost " + missing + World.story(w));
        }

        /** What a lost connection has left in the trash of the place itself can't come back, and the user was told. */
        private Map<String, String> without(TreeSet<String> lost) {
            Map<String, String> rest = new TreeMap<>(before);
            rest.keySet().removeIf(p -> lost.stream().anyMatch(l -> p.equals(l) || p.startsWith(l + "/")));
            return rest;
        }

        void as(Map<String, String> wanted, World w, String when) {
            if (!wanted.equals(w.tree())) Check.same(wanted, w.tree(), when + World.story(w));
        }

        /** Takes everything back, one job after the other, and looks whether all is as it was at first. */
        void takeBack(World w, String when) throws Exception {
            for (Job j; (j = w.ops.undoable()) != null; ) {
                Job undo = w.finish(w.ops.undo(j));
                Check.same(Job.State.DONE, undo.state(), when + World.story(w));
            }
            TreeSet<String> lost = w.lost();
            Set<String> damaged = w.damaged();
            Map<String, String> wanted = without(lost), now = w.tree();
            now.keySet().removeIf(p -> now.get(p).equals("folder") && !before.containsKey(p) && damaged.contains(p.substring(0, 1)));
            if (!wanted.equals(now)) Check.same(wanted, now, when + World.story(w));
            boolean clean = w.bin().isEmpty() && w.trash().stream().allMatch(p -> damaged.contains(p.substring(0, 1))) || !lost.isEmpty() || leaves || w.nameless();
            Check.that(clean, when + ": something stays in the trash: " + w.trash() + World.story(w));
        }

        private Case leaves() {
            leaves = true;
            return this;
        }

        private Case run() throws InterruptedException {
            World w = world();
            before = w.tree();
            TreeSet<String> had = w.contents();
            Job job = w.finish(start(w));
            Check.same(Job.State.DONE, job.state(), name + World.story(w));
            Check.same(0, job.failed(), name + ": failures");
            points = w.script.points();
            after = w.tree();
            // What is deleted for good is the only thing that may be gone.
            contents = w.contents();
            contents.retainAll(had);
            if (canUndo) Check.same(had, contents, name + ": what is still there");
            Check.same(Collections.emptyList(), w.parts(), name);
            Check.same(canUndo, job.canUndo(), name + ": can be undone");
            if (canUndo) {
                Job undo = w.finish(w.ops.undo(job));
                Check.same(0, undo.failed(), name + " and undo" + World.story(undo));
                as(before, w, name + " and undo");
                if (!leaves) Check.same(Collections.emptyList(), w.trash(), name + ": what stays in the trash");
                Job redo = w.finish(w.ops.undo(undo));
                as(after, w, name + ", undo and redo");
                w.finish(w.ops.undo(redo));
                as(before, w, name + ", undo, redo and undo");
            }
            w.close();
            return this;
        }
    }

    private static final byte[] BIG = SourceContract.bytes(600_000, 7), OTHER = SourceContract.bytes(300_000, 8);

    private Cases() {
    }

    /** A folder with everything in it that is special in some way. */
    private static void tree(World w) {
        w.a.file("/in/one.txt", "one", 1_000_000).file("/in/big.bin", BIG, 2_000_000).file("/in/empty", "", 3_000_000)
                .folder("/in/nothing").file("/in/sub/two.txt", "two", 4_000_000).file("/in/sub/deep/three.txt", "three", 5_000_000)
                .file("/other.txt", "other", 6_000_000).folder("/out");
        w.b.folder("/out");
    }

    /** The same, and some of it is at the target already. */
    private static void full(World w, MemorySource target) {
        tree(w);
        target.file("/out/in/one.txt", "old one", 7_000_000).file("/out/in/sub/two.txt", OTHER, 8_000_000)
                .file("/out/in/sub/mine.txt", "mine", 9_000_000).file("/out/other.txt", "old other", 9_500_000);
    }

    /** Somebody who replaces everything that can come back, and who never lets anything go for good. */
    static Choice replace(Question q) {
        switch (q.kind) {
            case EXISTS: return q.coming.item.folder && q.there.item.folder ? Choice.MERGE : q.forever ? Choice.KEEP_BOTH : Choice.REPLACE;
            case FOREVER: return Choice.STOP;
            default: return Choice.GO_ON;
        }
    }

    private static Choice both(Question q) {
        return q.kind == Question.Kind.EXISTS && !(q.coming.item.folder && q.there.item.folder) ? Choice.KEEP_BOTH : replace(q);
    }

    static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private static final List<String> BOTH = list("/in", "/other.txt");

    static Case copy() throws InterruptedException {
        return new Case("copy", true, Cases::tree, w -> w.ops.copy(w.a.id(), BOTH, w.b.id(), "/out")).run();
    }

    static Case copyOverOldFiles() throws InterruptedException {
        return new Case("copy over old files", true, w -> full(w, w.b), w -> w.ops.copy(w.a.id(), BOTH, w.b.id(), "/out")).run();
    }

    static Case copyBesideOldFiles() throws InterruptedException {
        return new Case("copy beside old files", true, w -> {
            full(w, w.a);
            w.user = Cases::both;
        }, w -> w.ops.copy(w.a.id(), BOTH, w.a.id(), "/out")).run();
    }

    static Case copyByThePlaceItself() throws InterruptedException {
        return new Case("copy by the place itself", true, w -> {
            full(w, w.a);
            w.a.can(Can.COPY_INSIDE);
        }, w -> w.ops.copy(w.a.id(), BOTH, w.a.id(), "/out")).run();
    }

    static Case moveOnOneDisk() throws InterruptedException {
        return new Case("move on one disk", true, Cases::tree, w -> w.ops.move(w.a.id(), BOTH, w.a.id(), "/out")).run();
    }

    static Case moveOnOneDiskOverOldFiles() throws InterruptedException {
        return new Case("move on one disk over old files", true, w -> full(w, w.a), w -> w.ops.move(w.a.id(), BOTH, w.a.id(), "/out")).run();
    }

    static Case moveToAnotherPlace() throws InterruptedException {
        return new Case("move to another place", true, Cases::tree, w -> w.ops.move(w.a.id(), BOTH, w.b.id(), "/out")).run();
    }

    static Case moveToAnotherPlaceOverOldFiles() throws InterruptedException {
        return new Case("move to another place over old files", true, w -> full(w, w.b), w -> w.ops.move(w.a.id(), BOTH, w.b.id(), "/out")).run();
    }

    static Case renameInACircle() throws InterruptedException {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("/r/1.txt", "/r/2.txt");
        names.put("/r/2.txt", "/r/3.txt");
        names.put("/r/3.txt", "/r/1.txt");
        names.put("/r/case", "/r/CASE");
        return new Case("rename in a circle", true, w -> {
            w.a.noCase = true;
            w.a.file("/r/1.txt", "1", 1000).file("/r/2.txt", "2", 2000).file("/r/3.txt", "3", 3000).file("/r/case/x", "x", 4000);
        }, w -> w.ops.rename(w.a.id(), names)).run();
    }

    static Case trash() throws InterruptedException {
        return new Case("trash", true, Cases::tree, w -> w.ops.trash(w.a.id(), BOTH)).run();
    }

    private static void theirTrash(World w, MemorySource target) {
        full(w, target);
        target.can(Can.TRASH);
    }

    static Case trashOfThePlaceItself() throws InterruptedException {
        return new Case("trash of the place itself", true, w -> theirTrash(w, w.a), w -> w.ops.trash(w.a.id(), BOTH)).run();
    }

    static Case copyOverOldFilesIntoTheirTrash() throws InterruptedException {
        return new Case("copy to another place over old files into its trash", true, w -> theirTrash(w, w.b),
                w -> w.ops.copy(w.a.id(), BOTH, w.b.id(), "/out")).run();
    }

    static Case moveOverOldFilesIntoTheirTrash() throws InterruptedException {
        return new Case("move on one disk over old files into its trash", true, w -> theirTrash(w, w.a),
                w -> w.ops.move(w.a.id(), BOTH, w.a.id(), "/out")).run();
    }

    /** Each folder goes into that trash as a whole, after everything in it was copied. */
    static Case moveOutOfAPlaceWithItsOwnTrash() throws InterruptedException {
        return new Case("move to another place out of one with its own trash", true, w -> {
            full(w, w.b);
            w.a.can(Can.TRASH);
        }, w -> w.ops.move(w.a.id(), BOTH, w.b.id(), "/out")).run();
    }

    /** The same where only the place's own app can bring something back. */
    static Case moveOutOfAPlaceThatGivesNothingBack() throws InterruptedException {
        return new Case("move to another place out of one that gives nothing back", true, w -> {
            tree(w);
            w.a.can(Can.TRASH);
            w.a.tellsNotes = false;
        }, w -> w.ops.move(w.a.id(), BOTH, w.b.id(), "/out")).leaves().run();
    }

    /** Like a cloud: nobody sees unfinished files, each one takes its time along, and the place compares what arrives. */
    static Case moveToAPlaceThatChecks() throws InterruptedException {
        return new Case("move to another place that checks", true, w -> {
            full(w, w.b);
            w.b.cannot(Can.SET_TIME);
            w.b.tellsPart = false;
            w.b.timesFirst = w.b.compares = true;
        }, w -> w.ops.move(w.a.id(), BOTH, w.b.id(), "/out")).run();
    }

    static Case deleteForGood() throws InterruptedException {
        return new Case("delete for good", false, Cases::tree, w -> w.ops.delete(w.a.id(), list("/in"), true)).run();
    }

    static Case newFolder() throws InterruptedException {
        return new Case("new folder", true, Cases::tree, w -> w.ops.newFolder(w.a.id(), "/in/x/y/z")).run();
    }

    static Case newFile() throws InterruptedException {
        return new Case("new file", true, Cases::tree, w -> w.ops.newFile(w.a.id(), "/in/x/new.txt")).run();
    }

    static List<Case> all() throws InterruptedException {
        return Arrays.asList(copy(), copyOverOldFiles(), copyBesideOldFiles(), copyByThePlaceItself(), moveOnOneDisk(), moveOnOneDiskOverOldFiles(),
                moveToAnotherPlace(), moveToAnotherPlaceOverOldFiles(), moveToAPlaceThatChecks(), renameInACircle(), trash(),
                trashOfThePlaceItself(), copyOverOldFilesIntoTheirTrash(), moveOverOldFilesIntoTheirTrash(), moveOutOfAPlaceWithItsOwnTrash(),
                moveOutOfAPlaceThatGivesNothingBack(), deleteForGood(), newFolder(), newFile());
    }

    /** Those that send bytes. */
    static List<Case> copying() throws InterruptedException {
        return all().stream().filter(c -> c.name.contains("copy") || c.name.contains("another")).collect(Collectors.toList());
    }
}
