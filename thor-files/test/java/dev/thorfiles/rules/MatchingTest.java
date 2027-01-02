package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;

import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

/** Which files a rule takes, by type, size, name and age. */
public class MatchingTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static boolean like(String pattern, String name) {
        return Glob.any(Glob.all(pattern), name);
    }

    private static FileItem file(String name, long size) {
        return FileItem.file("/Download/" + name, size, NOW - 86_400_000);
    }

    private static boolean fits(Rule r, FileItem i) {
        return r.new Filter(NOW).fits(i);
    }

    @Test
    public void comparesNamesWithPatterns() {
        Check.that(like("*.jpg", "a.jpg") && like("*.jpg", ".jpg") && !like("*.jpg", "a.jpg.txt") && !like("*.jpg", "ajpg"), "a star at the start");
        Check.that(like("IMG_*", "IMG_") && like("IMG_*", "img_1.jpg") && !like("IMG_*", "xIMG_1.jpg"), "a star at the end, in any case");
        Check.that(like("IMG_????.*", "IMG_0001.jpg") && !like("IMG_????.*", "IMG_001.jpg") && !like("IMG_????.*", "IMG_00001.jpg"), "one character each");
        Check.that(like("*a*b*c", "xxaxxbxxabc") && !like("*a*b*c", "xxaxxbxxabcd") && like("a*a", "aa") && !like("a*a", "a"), "it goes back when it went too far");
        Check.that(like("bill", "My Bill.pdf") && like("bill", "BILL") && !like("bill", "bil.pdf"), "without a star it can be anywhere");
        Check.that(like("*.png; *.gif ;;", "a.gif") && like("*.png\n*.gif", "a.png") && !like("*.png; *.gif", "a.jpg"), "several");
        Check.that(Glob.all(" ; ").isEmpty() && like("a[1].txt; +(x)", "a[1].txt") && !like("a[1].txt", "a1.txt"), "nothing else is special");
        Check.that(like("?", "\uD83D\uDE80") && !like("??", "\uD83D\uDE80") && like("*\uD83D\uDE80*", "to the \uD83D\uDE80.txt"), "a character that takes two places");
        Check.that(like("müll*", "Mu\u0308ll.txt") && like("MU\u0308LL*", "müll.txt") && like("straße", "STRAßE 1"), "ü in both ways to write it");
        StringBuilder long_ = new StringBuilder(), stars = new StringBuilder();
        for (int i = 0; i < 250; i++) long_.append('a');
        for (int i = 0; i < 120; i++) stars.append("a*");
        Check.that(!like(stars + "b", long_.toString()), "a nasty pattern comes to an end");
        Check.same("“*.png” or “bill”", Glob.told("*.png;; bill ", " or "));
    }

    @Test
    public void comparesTypes() {
        Rule r = new Rule();
        for (String n : Arrays.asList("a.jpg", "b", "c.xyz")) Check.that(fits(r, file(n, 1)), "no condition means all files");
        r.kinds.add(Kind.IMAGE);
        r.kinds.add(Kind.PDF);
        Check.that(fits(r, file("a.JPG", 1)) && fits(r, file("a.pdf", 1)) && !fits(r, file("a.txt", 1)) && !fits(r, file("jpg", 1)), "two kinds");
        r.endings = " *.TXT, .tar.gz;md";
        Check.same(Arrays.asList("txt", "tar.gz", "md"), Rule.endings(r.endings));
        Check.that(fits(r, file("a.jpg", 1)) && fits(r, file("a.txt", 1)) && fits(r, file("b.tar.GZ", 1)) && fits(r, file("README.md", 1)), "endings as well");
        Check.that(!fits(r, file("b.gz", 1)) && !fits(r, file("txt", 1)) && !fits(r, file(".txt", 1)) && !fits(r, file("a.txt2", 1)) && !fits(r, file("notxt", 1)), "and no others");
        Rule v = new Rule();
        v.kinds.add(Kind.VIDEO);
        Check.that(fits(v, file("a.ts", 5_000_000)) && !fits(v, file("a.ts", 5_000)), "a small .ts is code");
        v.kinds.clear();
        v.kinds.add(Kind.OTHER);
        Check.that(fits(v, file("a", 1)) && fits(v, file("a.xyz", 1)) && !fits(v, file("a.jpg", 1)), "unknown types");
    }

    @Test
    public void comparesSizes() {
        Rule r = new Rule();
        r.least = 1000;
        Check.that(!fits(r, file("a", 999)) && fits(r, file("a", 1000)) && !fits(r, file("a", -1)), "at least");
        r.most = 2000;
        Check.that(!fits(r, file("a", 999)) && fits(r, file("a", 1000)) && fits(r, file("a", 2000)) && !fits(r, file("a", 2001)), "between");
        r.least = -1;
        Check.that(fits(r, file("a", 0)) && fits(r, file("a", 2000)) && !fits(r, file("a", 2001)) && !fits(r, file("a", -1)), "at most");
        r.most = 0;
        Check.that(fits(r, file("a", 0)) && !fits(r, file("a", 1)), "only empty files");
    }

    @Test
    public void comparesNamesAndAge() {
        Rule r = new Rule();
        r.names = "IMG*; holiday";
        r.except = "*-edited.*";
        Check.that(fits(r, file("img_1.jpg", 1)) && fits(r, file("Our Holiday.txt", 1)) && !fits(r, file("a.jpg", 1)) && !fits(r, file("IMG_1-edited.jpg", 1)), "names");
        r.names = "";
        Check.that(fits(r, file("a.jpg", 1)) && !fits(r, file("a-edited.jpg", 1)), "only what it isn't called");
        r.except = "";
        r.days = 7;
        long day = 86_400_000;
        Check.that(fits(r, FileItem.file("/a", 1, NOW - 7 * day - 1)) && !fits(r, FileItem.file("/a", 1, NOW - 7 * day + 1)) && !fits(r, FileItem.file("/a", 1, NOW + day)), "a week");
        Check.that(!fits(r, FileItem.file("/a", 1, -1)), "nobody knows how old it is");
    }

    /** All conditions have to fit at the same time. */
    @Test
    public void wantsAllConditions() {
        Rule r = new Rule();
        r.kinds.add(Kind.IMAGE);
        r.least = 1000;
        r.names = "IMG*";
        Check.that(fits(r, file("IMG_1.jpg", 1000)), "all of them");
        Check.that(!fits(r, file("IMG_1.txt", 1000)) && !fits(r, file("IMG_1.jpg", 999)) && !fits(r, file("1.jpg", 1000)), "each one counts");
    }

    private static String below(Rule.By by, String name, long time) {
        Rule r = new Rule();
        r.by = by;
        return r.below(FileItem.file("/" + name, 1, time), BERLIN);
    }

    @Test
    public void namesSubfolders() {
        Check.same("", below(Rule.By.NOTHING, "a.jpg", NOW));
        Check.same("Pictures", below(Rule.By.KIND, "a.JPG", NOW));
        Check.same("Other", below(Rule.By.KIND, "a", NOW));
        Check.same("jpg", below(Rule.By.ENDING, "a.JPG", NOW));
        Check.same("no ending", below(Rule.By.ENDING, "a", NOW));
        // Half an hour after midnight in Berlin, and still the year before in London.
        Check.same("2026", below(Rule.By.YEAR, "a", 1_767_223_800_000L));
        Check.same("2026-01", below(Rule.By.MONTH, "a", 1_767_223_800_000L));
        Check.same("no date", below(Rule.By.MONTH, "a", -1));
        for (String[] s : new String[][] {{"apple", "A"}, {"Éclair", "E"}, {"7 up", "0-9"}, {"_x", "#"}, {"ßa", "ß"}, {"日本", "日"}, {"\uD83D\uDE80", "#"}, {"\uD801\uDC28x", "\uD801\uDC00"}}) {
            Check.same(s[1], below(Rule.By.LETTER, s[0], NOW), s[0]);
        }
        for (Kind k : Kind.values()) Check.that(!Words.kinds(k).isEmpty(), k.name());
    }

    private static Rule full() {
        Rule r = new Rule();
        r.name = "My\trule = \"\\n\"\n2";
        r.on = true;
        r.from = Spot.save("device", "/Down=load");
        r.to = Spot.save("cloud", "/Dropbox/a");
        r.deep = true;
        r.act = Rule.Act.COPY;
        r.by = Rule.By.MONTH;
        r.both = true;
        r.kinds.addAll(Arrays.asList(Kind.PDF, Kind.IMAGE));
        r.endings = "tar.gz, md";
        r.names = "a*;\nb";
        r.except = "c";
        r.least = 5;
        r.most = 7_000_000_000L;
        r.days = 3;
        r.when.kind = Schedule.Kind.TIME;
        r.when.time = 125;
        r.when.days.clear();
        r.when.days.add(java.time.DayOfWeek.SUNDAY);
        r.when.charging = true;
        return r;
    }

    @Test
    public void keepsARule() {
        Rule r = full(), same = Rule.read(r.write());
        Check.same(r.write(), same.write());
        Check.same(Arrays.asList(r.id, r.name, true, r.from, r.to, true, r.act, r.by, true, r.kinds, r.endings, r.names, r.except, 5L, 7_000_000_000L, 3),
                Arrays.asList(same.id, same.name, same.on, same.from, same.to, same.deep, same.act, same.by, same.both, same.kinds, same.endings, same.names, same.except, same.least, same.most, same.days));
        Check.same(Arrays.asList(r.when.kind, 125, r.when.days, true, false), Arrays.asList(same.when.kind, same.when.time, same.when.days, same.when.charging, same.when.wifi));
        Check.that(!r.write().contains("\n"), "one line");
        Rule twin = r.twin();
        Check.that(!twin.id.equals(r.id) && !twin.on && twin.names.equals(r.names), "a twin is switched off");
        Check.that(!new Rule().id.equals(new Rule().id), "each has its own ID");
    }

    /** A newer version may know more. Such a rule isn't guessed, and it isn't thrown away either. */
    @Test
    public void readsOnlyWhatItKnows() {
        String line = full().write();
        for (String[] s : new String[][] {{"act=COPY", "act=ZIP"}, {"by=MONTH", "by=COLOR"}, {"kinds=IMAGE PDF", "kinds=IMAGE HOLOGRAM"}, {"id=", "id=x"}}) {
            Check.that(line.contains(s[0]), s[0]);
            Check.same(null, Rule.read(line.replace(s[0], s[1])), s[1]);
        }
        Check.same(null, Rule.read(""));
        Rule old = Rule.read("id=0123abcd\tname=x\tact=MOVE\tby=NOTHING\tnew=1");
        Check.that(old.name.equals("x") && !old.on && old.least == -1 && old.most == -1 && old.when.kind == Schedule.Kind.HAND, "what is missing has its normal value");
    }

    @Test
    public void writesAnyTextIntoALine() {
        List<String> odd = Arrays.asList("", "a\tb", "\\t", "\\", "line\nline\r", "“ü”", "\\\\n", "");
        String line = Fields.write(odd.toArray());
        Check.same(odd, Fields.read(line));
        Check.that(line.indexOf('\n') < 0 && line.indexOf('\r') < 0, "one line");
        Check.same("", Fields.at(odd, 99));
        Check.same(7L, Fields.number("x", 7));
    }

    @Test
    public void looksIntoASavedPlace() {
        String s = Spot.save("card-12:34", "/a/b c");
        Check.same(Arrays.asList("card-12:34", "/a/b c", "b c"), Arrays.asList(Saved.source(s), Saved.path(s), Saved.name(s)));
        Check.same("", Saved.name(Spot.save("device", "/")));
        Check.same(Arrays.asList("", "/", ""), Arrays.asList(Saved.source(""), Saved.path(""), Saved.name("")));
        Check.same(Arrays.asList("", "/"), Arrays.asList(Saved.source("99:x"), Saved.path("99:x")));
        Check.that(Saved.isIn(Spot.save("device", "/a"), Spot.save("device", "/a/b")) && !Saved.isIn(Spot.save("device", "/a"), Spot.save("device", "/ab"))
                && !Saved.isIn(Spot.save("device", "/a"), Spot.save("devicf", "/a/b")), "inside of another");
    }

    @Test
    public void tellsARule() {
        Sources.put(new DeviceSource("device", "Internal storage", Check.folder(), null));
        Rule r = new Rule();
        Check.same("Move files", Words.name(r));
        Check.same("All files", Words.what(r));
        r.from = Spot.save("device", "/Download");
        r.to = Spot.save("device", "/");
        r.kinds.add(Kind.IMAGE);
        r.kinds.add(Kind.PDF);
        r.endings = "psd";
        r.least = 5_000_000;
        r.names = "IMG*; bill";
        r.days = 1;
        Check.same("Move pictures, PDF and .psd to Internal storage", Words.name(r));
        Check.same("Pictures, PDF and .psd, 5 MB or more, named “IMG*” or “bill”, not changed for 1 day", Words.what(r));
        Check.same("Move from Download to Internal storage", Words.action(r));
        r.most = 10_000_000;
        r.endings = "a b";
        r.by = Rule.By.MONTH;
        r.act = Rule.Act.COPY;
        r.deep = true;
        Check.same("Copy files to Internal storage", Words.name(r));
        Check.that(Words.what(r).contains("5 MB to 10 MB"), Words.what(r));
        Check.same("Copy from Download and its subfolders to Internal storage, by month", Words.action(r));
        r.act = Rule.Act.SORT;
        Check.same("Sort Download by month", Words.name(r));
        r.name = " Mine ";
        Check.same("Mine", Words.name(r));
        Check.same("Internal storage › DCIM › Camera", Words.place(Spot.save("device", "/DCIM/Camera")));
        Check.same("Internal storage", Words.place(r.to));
        Check.same("gone-1 › a", Words.place(Spot.save("gone-1", "/a")), "a place that isn't there any more");
        Sources.drop("device");
    }
}
