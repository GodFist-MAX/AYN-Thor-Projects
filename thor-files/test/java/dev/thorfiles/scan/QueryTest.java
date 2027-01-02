package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.nav.ViewMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What fits a question, and in which order. */
public class QueryTest {
    private static final long DAY = 86_400_000;

    private final Place place = new Place("test");

    private FileTable table(String... names) {
        FileTable t = new FileTable(2_000_000);
        List<FileItem> all = new ArrayList<>();
        for (String n : names) all.add(n.endsWith("/") ? FileItem.folder("/" + n.substring(0, n.length() - 1), 5 * DAY) : FileItem.file("/" + n, n.length(), 5 * DAY));
        t.fill(t.top(place.spot("/")), all);
        return t;
    }

    private static List<String> fitting(FileTable t, Query q) throws Exception {
        Query.Sieve s = q.new Sieve(t);
        List<String> out = new ArrayList<>();
        for (int r = 0; r < t.rows(); r++) if (s.rank(r) >= 0) out.add(t.name(r));
        return out;
    }

    private static boolean finds(String expression, String name) throws Exception {
        return new Expression(expression).new Finder().in(name.toCharArray(), name.length());
    }

    private static String where(String expression, String name) throws Exception {
        int[] at = new Expression(expression).new Finder().where(name);
        return at == null ? null : name.substring(at[0], at[1]);
    }

    @Test
    public void expressions() throws Exception {
        String[][] found = {
                {"^img_\\d{8}", "IMG_20210304.jpg", "IMG_20210304"}, {"a|b+", "xxbbb", "bbb"}, {"(jpe?g|png)$", "a.jpeg", "jpeg"}, {"[^.]+$", "a.b.tar", "tar"},
                {"\\bcat\\b", "black cat.txt", "cat"}, {"\\Bat", "black cat", "at"}, {"s0?1e0?2", "Show S01E02.mkv", "S01E02"}, {"x{2,3}", "axxxxb", "xxx"}, {"x{2}", "axxxxb", "xx"},
                {"(ab){2}", "aababab", "abab"}, {"x{2,}?", "axxxxb", "xxxx"}, {"[]a]+", "x]a]y", "]a]"}, {"[a-c-]+", "xb-ay", "b-a"}, {"[\\d_]+", "a_12_b", "_12_"},
                {"\\.", "a.b", "."}, {"a.c", "a😀c", "a😀c"}, {"^.$", "😀", "😀"}, {"é", "CAFÉ", "É"}, {"[à-ý]", "CAFÉ", "É"}, {"\\p{L}+", "12Ёлка3", "Ёлка"}, {"\\PL+", "ab12c", "12"},
                {"\\p{Nd}", "a٣", "٣"}, {"\\x41\\u0042", "xab", "ab"}, {"\\x{1F600}", "a😀", "😀"}, {"(?<year>19|20)\\d\\d", "Film 1999", "1999"}, {"(?:a|b)c", "bc", "bc"},
                {"(?i)ABC", "xabc", "abc"}, {"{a}", "x{a}", "{a}"}, {"a{,3}", "a{,3}", "a{,3}"}, {"[a&&b]+", "a&b", "a&b"}, {"\\(1\\)", "a (1).txt", "(1)"}, {"(a*)*b", "aab", "aab"},
                {"(|x)+y", "xxy", "xxy"}, {"\\w+", "ä_1-", "ä_1"}, {"\\s", "a b", " "}, {"\\S+", " ab ", "ab"}, {"[^a-z]", "aBc1", "1"}, {"ſ", "S", "S"}, {"(((((a)))))", "a", "a"},
                {"a$|b", "ab", "b"}, {"\\Aa.*\\z", "abc", "abc"}, {"[\\]\\-\\\\]+", "a]-\\b", "]-\\"}, {"[\\t ]", "a b", " "}
        };
        for (String[] f : found) {
            Check.that(finds(f[0], f[1]), f[0] + " in " + f[1]);
            Check.same(f[2], where(f[0], f[1]), f[0] + " in " + f[1]);
        }
        String[][] not = {
                {"^b", "ab"}, {"a$", "ab"}, {"\\d{3}", "a12"}, {"[^a]", "Aa"}, {"\\bat", "cat"}, {"x{3}", "xx"}, {"a.c", "ac"}, {"(a|b){3}$", "xab"}, {"\\D", "123"}, {"e", "é"}, {"^$", "a"}
        };
        for (String[] n : not) Check.that(!finds(n[0], n[1]), n[0] + " in " + n[1]);
        Check.that(finds("^$", "") && finds("", "a") && finds("x*", "abc"), "nothing is found everywhere");
        Check.same(null, where("x*", "abc"));
    }

    @Test
    public void wrongExpressions() {
        String[][] all = {
                {"(a", "without a “)”"}, {"a)", "without a “(”"}, {"[a", "without a “]”"}, {"[", "without a “]”"}, {"[]", "without a “]”"}, {"*.jpg", "write “.*”"}, {"a|*", "write “.*”"}, {"(+)", "“+”"},
                {"a**", "follow each other"}, {"a+{2}", "“+” and “{2}”"}, {"a{2}+", "“{2}+” doesn't"}, {"a|{2,}", "“{2,}” repeats"}, {"a++", "“++” doesn't"}, {"a{3,2}", "smaller"}, {"a{5000}", "{5000}"}, {"\\", "has to follow"}, {"[\\", "has to follow"},
                {"\\y", "“\\y”"}, {"\\1", "“\\1”"}, {"(a)\\k<x>", "“\\k”"}, {"(?=a)", "“(?=”"}, {"(?<!a)b", "“(?<!”"}, {"(?>a)", "“(?>”"}, {"[z-a]", "“z-a”"}, {"[a-\\d]", "“a-\\d”"}, {"[[:alpha:]]", "“[:”"},
                {"\\p{Foo}", "“\\p{Foo}”"}, {"\\p", "“\\p{}”"}, {"\\xg", "two"}, {"\\u12", "four"}, {"\\x{110000000}", "two"}, {"(a{999}){999}", "repeats"}, {"((){999}){999}", "repeats"},
                {String.join("", Collections.nCopies(60, "(")) + "a", "inside each other"}, {String.join("", Collections.nCopies(1100, "a")), "too long"}
        };
        for (String[] a : all) {
            try {
                new Expression(a[0]);
                throw new AssertionError(a[0] + " is taken");
            } catch (Expression.Bad e) {
                Check.that(e.getMessage().contains(a[1]), a[0] + ": " + e.getMessage());
                Check.that(e.getMessage().endsWith("."), "a whole sentence: " + e.getMessage());
            }
            Check.that(Query.ALL.name(a[0]).expression(true).wrong() != null && Query.ALL.name(a[0]).wrong() == null, a[0]);
        }
    }

    /** What both understand, both find. Java's own doesn't need long for expressions as short as these, but Android's can hang. */
    @Test
    public void expressionsLikeJava() throws Exception {
        int flags = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL | Pattern.UNICODE_CHARACTER_CLASS;
        try {
            Pattern.compile("a", flags);
        } catch (IllegalArgumentException android) {
            return;
        }
        Random random = new Random(7);
        int all = 0, hits = 0;
        for (int i = 0; i < 20_000; i++) {
            String e = expression(random, 3, false);
            Pattern p = Pattern.compile(e, flags);
            Expression.Finder mine = new Expression(e).new Finder();
            for (int k = 0; k < 5; k++) {
                StringBuilder s = new StringBuilder();
                for (int n = random.nextInt(8); n > 0; n--) s.append("abAB1 .-_é".charAt(random.nextInt(10)));
                String name = s.toString();
                Matcher m = p.matcher(name);
                boolean is = m.find();
                Check.same(is, mine.in(name.toCharArray(), name.length()), e + " in \"" + name + "\"");
                int[] at = mine.where(name);
                if (is && m.end() > m.start()) Check.same(m.start(), at[0], e + " in \"" + name + "\"");
                all++;
                if (is) hits++;
            }
        }
        Check.that(hits > all / 4 && hits < all * 9 / 10, hits + " of " + all);
    }

    /** In something that repeats, there is no "^" and the like. Java doesn't try all ways then: it can't find "^b" with "(^b?){2}". */
    private static String expression(Random random, int deep, boolean repeats) {
        String[] tests = {"\\b", "^", "$", "\\B"}, letters = {"a", "b", "B", "1", ".", "\\.", "[ab]", "[^a]", "\\d", "\\w", "\\W", "\\s", "é", "[a-b1]", "-"};
        StringBuilder s = new StringBuilder();
        for (int n = 1 + random.nextInt(3); n > 0; n--) {
            int k = random.nextInt(20);
            boolean again = random.nextInt(3) == 0;
            if (k < tests.length && !repeats) {
                s.append(tests[k]);
                continue;
            }
            s.append(k > 14 && deep > 0 ? "(" + expression(random, deep - 1, repeats || again) + ")" : letters[k % letters.length]);
            if (again) s.append(new String[]{"*", "+", "?", "{2}", "{1,2}", "{2,}", "*?", "{0}"}[random.nextInt(8)]);
            if (random.nextInt(6) == 0) s.append("|");
        }
        return s.toString();
    }

    @Test
    public void noExpressionHangs() throws Exception {
        String a = String.join("", Collections.nCopies(250, "a"));
        long began = System.nanoTime();
        for (String e : new String[]{"(a+)+b", "(a*)*b", "(a|a)*b", "(a|aa)+$b", "(.*)*x", "(.*.*.*.*)*=", "(a?){300}a{300}", "^(([a-z])+.)+[A-Z]([a-z])+$!", "(\\w|\\s|.)*\\d"}) {
            Check.that(!finds(e, a), e);
            where(e, a);
        }
        long ms = (System.nanoTime() - began) / 1_000_000;
        Check.that(ms < 2000, ms + " ms");
    }

    @Test
    public void whatFitsBest() throws Exception {
        String[] best = {
                "mario", "Mario.zip", "MARIO", // the name itself
                "Mario Kart.zip", "mario.v1.zip", "mariokart", // at the start
                "Super Mario World", "super_mario.sfc", "64mario", // at the start of a word
                "Supermario", // anywhere
                "Luigi" // not at all
        };
        int[] rank = {0, 0, 0, 1, 1, 1, 2, 2, 2, 3, -1};
        FileTable t = table(best);
        Query.Sieve s = Query.ALL.name(" Mário ").new Sieve(t);
        for (int i = 0; i < best.length; i++) Check.same(rank[i], s.rank(i + 1), best[i]);

        t = table("Mario Kart.zip", "kart mario", "Kart Super-Mario.zip", "gokart supermario", "Mario.zip", "a mario  kart");
        s = Query.ALL.name("mario  kart").new Sieve(t);
        int[] two = {0, 4, 4, 5, -1, 4};
        for (int i = 0; i < two.length; i++) Check.same(two[i], s.rank(i + 1), t.name(i + 1));

        Check.same("[6, 11]", Arrays.toString(s.marks("Super Mario")));
        Check.same("[0, 4, 11, 16]", Arrays.toString(s.marks("kart super mario")));
        Check.same("[2, 12]", Arrays.toString(s.marks("a Mario Kart")));
        s = Query.ALL.name("strasse").new Sieve(t);
        Check.same("[5, 11]", Arrays.toString(s.marks("Alte Straße 5")));
        Check.same("[1, 2]", Arrays.toString(Query.ALL.name("s").new Sieve(t).marks("aßb")));
        Check.same("[0, 2]", Arrays.toString(Query.ALL.name("\\d+").expression(true).new Sieve(t).marks("12ab")));
        Check.same("[]", Arrays.toString(Query.ALL.new Sieve(t).marks("12ab")));
    }

    /** The field in a folder and the search find the same. */
    @Test
    public void likeTheFilterOfAFolder() throws Exception {
        Random random = new Random(3);
        for (int i = 0; i < 3000; i++) {
            String[] names = new String[20];
            for (int k = 0; k < names.length; k++) names[k] = "x" + k + text(random, "aAbBéE1 ._", 8);
            String q = text(random, i % 2 == 0 ? "ab e1" : "ab*?e.", 4);
            List<String> want = new ArrayList<>();
            for (String n : names) if (ViewMode.names(q).test(n)) want.add(n);
            Check.same(want, fitting(table(names), Query.ALL.name(q)), q);
        }
    }

    private static String text(Random random, String letters, int most) {
        StringBuilder s = new StringBuilder();
        for (int n = random.nextInt(most + 1); n > 0; n--) s.append(letters.charAt(random.nextInt(letters.length())));
        return s.toString();
    }

    @Test
    public void filters() throws Exception {
        FileTable t = new FileTable(2_000_000);
        int top = t.top(place.spot("/"));
        List<Integer> in = t.fill(top, Arrays.asList(FileItem.folder("/roms", 9 * DAY), FileItem.folder("/.thorfiles", DAY), FileItem.folder("/.cache", DAY),
                FileItem.file("/photo.jpg", 2000, 3 * DAY), FileItem.file("/film.mp4", 9_000_000, 2 * DAY), FileItem.file("/empty.txt", 0, -1),
                FileItem.file("/.hidden.txt", 10, 3 * DAY), FileItem.file("/pack.zip", 500, 3 * DAY)));
        t.fill(in.get(0), Collections.singletonList(FileItem.file("/roms/game.zip", 700, 4 * DAY)));
        t.fill(in.get(2), Collections.singletonList(FileItem.file("/.cache/thing.jpg", 700, 4 * DAY)));
        int trash = t.fill(in.get(1), Collections.singletonList(FileItem.folder("/.thorfiles/trash", DAY))).get(0);
        t.fill(trash, Collections.singletonList(FileItem.file("/.thorfiles/trash/old.jpg", 700, 4 * DAY)));

        Check.same("[roms, photo.jpg, film.mp4, empty.txt, pack.zip, game.zip]", fitting(t, Query.ALL).toString());
        Check.same("[roms]", fitting(t, Query.ALL.what(Query.What.FOLDERS)).toString());
        Check.same("[photo.jpg, film.mp4, empty.txt, pack.zip, game.zip]", fitting(t, Query.ALL.what(Query.What.FILES)).toString());
        Check.same("[.hidden.txt, thing.jpg]", fitting(t, Query.ALL.hidden(true).what(Query.What.FILES).name("hi")).toString());
        Check.same("[photo.jpg]", fitting(t, Query.ALL.name("*.jpg")).toString());
        Check.same("[photo.jpg, film.mp4]", fitting(t, Query.ALL.groups(Arrays.asList(Group.PICTURES, Group.VIDEOS))).toString());
        Check.same("[game.zip]", fitting(t, Query.ALL.groups(Collections.singleton(Group.GAMES))).toString());
        Check.same("[pack.zip]", fitting(t, Query.ALL.groups(Collections.singleton(Group.ARCHIVES))).toString());
        Check.same("[photo.jpg, pack.zip, game.zip]", fitting(t, Query.ALL.size(500, 2000)).toString());
        Check.same("[empty.txt]", fitting(t, Query.ALL.size(0, 499)).toString());
        Check.same("[photo.jpg, film.mp4, pack.zip]", fitting(t, Query.ALL.time(2 * DAY, 3 * DAY)).toString());
        Check.same("[roms, game.zip]", fitting(t, Query.ALL.time(4 * DAY, Query.NO_END)).toString());
        Check.same("[pack.zip, game.zip]", fitting(t, Query.ALL.expression(true).name("^[pg].+\\.ZIP$")).toString());
        Check.fails(Expression.Bad.class, () -> fitting(t, Query.ALL.expression(true).name("(")));

        t.drop(t.child(top, "film.mp4"));
        Check.same("[photo.jpg]", fitting(t, Query.ALL.groups(Arrays.asList(Group.PICTURES, Group.VIDEOS))).toString());
    }

    @Test
    public void accentsInExpressions() throws Exception {
        FileTable t = table("Cafe\u0301.txt", "Café 2.txt", "cafe.txt");
        Check.same(3, fitting(t, Query.ALL.expression(true).name("^caf.( |\\.)")).size());
        Check.same("[Cafe\u0301.txt, Café 2.txt]", fitting(t, Query.ALL.expression(true).name("fe\u0301")).toString());
        Check.same("[Cafe\u0301.txt, Café 2.txt]", fitting(t, Query.ALL.expression(true).name("É")).toString());
    }

    @Test
    public void remembersTheQuestion() {
        Query q = Query.ALL.name("a&b=c %ü 😀\n").expression(true).inside("x;y").hidden(true).what(Query.What.FILES).groups(Arrays.asList(Group.MUSIC, Group.GAMES))
                .size(5, 10).time(7, 8).by(Query.By.SIZE, true);
        Check.same(q, Query.parse(q.save()));
        Check.same("a&b=c %ü 😀\n", Query.parse(q.save()).name());
        Check.same("[GAMES, MUSIC]", Query.parse(q.save()).groups().toString());
        Check.that(Query.parse(q.save()).turned() && !q.isOpen(), "all of it");
        for (String bad : new String[]{null, "", "x", "name=%zz&turned=", "name=a&turned=1", q.save().replace("FILES", "NO")}) Check.same(Query.ALL, Query.parse(bad));
        Check.that(Query.ALL.isOpen() && Query.ALL.hidden(true).by(Query.By.NAME, true).name("  ").isOpen() && !Query.ALL.name("a").isOpen(), "open");
    }

    @Test
    public void whereInAName() {
        Check.same("[0, 4, 9, 12]", Arrays.toString(Query.ALL.name("holi 202").marks("Holiday, 2026.jpg".replace(", ", "  "))));
        Check.same("[1, 3]", Arrays.toString(Query.ALL.name("el").marks("hello")));
        Check.same("[]", Arrays.toString(Query.ALL.name("*.jpg").marks("a.jpg")));
        Check.same("[]", Arrays.toString(Query.ALL.expression(true).name("(").marks("a.jpg")));
        Check.same("[]", Arrays.toString(Query.ALL.marks("a.jpg")));
    }

    @Test
    public void days() {
        for (String s : new String[]{"2026", "2026-1", "2026-01-01", " 2026.1.1 ", "2026/01"}) Check.same("2026-01-01", Dates.text(Dates.from(s)), s);
        Check.same("2026-12-31", Dates.text(Dates.until("2026")));
        Check.same("2024-02-29", Dates.text(Dates.until("2024-02")));
        Check.same(Dates.from("2026-03-30") - 1, Dates.until("2026-03-29"));
        Check.same(0L, Dates.from(" "));
        Check.same(Query.NO_END, Dates.until(""));
        for (String s : new String[]{"x", "26", "2026-13", "2026-02-30", "2026-1-1-1", "20266", "2026-"}) {
            Check.same(-1L, Dates.from(s), s);
            Check.same(-1L, Dates.until(s), s);
        }
        Check.same("", Dates.text(0) + Dates.text(Query.NO_END));
        long today = Dates.daysAgo(0), now = System.currentTimeMillis();
        Check.that(today <= now && now - today < 25 * 3_600_000 && Dates.daysAgo(7) < today, "today began at " + today);
    }

    @Test
    public void orderOfNames() {
        String[] right = {"", " a", "a", "a b", "a!b", "a-b", "a.b", "a_b", "a0b", "a1", "a01", "a1b", "a2", "a10", "a010", "a010b", "a11", "a99999999999999999999999999999999999998",
                "a99999999999999999999999999999999999999", "aa", "ab", "b", "é", "я", "日", "日本"};
        for (int i = 0; i < right.length; i++) for (int k = 0; k < right.length; k++) {
            char[] a = right[i].toCharArray(), b = right[k].toCharArray();
            Check.same(Integer.signum(i - k), Integer.signum(Natural.compare(a, a.length, b, b.length)), right[i] + " and " + right[k]);
            if (i < k) Check.that(Natural.start(a, a.length) <= Natural.start(b, b.length), right[i] + " starts before " + right[k]);
        }
        Random random = new Random(5);
        for (int i = 0; i < 200_000; i++) {
            char[] a = text(random, "ab01 29-_.éя日", 9).toCharArray(), b = text(random, "ab01 29-_.éя日", 9).toCharArray();
            int c = Natural.compare(a, a.length, b, b.length);
            long k = Natural.start(a, a.length), l = Natural.start(b, b.length);
            Check.that(k >= 0 && (k == l || k < l == c < 0), new String(a) + " and " + new String(b));
            Check.that(c == 0 == Arrays.equals(a, b), "only the same is the same: " + new String(a) + " and " + new String(b));
            Check.same(Integer.signum(-c), Integer.signum(Natural.compare(b, b.length, a, a.length)));
        }
    }

    @Test
    public void rowsInOrder() {
        Random random = new Random(9);
        for (int i = 1; i < 300; i++) {
            Ranking r = new Ranking(Integer::compare);
            List<long[]> want = new ArrayList<>();
            int row = 0;
            for (int part = random.nextInt(5); part >= 0; part--) {
                for (int n = random.nextInt(i); n > 0; n--) {
                    long key = random.nextInt(50) - 25;
                    want.add(new long[]{key, row});
                    r.add(key, row++);
                }
                Check.that(r.sort(() -> false), "nobody stops it");
                want.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
                Check.same(want.size(), r.size());
                for (int k = 0; k < want.size(); k++) Check.same((int) want.get(k)[1], r.row(k));
            }
            int most = random.nextInt(200);
            Check.same(want.size() < most || most == 0 ? 0L : want.get(most - 1)[0], want.size() < most || most == 0 ? 0L : r.last(most));
            r.cut(most);
            Check.same(Math.min(most, want.size()), r.size());
        }
        Ranking r = new Ranking(Integer::compare);
        for (int i = 0; i < 10; i++) r.add(-i, i);
        Check.that(!r.sort(() -> true), "somebody has a newer question");
    }

    /** Each letter that somebody types asks all files again. */
    @Test
    public void aMillionNames() throws Exception {
        FileTable t = new FileTable(2_000_000);
        int top = t.top(place.spot("/"));
        for (int f = 0; f < 1000; f++) {
            int folder = t.fill(top, folders(f)).get(0);
            List<FileItem> files = new ArrayList<>();
            for (int i = 0; i < 1000; i++) files.add(FileItem.file("/Folder " + f + "/Some file with a long name " + f + "-" + i + ".jpg", i, i * DAY));
            t.fill(folder, files);
        }
        StringBuilder out = new StringBuilder();
        Query[] all = {Query.ALL, Query.ALL.name("name 77"), Query.ALL.name("le ng am"), Query.ALL.name("*77*7.jpg"), Query.ALL.expression(true).name("7{2}-\\d?7\\."), Query.ALL.groups(Collections.singleton(Group.VIDEOS))};
        for (int again = 0; again < 2; again++) {
            out.setLength(0);
            for (Query q : all) {
                long began = System.nanoTime();
                Query.Sieve s = q.new Sieve(t);
                int hits = 0;
                for (int r = 0; r < t.rows(); r++) if (s.rank(r) >= 0) hits++;
                out.append("  ").append(hits).append(" in ").append((System.nanoTime() - began) / 1_000_000).append(" ms");
            }
        }
        System.out.println(out);
    }

    private static List<FileItem> folders(int upTo) {
        List<FileItem> all = new ArrayList<>();
        for (int i = 0; i <= upTo; i++) all.add(FileItem.folder("/Folder " + i, DAY));
        return all;
    }
}
