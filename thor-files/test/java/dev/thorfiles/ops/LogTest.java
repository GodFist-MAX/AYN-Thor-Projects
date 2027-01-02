package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** What is written down about a job: every step before it happens, in a file that can end anywhere. */
public final class LogTest {
    private final File folder = Check.folder();

    private static List<Record> records() {
        StringBuilder deep = new StringBuilder();
        while (deep.length() < 3900) deep.append("/a folder");
        List<Record> all = new ArrayList<>();
        all.add(new Record(Record.Type.RULE, -1).code(513));
        all.add(new Record(Record.Type.STARTED, -1));
        all.add(new Record(Record.Type.MADE, 0).from(0, "/in").to(1, "/out/in").code(1));
        all.add(new Record(Record.Type.WILL_COPY, 1).in(0).from(0, "/in/x").to(1, "/out/in/x").times(5, 1_700_000_000_000L, -1));
        all.add(new Record(Record.Type.PART, 1).to(1, "/out/in/.1.thorfiles-part"));
        all.add(new Record(Record.Type.WROTE, 1).in(0).from(0, "/in/x").to(1, "/out/in/x (1)").times(5, 4, 3).last());
        all.add(new Record(Record.Type.MADE, 2).in(0).from(0, "/in/sub").to(1, "/out/in/other name").code(0));
        all.add(new Record(Record.Type.WILL_COPY, 3).in(2).from(0, "/in/sub/\ud800broken").to(1, "/out/in/other name/.2").text(deep.toString()));
        all.add(new Record(Record.Type.VOID, 3));
        all.add(new Record(Record.Type.CLOSED, 4).code(2).last());
        // The same entry once more, as after a second try, and a name that isn't in its folder.
        all.add(new Record(Record.Type.MADE, 2).in(0).from(0, "/in/sub").to(1, "/elsewhere").code(1));
        all.add(new Record(Record.Type.WROTE, 3).in(2).from(0, "/in/sub/y").to(1, "/elsewhere/y").times(0, 1, 2).last());
        all.add(new Record(Record.Type.CLOSED, 4).code(2).last());
        all.add(new Record(Record.Type.CLOSED, 5).code(0).last());
        all.add(new Record(Record.Type.TRASHED, 6).from(0, "/").text("").last());
        all.add(new Record(Record.Type.CHECKED, 7).from(0, "/in/z").to(1, "/out/in/z").times(1L << 40, 2, 1).code(7).last());
        all.add(new Record(Record.Type.TOLD, -1).from(0, null).to(0, null).text("OTHER\nUmläute, \"quotes\" and a \u0000"));
        return all;
    }

    private static List<String> read(Log log, boolean back) throws IOException {
        List<String> all = new ArrayList<>();
        List<String> first = new ArrayList<>();
        if (back) log.readBack(r -> first.add(r.toString() + r.text), r -> all.add(r.toString() + r.text));
        else log.read(r -> all.add(r.toString() + r.text));
        if (back) Check.same(reversed(all), first);
        return all;
    }

    private static List<String> wanted(int count) {
        List<String> all = new ArrayList<>();
        for (Record r : records().subList(0, count)) all.add(r.toString() + r.text);
        return all;
    }

    private static List<String> reversed(List<String> all) {
        List<String> back = new ArrayList<>(all);
        Collections.reverse(back);
        return back;
    }

    @Test
    public void keepsEveryRecord() throws Exception {
        File file = new File(folder, "log");
        for (File f : new File[] {file, null}) {
            Log log = new Log(f);
            int n = 0;
            for (Record r : records()) {
                log.add(r);
                n++;
                if (n % 3 == 0) log.close(); // Somebody can look at it in between.
                Check.same(wanted(n), read(log, false));
                Check.same(reversed(wanted(n)), read(log, true));
            }
            log.close();
        }
        Check.same(wanted(records().size()), read(new Log(file), false), "after a restart");
    }

    /** Both are read in blocks, and so many records lie across the edges of those. */
    @Test
    public void longerThanManyBlocks() throws Exception {
        File file = new File(folder, "long");
        Log log = new Log(file);
        List<String> wanted = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            for (Record r : records()) log.add(r);
            wanted.addAll(wanted(records().size()));
        }
        Check.same(wanted, read(log, false));
        Check.same(reversed(wanted), read(log, true));
        log.close();
        Check.that(file.length() > 1 << 20, "several blocks: " + file.length());
        Check.same(wanted, read(new Log(file), false), "opened again");
        Plan plan = new Plan(new File(folder, "long plan"));
        try (Plan.Writer w = plan.new Writer()) {
            for (int i = 0; i < 2000; i++) for (Entry e : entries()) w.add(e);
            w.finish();
        }
        Check.that(new File(folder, "long plan").length() > 1 << 18, "several blocks");
        try (Plan.Reader r = plan.new Reader()) {
            for (int i = 0; i < 2000; i++) for (Entry e : entries()) Check.same(show(e), show(r.next()));
            Check.that(r.next() == null, "the end");
        }
    }

    @Test
    public void canEndAnywhere() throws Exception {
        File whole = new File(folder, "log");
        Log log = new Log(whole);
        List<Integer> ends = new ArrayList<>();
        for (Record r : records()) {
            log.add(r);
            ends.add((int) whole.length());
        }
        log.close();
        byte[] all = Files.readAllBytes(whole.toPath());
        File cut = new File(folder, "cut");
        for (int length = 0; length <= all.length; length += length < 600 || length > all.length - 200 ? 1 : 37) {
            for (int damage = 0; damage < 2; damage++) {
                byte[] left = Arrays.copyOf(all, length);
                int count = 0;
                while (count < ends.size() && ends.get(count) <= length) count++;
                // A power cut can also leave something else where the last bytes should be.
                if (damage == 1) {
                    left = Arrays.copyOf(left, length + 50);
                    Arrays.fill(left, length, left.length, (byte) 0x5a);
                }
                Files.write(cut.toPath(), left);
                Log again = new Log(cut);
                Check.same(wanted(count), read(again, false), "cut at " + length);
                Record next = new Record(Record.Type.ENDED, -1);
                again.add(next);
                List<String> more = wanted(count);
                more.add(next.toString() + null);
                Check.same(more, read(again, false), "goes on after a cut at " + length);
                Check.same(reversed(more), read(again, true), "goes on after a cut at " + length);
                again.close();
            }
        }
    }

    @Test
    public void goesOnInMemoryWithoutRoom() throws Exception {
        File gone = new File(new File(folder, "missing"), "log");
        Log log = new Log(gone);
        List<Record> all = records();
        for (Record r : all.subList(0, 6)) log.add(r);
        Check.same(wanted(6), read(log, false));
        Check.that(gone.getParentFile().mkdir(), "there is room again");
        for (Record r : all.subList(6, all.size())) log.add(r);
        Check.same(wanted(all.size()), read(log, false));
        log.close();
        Check.same(wanted(all.size()), read(new Log(gone), false), "all of it is written down in the end");
    }

    // The plan

    private static String show(Entry e) {
        StringBuilder b = new StringBuilder(e.act + " " + e.a + ":" + e.from + " " + e.b + ":" + e.to + " " + e.size + "/" + e.modified + "/" + e.before
                + (e.folder ? " folder" : "") + (e.remove ? " remove" : "") + (e.root ? " root" : "") + " " + e.note + " " + e.code);
        if (e.there) b.append(" over ").append(e.thereFolder).append(e.thereSize).append('/').append(e.thereModified);
        if (e.keepers != null) for (Entry.Keeper k : e.keepers) b.append(" keeps ").append(k.source).append(k.path).append(k.size).append(k.modified);
        return b.toString();
    }

    private static List<Entry> entries() {
        List<Entry> all = new ArrayList<>();
        Entry folder = new Entry(Entry.Act.FOLDER).from(0, "/in").to(1, "/out/in");
        folder.folder = folder.remove = folder.root = folder.there = folder.thereFolder = true;
        folder.thereModified = 7;
        all.add(folder);
        Entry file = new Entry(Entry.Act.CARRY).from(0, "/in/x").to(1, "/out/in/x");
        file.size = 1L << 40;
        file.modified = 5;
        file.before = 0;
        all.add(file);
        all.add(new Entry(Entry.Act.COPY).from(0, "/in/y").to(1, "/out/in/y (1)"));
        all.add(new Entry(Entry.Act.END).from(0, "/in").to(1, "/out/in"));
        Entry gone = new Entry(Entry.Act.FOLDER).from(0, "/");
        all.add(gone);
        all.add(new Entry(Entry.Act.DELETE).from(0, "/y"));
        all.add(new Entry(Entry.Act.END).from(0, "/"));
        Entry drop = new Entry(Entry.Act.DROP).from(2, "/a");
        drop.keep(new Entry.Keeper(1, "/b", 3, 4)).keep(new Entry.Keeper(2, "/c", 3, 5));
        all.add(drop);
        Entry back = new Entry(Entry.Act.RESTORE).to(1, "/z").code(Record.GIVEN);
        back.note = "own-1";
        all.add(back);
        all.add(new Entry(Entry.Act.SAME).from(0, "/in/z").to(1, "/out/in/z").times(-1, 2, 1).code(3));
        return all;
    }

    @Test
    public void keepsThePlan() throws Exception {
        for (File f : new File[] {new File(folder, "plan"), null}) {
            Plan plan = new Plan(f);
            Check.that(!plan.ready(), "nothing yet");
            try (Plan.Writer w = plan.new Writer()) {
                w.add(entries().get(1));
            }
            Check.that(!plan.ready(), "it was not finished");
            try (Plan.Writer w = plan.new Writer()) {
                for (Entry e : entries()) w.add(e);
                Check.same(10, w.count());
                w.finish();
            }
            Check.that(plan.ready(), "finished");
            try (Plan.Reader r = plan.new Reader()) {
                for (Entry e : entries()) Check.same(show(e), show(r.next()));
                Check.that(r.next() == null, "the end");
                Check.same(8, r.items);
                Check.same(1L << 40, r.bytes);
            }
            try (Plan.Reader r = plan.new Reader()) {
                r.next();
                r.next();
                r.leaveFolder();
                Check.same("/", r.next().from);
                Check.same(4, r.index());
            }
            plan.drop();
            Check.that(!plan.ready(), "dropped");
        }
    }
}
