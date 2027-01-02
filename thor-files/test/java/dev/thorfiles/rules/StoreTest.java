package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The rules, how they got on, and the log, all on the storage. */
public class StoreTest {
    private static List<String> names(Store s) throws Exception {
        List<String> all = new ArrayList<>();
        for (Rule r : s.rules()) all.add(r.name);
        return all;
    }

    private static Rule rule(String name) {
        Rule r = new Rule();
        r.name = name;
        return r;
    }

    @Test
    public void keepsRulesInTheirOrder() throws Exception {
        try (World w = new World()) {
            Check.same(0, w.store.rules().size());
            Rule a = rule("a"), b = rule("b"), c = rule("c");
            int[] heard = {0};
            Runnable watch = () -> heard[0]++;
            w.store.watch(watch);
            for (Rule r : Arrays.asList(a, b, c)) w.store.save(r);
            Check.same(3, heard[0]);
            b.name = "b2";
            Check.same(World.list("a", "b", "c"), names(w.store), "only what was saved counts");
            w.store.save(b);
            w.store.move(c.id, 0);
            Check.same(World.list("c", "a", "b2"), names(w.store));
            w.store.move(c.id, 2);
            w.store.move(c.id, 3);
            w.store.move("00000000", 0);
            Check.same(World.list("a", "b2", "c"), names(w.store));
            w.store.remove(a.id);
            w.store.remove(a.id);
            Check.same(7, heard[0]);
            w.store.unwatch(watch);
            w.begin();
            Check.same(World.list("b2", "c"), names(w.store), "after a restart");
            Check.same(null, w.store.rule(a.id));
            Check.same("c", w.store.rule(c.id).name);
            Check.same(7, heard[0]);
        }
    }

    /** A newer version has written a rule that this one doesn't know. It isn't shown, and it isn't lost either. */
    @Test
    public void keepsWhatItCantRead() throws Exception {
        try (World w = new World()) {
            Rule a = rule("a"), b = rule("b");
            String odd = new Rule().write().replace("act=MOVE", "act=ZIP");
            Files.write(new File(w.app, "rules.txt").toPath(), Arrays.asList(odd, a.write()), StandardCharsets.UTF_8);
            Check.same(World.list("a"), names(w.store));
            w.store.save(b);
            a.name = "a2";
            w.store.save(a);
            Check.same(World.list("a2", "b"), names(w.store));
            Check.same(odd, Files.readAllLines(new File(w.app, "rules.txt").toPath(), StandardCharsets.UTF_8).get(0));
        }
    }

    /** Switching a rule on starts its time, so that nothing happens at once. */
    @Test
    public void startsTheTimeOfARule() throws Exception {
        try (World w = new World()) {
            Rule r = w.rule("/A", "/B");
            r.when.kind = Schedule.Kind.EVERY;
            w.store.save(r);
            Check.same(0L, w.store.health(r.id).last);
            r.on = true;
            w.store.save(r);
            long on = w.now;
            Check.same(on, w.store.health(r.id).last);
            w.now += 5 * World.MINUTE;
            r.name = "x";
            w.store.save(r);
            Check.same(on, w.store.health(r.id).last, "another name doesn't change its time");
            r.when.every = 15;
            w.store.save(r);
            Check.same(w.now, w.store.health(r.id).last, "another time does");
            Health h = w.store.health(r.id);
            h.why = "A\treason\n";
            h.slow = "12 -5 ";
            h.stay = 3;
            w.store.health(r.id, h);
            w.begin();
            h = w.store.health(r.id);
            Check.same(World.list("A\treason\n", "3", "true", "true", "false"), World.list(h.why, "" + h.stay, "" + h.isSlow(12), "" + h.isSlow(-5), "" + h.isSlow(5)));
            w.store.again(r.id);
            Check.that(!w.store.health(r.id).isSlow(12), "all files again");
            w.store.remove(r.id);
            w.store.health(r.id, h);
            Check.same(0L, w.store.health(r.id).last, "nothing is kept for a rule that has gone");
        }
    }

    /** The clock was ahead once while the rule ran. Its next time then counts from now, and only once. */
    @Test
    public void goesOnAfterAWrongClock() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt");
            Rule r = w.on(w.rule("/A", "/B"));
            w.now += 90 * 24 * 60 * World.MINUTE;
            Check.same(1, w.run(r).done);
            Health h = w.store.health(r.id);
            h.retry = h.last + 15 * World.MINUTE;
            w.store.health(r.id, h);
            w.now -= 89 * 24 * 60 * World.MINUTE;
            long back = w.now;
            h = w.store.health(r.id);
            Check.same(Arrays.asList(back, back, back + 15 * World.MINUTE), Arrays.asList(h.last, h.ran, h.retry));
            w.now += 20 * World.MINUTE;
            Check.same(back, w.store.health(r.id).last, "it counts once");
            w.begin();
            Check.same(back, w.store.health(r.id).last, "also after the app starts again");
            Check.same(back + 15 * World.MINUTE, w.store.health(r.id).due(r, w.now, ZoneOffset.UTC));
        }
    }

    @Test
    public void takesBackWithoutTheRule() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt");
            Rule r = w.on(w.rule("/A", "/B"));
            Run run = w.run(r);
            Check.that(new File(w.app, "seen-" + r.id).exists(), "what it has taken");
            w.store.remove(r.id);
            Check.same(0, new File(w.app, "").listFiles((d, n) -> n.startsWith("seen")).length);
            w.undo(run);
            Check.same(World.list("/A/a.txt"), w.tree());
        }
    }

    /** Deleted by mistake: after the undo, it goes on as if nothing had happened. */
    @Test
    public void bringsBackADeletedRule() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt");
            Rule first = rule("first"), r = w.rule("/A", "/B"), last = rule("last");
            r.name = "copies";
            r.act = Rule.Act.COPY;
            w.store.save(first);
            w.on(r);
            w.store.save(last);
            w.run(r);
            Check.same(World.list("/A/a.txt", "/B/a.txt"), w.tree());
            Check.that(new File(w.root, "B/a.txt").delete(), "the user deletes the copy");
            long ran = w.store.health(r.id).last;
            Store.Removed gone = w.store.remove(r.id);
            Check.same(World.list("first", "last"), names(w.store));
            Check.same(null, w.store.remove(r.id));
            w.store.back(gone);
            w.store.back(gone);
            w.begin();
            Check.same(World.list("first", "copies", "last"), names(w.store));
            Check.same(ran, w.store.health(r.id).last);
            w.run(w.store.rule(r.id));
            Check.same(World.list("/A/a.txt"), w.tree(), "it doesn't copy the same file again");

            gone = w.store.remove(last.id);
            w.store.remove(first.id);
            w.store.back(gone);
            Check.same(World.list("copies", "last"), names(w.store), "at the end, because there are fewer now");
        }
    }

    private static Run run(Log log, Rule r, long now, int files) throws Exception {
        try (Log.Writer w = log.start(r, false, now)) {
            List<Run.Entry> all = new ArrayList<>();
            for (int i = 0; i < files; i++) all.add(new Run.Entry("1:a/" + i + "\tx", "1:b/" + i, 10, i));
            w.plan(all, files > 2 ? Arrays.asList("1:b/") : Arrays.asList());
            for (Run.Entry e : all) e.state = Run.Entry.State.DONE;
            w.tell(all);
            w.run.end = now + 1;
            log.store(w.run, false);
            return w.run;
        }
    }

    @Test
    public void keepsTheLastRuns() throws Exception {
        File f = new File(Check.folder(), "log");
        Log log = new Log(f);
        Check.same(0, log.runs().size());
        Rule r = rule("a");
        for (int i = 0; i < 203; i++) run(log, r, 1000 + i, 1);
        Check.same(200, log.runs().size());
        Check.same(201, f.listFiles().length, "and the list of them");
        Check.same(Arrays.asList("1202", "1003"), Arrays.asList(log.runs().get(0).id, log.runs().get(199).id));
        // Two in the same millisecond.
        Check.same("1203", run(log, r, 1202, 2).id);
        log = new Log(f);
        Run last = log.read("1203");
        Check.same(Arrays.asList(2, 20L, "1:a/1\tx", 1L, 1204L - 1), Arrays.asList(last.done, last.bytes, last.entries.get(1).from, last.entries.get(1).modified, last.end));
        Check.same(null, log.read("1"));
        log.clear();
        Check.same(1, f.listFiles().length);
        Check.same(0, new Log(f).runs().size());
    }

    /** The app can end at any byte that it writes. */
    @Test
    public void readsALogThatWasCutOff() throws Exception {
        File f = new File(Check.folder(), "log");
        Log log = new Log(f);
        Run r = run(log, rule("a"), 5000, 3);
        File one = new File(f, r.id + ".txt");
        long whole = one.length();
        for (long n = whole; n >= 0; n--) {
            try (RandomAccessFile a = new RandomAccessFile(one, "rw")) {
                a.setLength(n);
            }
            Files.deleteIfExists(new File(f, "runs.txt").toPath());
            byte[] before = Files.readAllBytes(one.toPath());
            log = new Log(f);
            List<Run> all = log.runs();
            if (all.isEmpty()) {
                Check.that(!one.exists(), "no file was planned yet, so nothing has happened");
                Files.write(one.toPath(), before);
                continue;
            }
            Run got = log.read(r.id);
            Check.same(Arrays.asList("1:b/"), got.made);
            for (Run.Entry e : got.entries) {
                Check.that(e.from.equals("1:a/" + e.n + "\tx") && e.to.equals("1:b/" + e.n) && e.size == 10 && (e.state == Run.Entry.State.DONE || e.state == Run.Entry.State.ON_ITS_WAY), "entry " + e.n + " at " + n);
            }
            Check.same(got.done, all.get(0).done);
            Check.same(n >= whole - 1 ? 3 : Math.min(2, got.done), got.done);
            // What comes of it later can still be added.
            try (Log.Writer w = log.more(got)) {
                got.entries.get(0).state = Run.Entry.State.BACK;
                got.entries.get(0).why = "x";
                w.tell(got.entries.subList(0, 1));
            }
            Check.same(Run.Entry.State.BACK, new Log(f).read(r.id).entries.get(0).state);
            Files.write(one.toPath(), before);
        }
    }

    /** A new copy arrives beside the older one. The log knows where it belongs, and what brings the old one back. */
    @Test
    public void knowsWhatACopyReplaces() throws Exception {
        File f = new File(Check.folder(), "log");
        Log log = new Log(f);
        try (Log.Writer w = log.start(rule("a"), false, 5000)) {
            Run.Entry e = new Run.Entry("1:a/x", "1:b/x (2)", 10, 7);
            e.instead = "1:b/x";
            w.plan(Collections.singletonList(e), Collections.emptyList());
            Check.that(new Log(f).read("5000").entries.get(0).isOpen(), "nobody knows yet whether it has arrived");
            e.state = Run.Entry.State.DONE;
            e.trashed = "4:note\t1\n";
            w.tell(w.run.entries);
            e = new Log(f).read("5000").entries.get(0);
            Check.that(e.waits() && !e.replaces(), "it isn't at its place yet");
            Check.same(Arrays.asList("1:b/x (2)", "1:b/x", "4:note\t1\n"), Arrays.asList(e.to, e.instead, e.trashed));
            e.to = e.instead;
            w.tell(Collections.singletonList(e));
            Check.that(new Log(f).read("5000").entries.get(0).replaces(), "now it is");
            log.store(w.run, false);
        }
        log.forget("1:b/y");
        Check.same("4:note\t1\n", log.read("5000").entries.get(0).trashed);
        log.forget("1:b/x");
        Check.same(null, log.read("5000"));
    }

    @Test
    public void forgetsTheOldestFilesFirst() throws Exception {
        File f = new File(Check.folder(), "table");
        Table t = new Table(f, 2);
        for (int i = 0; i <= 100_000; i++) t.put(i, i, -i);
        t.put(1, 7, 8);
        t.save();
        t = new Table(f, 2);
        Check.same(Arrays.asList(null, "[7, 8]", "[2, -2]", "[100000, -100000]"), Arrays.asList((Object) t.get(0), Arrays.toString(t.get(1)), Arrays.toString(t.get(2)), Arrays.toString(t.get(100_000))));
        t.remove(2);
        t.save();
        Check.same(null, new Table(f, 2).get(2));
        // The app ended while it wrote, or the file is damaged. What can be read still counts.
        try (RandomAccessFile a = new RandomAccessFile(f, "rw")) {
            a.setLength(30);
        }
        Check.same(null, new Table(f, 2).get(100_000));
    }

    @Test
    public void cleansUpAfterAWrite() throws Exception {
        File f = new File(Check.folder(), "log");
        Log log = new Log(f);
        run(log, rule("a"), 5000, 1);
        File rest = new File(f, "new123.thorfiles-part"), odd = new File(f, "7000.txt");
        try (FileOutputStream a = new FileOutputStream(rest); FileOutputStream b = new FileOutputStream(odd)) {
            a.write(1);
            b.write("something else\t.\n".getBytes(StandardCharsets.UTF_8));
        }
        Check.same(1, new Log(f).runs().size());
        Check.that(!rest.exists() && !odd.exists(), "what belongs to nobody has gone");
    }
}
