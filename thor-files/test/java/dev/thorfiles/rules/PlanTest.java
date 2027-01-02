package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.File;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** What a rule would do, as the preview shows it. */
public class PlanTest {
    @Test
    public void takesOnlyWhatFits() throws Exception {
        try (World w = new World()) {
            w.file("/Download/IMG_2.jpg", "0123456789", 60);
            w.file("/Download/IMG_1.jpg", "0123456789", 60);
            w.file("/Download/IMG_3.jpg", "012345678", 60);
            w.file("/Download/IMG_4.txt", "0123456789", 60);
            w.file("/Download/holiday.jpg", "0123456789", 60);
            w.file("/Download/sub/IMG_5.jpg", "0123456789", 60);
            w.file("/Other/IMG_6.jpg", "0123456789", 60);
            Rule r = w.rule("/Download", "/Pictures");
            r.kinds.add(Kind.IMAGE);
            r.least = 10;
            r.names = "IMG*";
            List<String> before = w.tree(), heard = new ArrayList<>();
            Plan p = w.runner.plan(r, (looked, fit) -> heard.add(looked + "/" + fit), Stop.NEVER);
            Check.same(World.list("/Download/IMG_1.jpg -> /Pictures/IMG_1.jpg", "/Download/IMG_2.jpg -> /Pictures/IMG_2.jpg"), World.go(p));
            Check.same(0, p.stay.size());
            Check.same(5, p.looked);
            Check.same(20L, p.bytes);
            Check.same("5/2", heard.get(heard.size() - 1));
            Check.same(before, w.tree(), "a preview changes nothing");
            Check.that(!new File(w.root, "Pictures").exists() && w.asked.isEmpty(), "not even a folder");
        }
    }

    @Test
    public void looksIntoSubfolders() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/b.txt", "/A.txt", "/z/1.txt", "/a b/2.txt", "/a b/c/3.txt", "/Done/4.txt", "/Done/x/5.txt", "/Android/data/6.txt", "/z/Android/7.txt")) w.file(n);
            Rule r = w.rule("/", "/Done");
            r.deep = true;
            Plan p = w.plan(r);
            Check.same(World.list("/A.txt -> /Done/A.txt", "/b.txt -> /Done/b.txt", "/a b/2.txt -> /Done/2.txt", "/a b/c/3.txt -> /Done/3.txt", "/z/1.txt -> /Done/1.txt",
                    "/z/Android/7.txt -> /Done/7.txt"), World.go(p));
            Check.same(World.list("/Android: Apps keep their own files there."), World.closed(p));
            Check.same(6, p.looked, "its own target doesn't count");
        }
    }

    /** From a subfolder up into the folder that holds it. */
    @Test
    public void takesFilesOutOfSubfolders() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/1.txt", "/A/B/2.txt", "/A/B/C/3.txt")) w.file(n);
            Rule r = w.rule("/A/B", "/A");
            r.deep = true;
            Check.same(World.list("/A/B/2.txt -> /A/2.txt", "/A/B/C/3.txt -> /A/3.txt"), World.go(w.plan(r)));
            r = w.rule("/A", "/A");
            r.deep = true;
            Plan p = w.plan(r);
            Check.same(World.list("/A/B/2.txt -> /A/2.txt", "/A/B/C/3.txt -> /A/3.txt"), World.go(p));
            Check.same(1, p.placed);
        }
    }

    @Test
    public void leavesAloneWhatIsHidden() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/.a.txt", "/A/.trash/b.txt", "/A/c.txt")) w.file(n);
            try {
                Files.createSymbolicLink(new File(w.root, "A/link.txt").toPath(), new File(w.root, "A/c.txt").toPath());
                Files.createSymbolicLink(new File(w.root, "A/folder").toPath(), w.root.toPath());
            } catch (FileSystemException e) {
                // Android's shared storage has no links.
            }
            Rule r = w.rule("/A", "/B");
            r.deep = true;
            Plan p = w.plan(r);
            Check.same(World.list("/A/c.txt -> /B/c.txt"), World.go(p));
            Check.same(1, p.looked);
        }
    }

    @Test
    public void saysWhyAFileStays() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/b.txt", "/A/c.mp4", "/A/c.mp4.part", "/A/d.zip.crdownload", "/A/e.txt", "/B/e.txt")) w.file(n);
            w.file("/A/a.txt", "new", 0);
            w.file("/A/f.txt", "from tomorrow", -24 * 60);
            Plan p = w.plan(w.rule("/A", "/B"));
            Check.same(World.list("/A/b.txt -> /B/b.txt", "/A/f.txt -> /B/f.txt"), World.go(p));
            Check.same(World.list("/A/a.txt: It changed just now. The rule takes it once it hasn't changed for a minute.", "/A/c.mp4: It looks like a download that isn't complete.",
                    "/A/c.mp4.part: It looks like a download that isn't complete.", "/A/d.zip.crdownload: It looks like a download that isn't complete.",
                    "/A/e.txt: The target has a “e.txt” already."), World.stay(p));
            w.now += World.MINUTE + 1;
            Check.that(World.go(w.plan(w.rule("/A", "/B"))).contains("/A/a.txt -> /B/a.txt"), "a minute later it goes");
            w.says = i -> i.name.equals("b.txt") ? FileItem.file(i.path, -1, i.modified) : i;
            Check.that(World.stay(w.plan(w.rule("/A", "/B"))).contains("/A/b.txt: Its size isn't known, so nobody could check the copy."), "such as a document of Google");
        }
    }

    /** A recording can pause for some minutes. On the way to another storage, what comes later would be lost. */
    @Test
    public void waitsUntilAFileIsComplete() throws Exception {
        try (World w = new World(); World far = new World()) {
            w.volume = path -> path.startsWith("/Card") ? "/Card" : "/";
            w.file("/A/a.wav", "first half", 4);
            w.file("/A/now.wav", "first half", 0);
            // The clock was ahead by a little when this one was written.
            w.file("/A/soon.wav", "first half", -3);
            Rule here = w.rule("/A", "/B"), card = w.rule("/A", "/Card/B"), other = w.rule("/A", null), copy = w.rule("/A", "/Card/B");
            other.to = far.spot("/");
            copy.act = Rule.Act.COPY;
            String soon = "It changed just now. The rule takes it once it hasn't changed for ";
            for (Rule r : new Rule[] {here, copy}) {
                Check.same(World.list("/A/a.wav", "/A/soon.wav"), w.plan(r).go.stream().map(l -> l.item.path).collect(Collectors.toList()), "what comes later still gets there");
                Check.same(World.list("/A/now.wav: " + soon + "a minute."), World.stay(w.plan(r)));
            }
            for (Rule r : new Rule[] {card, other}) {
                Check.same(0, w.plan(r).go.size());
                Check.same(World.list("/A/a.wav: It changed 4 minutes ago. The rule takes it once it hasn't changed for 15.", "/A/now.wav: " + soon + "15 minutes.",
                        "/A/soon.wav: " + soon + "15 minutes."), World.stay(w.plan(r)));
            }
            w.now += 11 * World.MINUTE;
            Check.same(World.list("/A/a.wav -> /Card/B/a.wav"), World.go(w.plan(card)));
            Check.same("/A/soon.wav: It changed 8 minutes ago. The rule takes it once it hasn't changed for 15.", World.stay(w.plan(other)).get(1));
            w.now += 7 * World.MINUTE;
            Check.same(3, w.plan(other).go.size());
        }
    }

    /** What browsers and other programs call a download until it is complete. Some put a second file beside it. */
    @Test
    public void knowsUnfinishedDownloads() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("a.iso.crdownload", "b.iso.part", "c.iso.!qB", "d.iso.!ut", "e.iso.bc!", "f.iso", "f.iso.aria2", "g.iso.filepart", "h.iso", "h.iso.PART")) w.file("/A/" + n);
            for (String n : World.list("i.iso.tmp", "j.iso.temp", "k.iso.td")) {
                w.file("/A/" + n, n, 23 * 60);
                // Nobody writes these any more, and somebody may have a rule that clears them away.
                w.file("/A/old " + n, n, 25 * 60);
            }
            w.file("/A/i.iso");
            w.file("/A/part");
            Plan p = w.plan(w.rule("/A", "/B"));
            Check.same(World.list("/A/i.iso -> /B/i.iso", "/A/old i.iso.tmp -> /B/old i.iso.tmp", "/A/old j.iso.temp -> /B/old j.iso.temp", "/A/old k.iso.td -> /B/old k.iso.td", "/A/part -> /B/part"), World.go(p));
            for (String s : World.stay(p)) Check.that(s.endsWith(": It looks like a download that isn't complete."), s);
            Check.same(13, p.stay.size());
        }
    }

    @Test
    public void findsAnotherName() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.txt", "/A/1/a.txt", "/A/2/a.txt", "/A/2/A.TXT", "/B/a.txt", "/B/a (2).txt")) w.file(n);
            Rule r = w.rule("/A", "/B");
            r.deep = true;
            r.both = true;
            Check.same(World.list("/A/a.txt -> /B/a (3).txt", "/A/1/a.txt -> /B/a (4).txt", "/A/2/A.TXT -> /B/A.TXT", "/A/2/a.txt -> /B/a (5).txt"), World.go(w.plan(r)));
            w.ear = (m, args) -> {
                // Android's shared storage, an SD card and most services take both for the same name.
                if (m.equals("stat")) args[0] = ((String) args[0]).replace("/B/A", "/B/a").replace(".TXT", ".txt");
            };
            Check.that(World.go(w.plan(r)).contains("/A/2/A.TXT -> /B/A (5).TXT"), "" + World.go(w.plan(r)));
            r.both = false;
            Check.same(0, w.plan(r).go.size());
            r.to = w.spot("/C");
            Plan p = w.plan(r);
            Check.same(World.list("/A/a.txt -> /C/a.txt"), World.go(p));
            Check.same("/A/1/a.txt: Another file with the same name goes first.", World.stay(p).get(0));
        }
    }

    @Test
    public void knowsCopiesFromBefore() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.txt", "/A/b.txt", "/A/c.txt", "/B/a.txt")) w.file(n);
            w.file("/B/b.txt", "another", 60);
            w.file("/B/c.txt", "c.txt", 61);
            Rule r = w.rule("/A", "/B");
            r.act = Rule.Act.COPY;
            Plan p = w.plan(r);
            Check.same(0, p.go.size());
            Check.same(1, p.before);
            Check.same(World.list("/A/b.txt: The target has a “b.txt” already.", "/A/c.txt: The target has a “c.txt” already."), World.stay(p));
            r.both = true;
            Check.same(World.list("/A/b.txt -> /B/b (2).txt", "/A/c.txt -> /B/c (2).txt"), World.go(w.plan(r)), "the same file isn't copied twice");
            r.act = Rule.Act.MOVE;
            Check.same(World.list("/A/a.txt -> /B/a (2).txt", "/A/b.txt -> /B/b (2).txt", "/A/c.txt -> /B/c (2).txt"), World.go(w.plan(r)), "but moving takes them all");
        }
    }

    @Test
    public void sortsIntoSubfolders() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.jpg", "/A/b.mp3", "/A/c", "/A/Pictures/d.jpg", "/A/Pictures/e.mp3", "/A/Music/b.mp3")) w.file(n);
            Rule r = w.rule("/A", null);
            r.act = Rule.Act.SORT;
            r.by = Rule.By.KIND;
            Plan p = w.plan(r);
            Check.same(World.list("/A/a.jpg -> /A/Pictures/a.jpg", "/A/c -> /A/Other/c"), World.go(p));
            Check.same(World.list("/A/b.mp3: The target has a “b.mp3” already."), World.stay(p));
            r.deep = true;
            p = w.plan(r);
            Check.same(World.list("/A/a.jpg -> /A/Pictures/a.jpg", "/A/c -> /A/Other/c", "/A/Pictures/e.mp3 -> /A/Music/e.mp3"), World.go(p));
            Check.same(2, p.placed, "two are where they belong");
            Check.same(World.list("/A/b.mp3: The target has a “b.mp3” already."), World.stay(p), "and nobody has to read about them");
        }
    }

    /** The order of the rules says which one gets a file that several want. */
    @Test
    public void leavesAFileToTheRuleAbove() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.jpg", "/A/b.txt", "/A/Pictures/c.jpg")) w.file(n);
            Rule first = w.rule("/A", "/Photos"), second = w.rule("/A", "/Rest");
            first.kinds.add(Kind.IMAGE);
            first.name = "Photos";
            first.act = Rule.Act.COPY;
            w.on(first);
            w.on(second);
            Plan p = w.plan(second);
            Check.same(World.list("/A/b.txt -> /Rest/b.txt"), World.go(p));
            Check.same(World.list("/A/a.jpg: “Photos” copies it first."), World.stay(p));
            first.act = Rule.Act.MOVE;
            w.store.save(first);
            Check.same(World.list("/A/a.jpg: “Photos” takes it first."), World.stay(w.plan(second)));
            w.store.move(second.id, 0);
            Check.same(2, w.plan(second).go.size(), "now it comes first itself");
            w.store.move(second.id, 1);
            first.on = false;
            w.store.save(first);
            Check.same(2, w.plan(second).go.size(), "a rule that is off takes nothing");
            // What the first rule has copied is free for the second one.
            first.act = Rule.Act.COPY;
            w.on(first);
            Check.same(1, w.run(first).done);
            Check.same(2, w.plan(second).go.size());
            // A file that lies where the rule above would put it isn't taken by that one.
            first = w.rule("/A", null);
            first.act = Rule.Act.SORT;
            first.by = Rule.By.KIND;
            first.deep = true;
            w.on(first);
            w.store.move(first.id, 0);
            second.deep = true;
            Check.same(World.list("/A/Pictures/c.jpg -> /Rest/c.jpg"), World.go(w.plan(second)));
        }
    }

    @Test
    public void goesOnBesideAClosedFolder() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/1/a.txt", "/A/2/b.txt", "/A/3/c.txt")) w.file(n);
            Rule r = w.rule("/A", "/B");
            r.deep = true;
            for (SourceException.Kind kind : SourceException.Kind.values()) {
                w.ear = (m, args) -> {
                    if (m.equals("list") && args[0].equals("/A/2")) throw new SourceException(kind, "“2” can't be opened.");
                };
                if (kind == SourceException.Kind.OFFLINE || kind == SourceException.Kind.SIGN_IN || kind == SourceException.Kind.LOCKED) {
                    Check.fails(kind, () -> w.plan(r));
                    continue;
                }
                Plan p = w.plan(r);
                Check.same(World.list("/A/1/a.txt -> /B/a.txt", "/A/3/c.txt -> /B/c.txt"), World.go(p));
                Check.same(World.list("/A/2: “2” can't be opened."), World.closed(p));
                Rule in = w.rule("/A/2", "/B");
                Check.fails(kind, () -> w.plan(in));
            }
            w.ear = (m, args) -> { };
            w.sees = false;
            Check.same("The app has no permission for all files at the moment.", Check.fails(SourceException.Kind.DENIED, () -> w.plan(r)).getMessage());
            w.sees = true;
            r.from = w.spot("/Gone");
            Check.fails(SourceException.Kind.NOT_FOUND, () -> w.plan(r));
        }
    }

    @Test
    public void readsEachFolderOnce() throws Exception {
        try (World w = new World()) {
            for (int i = 0; i < 30; i++) w.file("/A/" + i + ".txt");
            w.file("/B/0.TXT");
            List<String> calls = new ArrayList<>();
            w.ear = (m, args) -> {
                if (m.equals("list") || m.equals("space") || m.equals("stat") && !Vaults.isKey(FileItem.file((String) args[0], 1, 1))) calls.add(m + " " + args[0]);
            };
            Check.same(30, w.plan(w.rule("/A", "/B")).go.size());
            Check.same(World.list("list /A", "list /B", "stat /B/0.txt"), calls, "it asks only for the name that differs in its case");
        }
    }

    @Test
    public void stopsWhenItIsToldTo() throws Exception {
        try (World w = new World()) {
            for (int i = 0; i < 30; i++) w.file("/A/" + i + "/a.txt");
            Rule r = w.rule("/A", "/B");
            r.deep = true;
            StopSwitch stop = new StopSwitch();
            int[] seen = {0};
            Check.fails(StoppedException.class, () -> w.runner.plan(r, (looked, fit) -> {
                seen[0] = looked;
                if (looked == 5) stop.stop();
            }, stop));
            Check.same(5, seen[0]);
        }
    }

    @Test
    public void saysWhatIsMissing() throws Exception {
        try (World w = new World()) {
            Rule r = new Rule();
            Check.same("Choose the folder that it looks in.", Runner.wrong(r));
            r.from = w.spot("/A");
            Check.same("Choose the folder that files go to.", Runner.wrong(r));
            r.to = r.from;
            Check.same("All files are in that folder already. Choose another one, or subfolders.", Runner.wrong(r));
            r.deep = true;
            Check.same(null, Runner.wrong(r));
            r.deep = false;
            r.by = Rule.By.YEAR;
            Check.same(null, Runner.wrong(r));
            r.by = Rule.By.NOTHING;
            r.act = Rule.Act.SORT;
            Check.same("Choose what the subfolders are named after.", Runner.wrong(r));
            r.act = Rule.Act.MOVE;
            r.to = w.spot("/B");
            r.least = 2000;
            r.most = 1000;
            Check.same("No file has 2 kB or more and 1 kB or less.", Runner.wrong(r));
            r.most = -1;
            r.when.kind = Schedule.Kind.TIME;
            r.when.days.clear();
            Check.same("Choose at least one day of the week.", Runner.wrong(r));
            r.when.kind = Schedule.Kind.HAND;
            Check.same(null, Runner.wrong(r));
            r.to = dev.thorfiles.fs.Spot.save("gone-1", "/");
            Check.same("That place isn't there any more.", Runner.wrong(r));
            Check.fails(SourceException.Kind.UNSUPPORTED, () -> w.plan(new Rule()));
            // The top of a source with several volumes, such as the accounts of the cloud.
            w.volume = p -> p.equals("/") ? p : "/" + p.split("/")[1];
            r.to = w.spot("/");
            Check.same("“Test device” only lists places. Choose a folder in one of them.", Runner.wrong(r));
            r.to = w.spot("/Dropbox");
            Check.same(null, Runner.wrong(r));
        }
    }

    /** Only the same path, size and time make the same file, and only for the same target. */
    @Test
    public void remembersWhatItHasTaken() throws Exception {
        File f = new File(Check.folder(), "seen");
        Rule r = new Rule();
        r.to = "2:ab/x";
        Seen s = new Seen(f, r);
        FileItem a = FileItem.file("/a", 5, 1_000_001), b = FileItem.file("/b", 5, 1_000_000);
        s.add("device", a);
        Check.that(s.has("device", a) && !s.has("device", b) && !s.has("card", a) && !s.has("device", FileItem.file("/a", 6, 1_000_001)), "one file");
        Check.that(s.has("device", FileItem.file("/a", 5, 1_000_000)) && !s.has("device", FileItem.file("/a", 5, 1_002_000)), "a card keeps every other second");
        Check.that(!f.exists(), "nothing is written before save");
        s.save();
        Check.same(8L, f.length());
        Check.that(new Seen(f, r).has("device", a), "after a restart");
        r.to = "2:ab/y";
        Check.that(!new Seen(f, r).has("device", a), "another target, another start");
        r.to = "2:ab/x";
        r.act = Rule.Act.COPY;
        Check.that(!new Seen(f, r).has("device", a), "a copy is something else than a move");
        r.act = Rule.Act.MOVE;
        s = new Seen(f, r);
        for (int i = 0; i < 100_010; i++) s.add("device", FileItem.file("/" + i, 1, 1));
        s.save();
        Check.same(800_000L, f.length());
        s = new Seen(f, r);
        Check.that(!s.has("device", a) && !s.has("device", FileItem.file("/9", 1, 1)) && s.has("device", FileItem.file("/10", 1, 1)), "the oldest ones go first");
        Files.write(f.toPath(), new byte[12]);
        new Seen(f, r);
    }

    /** The sentences of the preview. */
    @Test
    public void saysWhatItWouldDo() throws Exception {
        try (World w = new World()) {
            Rule r = w.rule("/A", "/B");
            r.act = Rule.Act.COPY;
            r.by = Rule.By.ENDING;
            r.deep = r.both = true;
            for (String n : World.list("/A/a.txt", "/A/In/here/b.txt", "/A/c.txt", "/B/txt/c.txt", "/A/d.txt")) w.file(n);
            w.file("/B/txt/a.txt", "another one", 60);
            w.file("/A/e.part");
            Plan p = w.plan(r);
            List<String> ways = new ArrayList<>();
            for (Plan.Line l : p.go) ways.add(Words.way(r, l));
            Check.same(World.list("→ B › txt › a (2).txt", "→ B › txt", "In › here → B › txt"), ways);
            Check.same("3 files would go (15 B)", Words.would(p));
            Check.same("5 files looked at. 1 stays, 1 is there already.", Words.looked(p));
            Check.same("Copy 3 files", Words.order(r.act, p.go.size()));

            r = w.rule("/A", null);
            r.act = Rule.Act.SORT;
            r.by = Rule.By.KIND;
            r.deep = true;
            w.file("/A/Texts/f.txt");
            w.file("/A/Texts/g.txt");
            p = w.plan(r);
            Check.same("In › here → Texts", Words.way(r, p.go.get(p.go.size() - 1)));
            Check.same("7 files looked at. 1 stays, 2 are where they belong.", Words.looked(p));
            Check.same("Test device › A › In › here", Words.up(w.spot("/A/In/here/b.txt")));
            Check.same("Test device", Words.up(w.spot("/a.txt")));

            r.names = "nothing";
            p = w.plan(r);
            Check.same("No file would go now", Words.would(p));
            Check.same("7 files looked at.", Words.looked(p));
            Check.same("Sort 1 file", Words.order(r.act, 1));
        }
    }
}
