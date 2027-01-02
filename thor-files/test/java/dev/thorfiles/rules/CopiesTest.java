package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** A rule that copies files again when they have changed: the new copy takes the place of the one from before. */
public class CopiesTest {
    private static Rule copying(World w, String from, String to) {
        Rule r = w.rule(from, null);
        r.to = to;
        r.act = Rule.Act.COPY;
        return r;
    }

    private static List<String> entries(World w, Run r) throws Exception {
        List<String> all = new ArrayList<>();
        for (Run.Entry e : w.store.log.read(r.id).entries) all.add(e.state + " " + Saved.path(e.to) + (e.why.isEmpty() ? "" : ": " + e.why));
        return all;
    }

    @Test
    public void replacesItsOwnCopy() throws Exception {
        try (World w = new World()) {
            w.file("/Saves/zelda.srm", "level 1", 60);
            w.file("/Saves/other.srm");
            Rule r = w.on(copying(w, "/Saves", w.spot("/Backup")));
            Run first = w.run(r);
            Check.same(2, first.done);
            Check.same(null, w.run(r), "nothing has changed");
            w.asked.clear();
            w.file("/Saves/zelda.srm", "level two", 2);
            Plan p = w.plan(r);
            Check.same(World.list("/Saves/zelda.srm -> /Backup/zelda.srm"), World.go(p));
            Check.same("→ Backup, in place of the copy from before", Words.way(r, p.go.get(0)));
            Run run = w.run(r);
            Check.same(World.list("copy /Saves/zelda.srm -> /Backup/zelda (2).srm", "trash /Backup/zelda.srm", "move /Backup/zelda (2).srm -> /Backup/zelda.srm"), w.asked);
            Check.same(World.list("/Backup/other.srm", "/Backup/zelda.srm=level two", "/Saves/other.srm", "/Saves/zelda.srm=level two"), w.tree());
            Check.same(World.list("level 1"), w.trash());
            Check.same(World.list("DONE /Backup/zelda.srm"), entries(w, run));
            Check.same("1 file copied (9 B)", Words.done(run));
            Check.same("", w.store.health(r.id).why);
            Check.same(null, w.run(r));

            Run back = w.undo(run);
            Check.same(World.list("/Backup/other.srm", "/Backup/zelda.srm=level 1", "/Saves/other.srm", "/Saves/zelda.srm=level two"), w.tree());
            Check.same(World.list("level two"), w.trash());
            Check.same("1 copy is in the trash. The copy from before is back.", Words.back(back));
            Check.same(0L, w.undo(run).entries.stream().filter(e -> e.state != Run.Entry.State.BACK).count(), "once more changes nothing");
            Check.same(null, w.run(r), "what the user has taken back stays like that");
            // It is still the rule's own copy.
            w.file("/Saves/zelda.srm", "level three", 2);
            Check.same(1, w.run(r).done);
            Check.same("/Backup/zelda.srm=level three", w.tree().get(1));
            // The copy of the first run has been replaced since then.
            Check.same("DONE /Backup/zelda.srm: It has changed since then.", entries(w, w.undo(first)).get(1));
        }
    }

    /** The user gets an older version back from somewhere else. Its copy has gone into the trash since then. */
    @Test
    public void copiesAnOlderVersionAgain() throws Exception {
        try (World w = new World()) {
            FileItem one = w.file("/A/a.txt", "one", 60);
            Rule r = w.on(copying(w, "/A", w.spot("/B")));
            w.run(r);
            w.file("/A/a.txt", "two two", 2);
            w.run(r);
            w.file("/A/a.txt", "one", 0);
            Check.that(new File(w.root, "A/a.txt").setLastModified(one.modified), "its old time");
            Check.same(1, w.run(r).done);
            Check.same(World.list("/A/a.txt=one", "/B/a.txt=one"), w.tree());
        }
    }

    @Test
    public void leavesAloneWhatIsntItsOwn() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt", "one", 60);
            w.file("/A/b.txt", "one", 60);
            w.file("/A/mine.txt", "new", 60);
            w.file("/B/mine.txt", "somebody else's", 600);
            Rule r = w.on(copying(w, "/A", w.spot("/B")));
            Check.same(2, w.run(r).done);
            Check.same("“mine.txt” wasn't copied. The target has a “mine.txt” already.", w.store.health(r.id).why);
            // Somebody writes into both copies, and then both files change too.
            w.file("/B/a.txt", "one and a note", 5);
            w.file("/B/b.txt", "one and a note", 5);
            w.file("/A/a.txt", "two", 2);
            w.file("/A/b.txt", "two", 2);
            List<String> before = w.tree();
            Check.same(null, w.run(r));
            Check.same(before, w.tree());
            Check.same("3 files weren't copied. “a.txt”: Somebody has changed the copy from before, so that one stays.", w.store.health(r.id).why);
            new File(w.root, "B/mine.txt").delete();
            Check.same(1, w.run(r).done);
            Check.same("2 changed files weren't copied. “a.txt”: Somebody has changed the copy from before, so that one stays.", w.store.health(r.id).why);
            // The user deletes one of them, so its place is free.
            new File(w.root, "B/b.txt").delete();
            Check.same(1, w.run(r).done);
            Check.same("“a.txt” wasn't copied. Somebody has changed the copy from before, so that one stays.", w.store.health(r.id).why);
            Check.same(0, w.trash().size());

            // The same file at another rule isn't this one's copy either.
            Rule other = w.on(copying(w, "/C", w.spot("/B")));
            w.file("/C/b.txt", "three", 60);
            Check.same(World.list("/C/b.txt: The target has a “b.txt” already."), World.stay(w.plan(other)));
            other.both = true;
            Check.same(World.list("/C/b.txt -> /B/b (2).txt"), World.go(w.plan(other)));
        }
    }

    /** Somebody changes the copy after the rule has looked, and something else comes to its place. */
    @Test
    public void looksAgainBeforeItReplaces() throws Exception {
        for (boolean changed : new boolean[] {true, false}) {
            try (World w = new World()) {
                w.file("/A/a.txt", "one", 60);
                Rule r = w.on(copying(w, "/A", w.spot("/B")));
                w.run(r);
                w.file("/A/a.txt", "two", 2);
                w.before = s -> {
                    try {
                        // After the new copy has arrived, or after the old one has made room.
                        if (w.asked.size() == (changed ? 3 : 4) - 1 && (changed ? s.to == null : s.from.path.equals("/B/a (2).txt"))) w.file("/B/a.txt", "a note", 1);
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                };
                w.asked.clear();
                w.asked.add("");
                Run run = w.run(r);
                Check.same("/B/a.txt=a note", w.tree().get(changed ? w.tree().size() - 1 : 2), "" + w.tree());
                if (changed) {
                    Check.same(null, run);
                    Check.same(World.list("/A/a.txt=two", "/B/a.txt=a note"), w.tree());
                    Check.same("“a.txt” wasn't copied. Something else has its name now.", w.store.health(r.id).why);
                } else {
                    Check.same(World.list("/A/a.txt=two", "/B/a (2).txt=two", "/B/a.txt=a note"), w.tree());
                    Check.same(World.list("DONE /B/a (2).txt: The name is taken."), entries(w, run));
                    Check.same(World.list("one"), w.trash());
                }
            }
        }
    }

    /** Without a trash, the old copy stays, and nothing is left of the new one. It isn't tried again all day. */
    @Test
    public void needsATrash() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt", "one", 60);
            Rule r = w.on(copying(w, "/A", w.spot("/B")));
            w.run(r);
            w.trash = false;
            w.file("/A/a.txt", "two", 2);
            List<String> before = w.tree();
            Check.same(null, w.run(r));
            Check.same(before, w.tree());
            Check.same("“a.txt” wasn't copied. The copy from before couldn't make room. There is no trash in this place, so it stays.", w.store.health(r.id).why);
            w.asked.clear();
            Check.same(null, w.run(r));
            Check.same("“a.txt” wasn't copied. The copy from before can't go into a trash there, so that one stays.", w.store.health(r.id).why);
            Check.same(0, w.asked.size());
            // The preview shows that it would try, because the user may have changed something.
            Check.same(1, w.plan(r).go.size());
            Run run = w.runner.run(r, w.plan(r), w.new Quiet(), Stop.NEVER);
            Check.same("STAYED /B/a.txt: The copy from before couldn't make room. There is no trash in this place, so it stays.", entries(w, run).get(0));
            Check.same(before, w.tree());
            w.trash = true;
            w.now += 25 * 60 * World.MINUTE;
            Check.same(1, w.run(r).done);
            Check.same(World.list("/A/a.txt=two", "/B/a.txt=two"), w.tree());

            // The original changes while the new copy is there. Then that is the only one of this version.
            w.trash = false;
            w.now += 25 * 60 * World.MINUTE;
            w.file("/A/a.txt", "three", 2);
            w.before = s -> {
                try {
                    if (s.to == null && s.from.path.equals("/B/a (2).txt")) w.file("/A/a.txt", "four!", 1);
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
            };
            run = w.run(r);
            Check.same(World.list("/A/a.txt=four!", "/B/a (2).txt=three", "/B/a.txt=two"), w.tree());
            Check.same("DONE /B/a (2).txt: The copy from before couldn't make room. There is no trash in this place, so it stays.", entries(w, run).get(0));
        }
    }

    /** A backup at another place. The save has changed since its first copy. */
    private static final class Backup implements AutoCloseable {
        final World w = new World(), far = new World();
        final Rule r;

        Backup() throws Exception {
            w.file("/Saves/zelda.srm", "level 1", 60);
            r = w.on(copying(w, "/Saves", Spot.save(far.id, "/Backup")));
            w.run(r);
            w.file("/Saves/zelda.srm", "level two", 2);
            Check.same(World.list("/Backup/zelda.srm=level 1"), far.tree());
        }

        /** Whatever has happened, the old copy has its place until the new one is there as a whole. */
        void isSafe(String when) {
            List<String> there = far.tree();
            Check.that(there.contains("/Backup/zelda.srm=level 1") || there.toString().contains("=level two"), when + ": " + there);
            for (String one : there) Check.that(one.endsWith("=level 1") || one.endsWith("=level two"), when + ": half a copy: " + there);
        }

        /** Later, when nothing gets in the way any more. */
        void goesOn(String when) throws Exception {
            for (int i = 0; i < 2; i++) w.run(r);
            Check.same(World.list("/Backup/zelda.srm=level two"), far.tree(), when);
            Check.same(World.list("level 1"), far.trash(), when);
            Check.same("", w.store.health(r.id).open, when);
            Check.same("", w.store.health(r.id).why, when);
        }

        /** Takes back what the last run with this file did. Returns what the log says about the old copy. */
        String undo(String when) throws Exception {
            List<Run> runs = w.store.log.runs();
            Run back = w.undo(runs.get(0));
            boolean again = far.tree().contains("/Backup/zelda.srm=level 1");
            Run.Entry e = back.entries.get(0);
            Check.same(Run.Entry.State.BACK, e.state, when);
            Check.that(far.trash().contains("level two"), when + ": the new one is in the trash: " + far.trash());
            Check.same(again ? "" : "The copy from before is still in the trash.", e.why, when + ": " + far.tree() + far.trash());
            Check.that(again || far.trash().contains("level 1"), when);
            return e.why;
        }

        @Override
        public void close() {
            w.close();
            far.close();
        }
    }

    /** The connection goes away at any moment, before a question arrives or with its answer. */
    @Test
    public void survivesABadConnection() throws Exception {
        for (boolean answer : new boolean[] {false, true}) {
            int at = 1;
            for (boolean broken = true; broken; at++) {
                try (Backup b = new Backup()) {
                    String when = (answer ? "after" : "before") + " question " + at;
                    int[] left = {at};
                    World.Ear breaks = (m, args) -> {
                        if (World.asks(m) && --left[0] <= 0) throw World.offline();
                    };
                    if (answer) b.far.after = breaks;
                    else b.far.ear = breaks;
                    try {
                        b.w.run(b.r);
                    } catch (SourceException e) {
                        Check.same(SourceException.Kind.OFFLINE, e.kind, when);
                    }
                    broken = left[0] <= 0;
                    b.isSafe(when);
                    b.far.ear = b.far.after = (m, args) -> { };
                    b.goesOn(when);
                    String why = b.undo(when);
                    Check.that(answer || why.isEmpty(), when + ": the old copy comes back");
                }
            }
            Check.that(at > 15, "the questions of one exchange: " + at);
        }
    }

    /** The battery dies at any moment. */
    @Test
    public void goesOnAfterTheAppEnded() throws Exception {
        for (boolean answer : new boolean[] {false, true}) {
            for (boolean undo : new boolean[] {false, true}) {
                int at = 1;
                for (boolean dead = true; dead; at++) {
                    try (Backup b = new Backup()) {
                        String when = (answer ? "after" : "before") + " question " + at + (undo ? ", then undo" : "");
                        int[] left = {at};
                        World.Ear ends = (m, args) -> {
                            if (World.asks(m) && --left[0] == 0) throw b.w.end();
                        };
                        if (answer) b.far.after = ends;
                        else b.far.ear = ends;
                        dead = false;
                        try {
                            b.w.run(b.r);
                        } catch (World.Dead e) {
                            dead = true;
                            b.w.begin();
                        }
                        b.isSafe(when);
                        b.far.ear = b.far.after = (m, args) -> { };
                        // Somebody looks into the log right away, or the rule goes on a little later.
                        if (!undo) b.goesOn(when);
                        else if (b.w.store.log.runs().size() == 2) b.w.undo(b.w.store.log.runs().get(0));
                        if (undo) {
                            List<String> all = b.far.tree();
                            all.addAll(b.far.trash());
                            Check.that(all.toString().contains("level 1"), when + ": " + all);
                            Check.that(b.far.tree().size() < 2, when + ": " + b.far.tree());
                        } else b.undo(when);
                    }
                }
                Check.that(at > 15, "the questions of one exchange: " + at);
            }
        }
    }

    /** Somebody stops it while the two copies change their places. There is some time left to end that. */
    @Test
    public void endsAnExchangeAfterAStop() throws Exception {
        try (Backup b = new Backup()) {
            b.w.file("/Saves/zoo.srm", "another", 60);
            StopSwitch stop = new StopSwitch();
            b.w.before = s -> {
                if (s.to == null) stop.stop();
            };
            b.w.now += 10 * World.MINUTE;
            Check.fails(StoppedException.class, () -> b.w.runner.run(b.r.id, stop));
            Check.that(b.far.tree().contains("/Backup/zelda.srm=level two"), "" + b.far.tree());
            Check.same("", b.w.store.health(b.r.id).open);
            b.w.before = s -> { };
            b.w.run(b.r);
            Check.same(World.list("/Backup/zelda.srm=level two", "/Backup/zoo.srm=another"), b.far.tree());
        }
    }

    /** The rule gets another target while an exchange is still open. The file goes there as well. */
    @Test
    public void goesToTheNewTargetToo() throws Exception {
        try (Backup b = new Backup()) {
            b.w.before = s -> {
                if (s.to == null) throw b.w.end();
            };
            Check.fails(World.Dead.class, () -> b.w.run(b.r));
            b.w.begin();
            b.w.before = s -> { };
            Check.same(World.list("/Backup/zelda (2).srm=level two", "/Backup/zelda.srm=level 1"), b.far.tree());
            b.r.to = Spot.save(b.far.id, "/New");
            b.w.store.save(b.r);
            b.w.run(b.r);
            Check.same(World.list("/Backup/zelda.srm=level two", "/New/zelda.srm=level two"), b.far.tree());
        }
    }

    @Test
    public void takesBackWithoutTheRule() throws Exception {
        try (Backup b = new Backup()) {
            b.w.run(b.r);
            b.w.store.remove(b.r.id);
            Check.same("", b.undo(""));
            Check.same(World.list("/Backup/zelda.srm=level 1"), b.far.tree());
        }
        // A rule that comes back still knows which copies are its own.
        try (Backup b = new Backup()) {
            b.w.store.back(b.w.store.remove(b.r.id));
            Check.same(1, b.w.run(b.r).done);
            Check.same(World.list("/Backup/zelda.srm=level two"), b.far.tree());
        }
    }

    @Test
    public void saysWhenTheOldCopyCantComeBack() throws Exception {
        try (Backup b = new Backup()) {
            Run run = b.w.run(b.r);
            b.w.file("/keep.txt");
            // Somebody has put something else there after the new copy went away.
            b.far.after = (m, args) -> {
                if (m.equals("move") && args[0].equals("/Backup/zelda.srm")) b.far.file("/Backup/zelda.srm", "a note", 1);
            };
            Run back = b.w.undo(run);
            b.far.after = (m, args) -> { };
            Check.that(back.entries.get(0).why.startsWith("The copy from before is still in the trash. "), back.entries.get(0).why);
            Check.same("1 copy is in the trash.", Words.back(back));
            // Once its place is free, another try brings it back.
            new File(b.far.root, "Backup/zelda.srm").delete();
            Check.same("", b.w.undo(run).entries.get(0).why);
            Check.same(World.list("/Backup/zelda.srm=level 1"), b.far.tree());
        }
        try (Backup b = new Backup()) {
            Run run = b.w.run(b.r);
            for (File f : new File(b.far.root, ".trash").listFiles()) f.delete();
            Check.same("The copy from before isn't in the trash any more.", b.w.undo(run).entries.get(0).why);
            Check.same(World.list(), b.far.tree());
        }
    }
}
