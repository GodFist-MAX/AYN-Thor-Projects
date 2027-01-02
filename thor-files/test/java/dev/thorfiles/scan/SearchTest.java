package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.nav.ViewMode;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/** Looking for files. */
public class SearchTest {
    private static Search search(Query q, Spot... places) {
        Search s = new Search(Arrays.asList(places), null, () -> { });
        s.ask(q);
        s.start();
        return s;
    }

    /** What it has found once nothing more is to come. */
    private static List<String> found(Search s, Query q) throws Exception {
        IndexTest.await("the answer to " + q, () -> s.results().query.equals(q) && !s.results().runs && s.results().seen > 0);
        List<String> out = new ArrayList<>();
        Search.Results r = s.results();
        for (int i = 0; i < r.size(); i++) out.add(s.table.item(r.row(i)).path);
        return out;
    }

    private static List<String> found(Search s) throws Exception {
        return found(s, s.query());
    }

    private static void finds(Search s, String... paths) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!found(s).equals(Arrays.asList(paths))) {
            if (System.nanoTime() > end) Check.same(Arrays.asList(paths), found(s));
            Thread.sleep(2);
        }
    }

    private static boolean isThere(Search s, int row) {
        return !s.table.is(row, FileTable.GONE);
    }

    private static List<String> ask(Search s, Query q) throws Exception {
        s.ask(q);
        return found(s, q);
    }

    @Test
    public void oneWalkForAllQuestions() throws Exception {
        Place p = new Place("search", Can.WATCH);
        p.file("/a/Mario Kart.zip", 50, 3).file("/b/mario.zip", 70, 1).file("/b/c/Super Mario.sfc", 60, 9).file("/b/c/supermario.txt", 10, 5).file("/Luigi.zip", 9, 8).folder("/mario");
        Search s = search(Query.ALL.name("mario"), p.spot("/"));
        Check.same("[/mario, /b/mario.zip, /a/Mario Kart.zip, /b/c/Super Mario.sfc, /b/c/supermario.txt]", found(s, Query.ALL.name("mario")).toString());
        int looks = p.looks();
        Check.same("[/Luigi.zip]", ask(s, Query.ALL.name("LUI")).toString());
        Check.same("[/mario, /b/c/Super Mario.sfc, /Luigi.zip, /b/c/supermario.txt, /a/Mario Kart.zip, /b/mario.zip, /a, /b, /b/c]".length(), ask(s, Query.ALL).toString().length());
        Check.same("[/b/c/supermario.txt, /b/c/Super Mario.sfc, /b/mario.zip, /a/Mario Kart.zip, /Luigi.zip]", ask(s, Query.ALL.what(Query.What.FILES).by(Query.By.NAME, true)).toString());
        Check.same("[/b/mario.zip, /b/c/Super Mario.sfc, /a/Mario Kart.zip, /b/c/supermario.txt, /Luigi.zip]", ask(s, Query.ALL.what(Query.What.FILES).by(Query.By.SIZE, false)).toString());
        Check.same("[/b/mario.zip, /a/Mario Kart.zip, /b/c/supermario.txt, /Luigi.zip, /b/c/Super Mario.sfc]", ask(s, Query.ALL.what(Query.What.FILES).by(Query.By.TIME, true)).toString());
        Check.same("[/b/c/Super Mario.sfc]", ask(s, Query.ALL.groups(Collections.singleton(Group.GAMES))).toString());

        s.ask(Query.ALL.expression(true).name("(x"));
        IndexTest.await("it says what is wrong", () -> s.results().wrong != null);
        Check.that(s.results().size() == 0 && !s.results().runs, "nothing is found then");
        Check.same("[/Luigi.zip]", ask(s, Query.ALL.expression(true).name("^lu.*zip$")).toString());
        Check.same(null, s.results().wrong);
        Check.same(looks, p.looks());
        Check.same(9, s.results().seen);
        s.close();
    }

    /** A folder without files and one that nobody can look into are not the same. */
    @Test
    public void saysWhyThereIsNothing() throws Exception {
        Place p = new Place("search", Can.WATCH);
        p.file("/a/1", 1).folder("/empty").folder("/shut");
        p.denied.add("/shut");
        Search empty = search(Query.ALL, p.spot("/empty")), none = search(Query.ALL, p.spot("/none")), shut = search(Query.ALL, p.spot("/shut"));
        Search both = search(Query.ALL, p.spot("/shut"), p.spot("/none")), some = search(Query.ALL, p.spot("/a"), p.spot("/none"));
        IndexTest.await("they end", () -> !none.results().runs && !shut.results().runs && !both.results().runs && !empty.results().runs);
        Check.same("This folder isn't there any more.", none.results().wrong);
        Check.same("This folder can't be read.", shut.results().wrong);
        Check.same("This folder can't be read.", both.results().wrong);
        Check.same(null, empty.results().wrong);
        finds(some, "/a/1");
        Check.same(null, some.results().wrong);
        p.remove("/a");
        Events.changed(p.id(), "/");
        IndexTest.await("it sees that", () -> "This folder isn't there any more.".equals(some.results().wrong));
        p.denied.clear();
        shut.again();
        IndexTest.await("it can be read now", () -> shut.results().wrong == null);
        for (Search s : Arrays.asList(empty, none, shut, both, some)) s.close();
    }

    @Test
    public void growsWhileItLooks() throws Exception {
        Place p = new Place("search");
        p.fill("/", 3, 5, 4, 7);
        p.delay = 10;
        Search s = search(Query.ALL.name("file 1"), p.spot("/"));
        int last = 0, steps = 0;
        boolean runs = true;
        while (runs) {
            Search.Results r = s.results();
            runs = r.runs || r.seen == 0;
            Check.that(r.size() >= last, "it only grows");
            if (r.size() > last) steps++;
            last = r.size();
            Thread.sleep(1);
        }
        Check.same(156, last);
        Check.that(steps > 2, steps + " steps");
        // A new question in the middle needs no new walk.
        s.again();
        Check.same(156, ask(s, Query.ALL.name("file 2")).size());
        s.close();
    }

    @Test
    public void followsWhatChanges() throws Exception {
        Place p = new Place("search", Can.WATCH);
        p.file("/a/cat.txt", 1, 5).file("/a/cat 2.txt", 1, 4).file("/b/dog.txt", 1).file("/c/d/cat 3.txt", 1, 3);
        Search s = search(Query.ALL.name("cat"), p.spot("/"));
        finds(s, "/a/cat.txt", "/a/cat 2.txt", "/c/d/cat 3.txt");
        int row = s.results().row(0), third = s.results().row(2);
        p.remove("/a/cat 2.txt").move("/b/dog.txt", "/b/cat.dog").file("/b/cat.new", 5, 9);
        Events.changed(p.id(), "/a");
        Events.changed(p.id(), "/b");
        finds(s, "/b/cat.dog", "/b/cat.new", "/a/cat.txt", "/c/d/cat 3.txt");
        Check.that(isThere(s, row) && s.table.item(row).path.equals("/a/cat.txt"), "it still has its row");

        // Nobody says it, but the user looks at it.
        s.watch(new int[]{row, third});
        IndexTest.await("it is watched", () -> p.watched().equals(Set.of("/a", "/c/d")));
        p.file("/c/d/cat.more", 1, 1);
        finds(s, "/b/cat.dog", "/b/cat.new", "/a/cat.txt", "/c/d/cat.more", "/c/d/cat 3.txt");
        p.remove("/a");
        Events.forget(p.id(), "/a");
        finds(s, "/b/cat.dog", "/b/cat.new", "/c/d/cat.more", "/c/d/cat 3.txt");
        Check.that(!isThere(s, row), "it is gone");
        Events.locked(p.id());
        finds(s);
        s.close();
        IndexTest.await("nobody watches", () -> p.watched().isEmpty());
    }

    /** Whoever looks for a text gets the files that fit otherwise, in the same order, as soon as each one is read. */
    @Test
    public void textInFiles() throws Exception {
        Place p = new Place("search", Can.WATCH);
        p.text("/a/one.txt", "first\nThe Cat sat").text("/a/two.md", "no such animal").text("/b/three.json", "{\"cat\": 1}").text("/cat.txt", "only the name").file("/photo.jpg", "cat".getBytes())
                .file("/empty.txt", 0).file("/program", new byte[]{'c', 'a', 't', 0}).text("/.hidden.txt", "cat").text("/denied.txt", "cat").link("/cat.link", "/a");
        p.denied.add("/denied.txt");
        Query q = Query.ALL.inside("cat").by(Query.By.NAME, false);
        Search s = search(q, p.spot("/"));
        Check.same("[/a/one.txt, /b/three.json]", found(s, q).toString());
        Search.Results r = s.results();
        Check.same("2: The [Cat] sat", r.find(r.row(0)).toString());
        Check.same("1: {\"[cat]\": 1}", r.find(r.row(1)).toString());
        Check.same(6, r.toRead);
        Check.same(6, r.read);
        Check.that(!p.opened.containsKey("/photo.jpg") && !p.opened.containsKey("/empty.txt") && !p.opened.containsKey("/.hidden.txt"), p.opened.toString());
        Check.same("[/a/one.txt]", ask(s, q.name("one")).toString());
        Check.same(1, p.opened.get("/a/one.txt"));

        // If somebody types on, only the files with the shorter text can have the longer one.
        Check.same("[/a/one.txt]", ask(s, q.inside("cat s")).toString());
        Check.same(2, p.opened.get("/a/one.txt"));
        Check.same(1, p.opened.get("/a/two.md"));
        Check.same("[/photo.jpg]", ask(s, q.groups(Collections.singleton(Group.PICTURES))).toString());

        Check.same("[/a/two.md]", ask(s, q.inside("animal")).toString());
        int opened = p.opened.get("/a/one.txt");
        p.text("/a/one.txt", "Animals").remove("/a/two.md").text("/a/new.txt", "an animal");
        Events.changed(p.id(), "/a");
        finds(s, "/a/new.txt", "/a/one.txt");
        Check.same(opened + 1, p.opened.get("/a/one.txt"));
        Check.same("1: [Animal]s", s.results().find(s.results().row(1)).toString());
        Check.same(0, ask(s, q.inside("no such thing")).size());
        Check.same(7, ask(s, q.inside("")).size() - 4);
        Check.same(null, s.results().find(s.results().row(0)));
        s.close();
        IndexTest.await("nothing stays open", () -> p.busy.get() == 0);
    }

    @Test
    public void aBigFileDoesntHoldItUp() throws Exception {
        Place p = new Place("search");
        p.file("/big.log", 1L << 50, 9, x -> (byte) 'x').text("/small.txt", "the cat");
        Query q = Query.ALL.inside("cat");
        Search s = search(q, p.spot("/"));
        IndexTest.await("the other one is found", () -> s.results().size() == 1);
        Check.that(s.results().runs && s.results().read == 1 && s.results().toRead == 2, "and it goes on");
        s.ask(Query.ALL.inside("dog"));
        IndexTest.await("the next question", () -> s.results().query.inside().equals("dog") && s.results().read == 1);
        Check.same(2, ask(s, Query.ALL).size());
        IndexTest.await("nobody reads any more", () -> p.busy.get() == 0);
        s.ask(q);
        IndexTest.await("it reads again", () -> s.results().size() == 1);
        s.close();
        IndexTest.await("it ends at once", () -> p.busy.get() == 0);
    }

    @Test
    public void placesThatGoAway() throws Exception {
        Place a = new Place("search"), b = new Place("search");
        a.fill("/", 2, 4, 3, 5);
        b.file("/big.log", 1L << 50, 9, x -> (byte) 'x').text("/cat.txt", "cat");
        Query q = Query.ALL.inside("cat");
        Search s = search(q, a.spot("/"), b.spot("/"));
        IndexTest.await("it reads the big one", () -> s.results().size() == 1 && b.bytesRead.get() > 1000);
        b.closed = SourceException.Kind.OFFLINE;
        Check.same("[/cat.txt]", found(s, q).toString());
        Check.same(SourceException.Kind.OFFLINE, SourceException.kind(s.lost().get(b.id())));
        b.closed = null;
        s.again();
        IndexTest.await("it tries again", () -> s.results().runs && s.lost().isEmpty());
        s.leave(b.id());
        finds(s);
        Check.same(63, ask(s, Query.ALL.what(Query.What.FILES)).size());
        s.close();
    }

    /** Nobody finds a piece of a vault, however deep it lies and however he asks. */
    @Test
    public void aVaultIsOneThing() throws Exception {
        Place p = new Place("search", Can.WATCH);
        p.text("/Safe box/vault.key", "needle".repeat(Place.KEY / 6)).text("/Safe box/d/ab/cd/piece 1", "needle " + "x".repeat(9000));
        p.text("/Safe box/d/ab/ef/piece 2", "the needle").text("/Safe box/d/xy/piece 3", "the needle");
        p.text("/notes/piece 4", "the needle").text("/notes/deep/piece 5", "a needle").file("/box/vault.key/x", 1);
        Query name = Query.ALL.name("piece").hidden(true);
        Search s = search(name, p.spot("/"));
        Check.same("[/notes/deep/piece 5, /notes/piece 4]", sorted(found(s, name)));
        Check.same("[/notes/deep/piece 5, /notes/piece 4]", sorted(ask(s, Query.ALL.inside("needle").hidden(true))));
        Check.same("[/notes/piece 4, /notes/deep/piece 5, /box/vault.key/x]", ask(s, Query.ALL.what(Query.What.FILES).by(Query.By.SIZE, false)).toString());
        Check.same("[/Safe box, /box]", sorted(ask(s, Query.ALL.name("box"))));
        Check.same("[/box/vault.key]", sorted(ask(s, Query.ALL.name("vault"))));
        Check.that(!p.looks.containsKey("/Safe box/d") && !p.opened.toString().contains("Safe"), "it doesn't even look: " + p.looks + p.opened);

        // Somebody asks from inside.
        List<Search> inside = new ArrayList<>();
        for (String from : new String[]{"/Safe box", "/Safe box/d/ab", "/Safe box/d/xy"}) {
            Search t = search(name, p.spot(from));
            inside.add(t);
            IndexTest.await("it says why", () -> t.results().wrong != null && !t.results().runs);
            Check.same("0 This folder belongs to a vault. Open the vault to search in it.", t.results().size() + " " + t.results().wrong);
        }
        Check.that(!p.looks.containsKey("/Safe box/d/ab"), "nobody looks there");

        // A key comes, and another one goes.
        s.ask(name);
        p.key("/notes", "VAULT.key");
        Events.changed(p.id(), "/notes");
        finds(s);
        p.key("/Safe box", "vault.key");
        Events.changed(p.id(), "/Safe box");
        finds(s, "/Safe box/d/ab/cd/piece 1", "/Safe box/d/ab/ef/piece 2", "/Safe box/d/xy/piece 3");
        finds(inside.get(0), "/Safe box/d/ab/cd/piece 1", "/Safe box/d/ab/ef/piece 2", "/Safe box/d/xy/piece 3");
        finds(inside.get(1), "/Safe box/d/ab/cd/piece 1", "/Safe box/d/ab/ef/piece 2");
        Check.same(null, inside.get(1).results().wrong);
        p.key("/Safe box/d/ab", "vault.key");
        Events.changed(p.id(), "/Safe box/d/ab");
        finds(s, "/Safe box/d/xy/piece 3");
        finds(inside.get(1));
        finds(inside.get(2), "/Safe box/d/xy/piece 3");
        // Nobody searches above it, but the key there counts.
        p.key("/Safe box", "vault.key");
        Events.changed(p.id(), "/Safe box");
        finds(inside.get(2));
        IndexTest.await("it says why", () -> inside.get(2).results().wrong != null);
        for (Search t : inside) t.close();
        s.close();
    }

    /** Whoever copies a vault may bring its pieces first, and then nothing but their names says what they are. */
    @Test
    public void halfAVault() throws Exception {
        Place p = new Place("search");
        String one = Place.piece(1), two = Place.piece(2);
        p.text("/Safe/data/" + one + "/needle 1", "needle").text("/Safe/data/" + two + "/ab/needle 2", "needle").text("/Safe/New/" + one, "needle").text("/Safe/New/needle 3", "needle");
        p.text("/Safe/needle 4", "needle").text("/Safe/vault.key", "needle").text("/data/needle 5", "needle").text("/new/needle 6", "needle");
        Query name = Query.ALL.name("needle").hidden(true), text = Query.ALL.inside("needle").hidden(true);
        Search s = search(name, p.spot("/"));
        Check.same("[/Safe/needle 4, /data/needle 5, /new/needle 6]", sorted(found(s, name)));
        Check.same("[/Safe/needle 4, /Safe/vault.key, /data/needle 5, /new/needle 6]", sorted(ask(s, text)));
        Check.same("[/Safe/New, /new]", sorted(ask(s, Query.ALL.name("new"))));
        Check.that(!p.looks.toString().contains(one) && !p.opened.toString().contains(one), "nobody looks into a piece: " + p.looks + p.opened);
        for (String from : new String[]{"/Safe/data", "/Safe/data/" + one, "/Safe/data/" + two + "/ab", "/Safe/New"}) {
            Search t = search(name, p.spot(from));
            IndexTest.await("it says why", () -> t.results().wrong != null && !t.results().runs);
            Check.same("0 This folder belongs to a vault. Open the vault to search in it.", t.results().size() + " " + t.results().wrong);
            t.close();
        }

        p.key("/Safe", "vault-abcdefgh.key");
        Events.changed(p.id(), "/Safe");
        IndexTest.await("the key is there", () -> sorted(ask(s, text)).equals("[/data/needle 5, /new/needle 6]"));
        s.close();
    }

    /** What is in an open vault is a place of its own, although its pieces lie in a folder that is one thing. */
    @Test
    public void anOpenVault() throws Exception {
        Place disk = new Place("search"), vault = new Place("vault", Can.WRITE, Can.PRIVATE);
        disk.file("/Safe/vault.key", Place.KEY).file("/Safe/data/" + Place.piece(1) + "/1", 100);
        vault.inside = disk.spot("/Safe/vault.key");
        vault.text("/needle 1", "needle").text("/letters/needle 2", "a needle").text("/letters/b", "needle");
        // Otherwise it would be closed after the first search.
        FileSource open = Sources.hold(vault);
        for (String from : new String[]{"/", "/letters"}) {
            Search s = search(Query.ALL.name("needle"), vault.spot(from));
            Check.same(from.equals("/") ? "[/letters/needle 2, /needle 1]" : "[/letters/needle 2]", sorted(found(s)));
            Check.same(from.equals("/") ? 3 : 2, ask(s, Query.ALL.inside("needle")).size());
            s.close();
        }
        Check.that(disk.looks.isEmpty(), "nobody looks around it");
        Sources.release(open);
    }

    private static String sorted(List<String> paths) {
        return new TreeSet<>(paths).toString();
    }

    @Test
    public void nothingIsReadUnasked() throws Exception {
        Place p = new Place("search", Can.FAR);
        p.fill("/", 2, 3, 3, 5);
        Search s = new Search(Collections.singletonList(p.spot("/")), null, () -> { });
        Check.that(s.isFar(), "it is far away");
        s.ask(Query.ALL.name("file"));
        IndexTest.await("there is an answer", () -> s.results().query.name().equals("file"));
        Check.that(s.results().size() == 0 && !s.results().runs && p.looks() == 0, "nothing was read");
        s.start();
        Check.same(39, found(s).size());
        int looks = p.looks();
        s.watch(new int[]{s.results().row(0)});
        Thread.sleep(50);
        Check.same(looks, p.looks());
        Check.that(p.opened.isEmpty() && p.most.get() <= 2, "no file, and not too much at once");
        s.close();
    }

    /** Whatever happens meanwhile, the answer is what one walk at the end would find. */
    @Test(seconds = 300)
    public void anything() throws Exception {
        String[] words = {"cat", "Cat 2", "dog", "Café", "a", ".b", "x1.txt", "x10.txt", "x2.md", "photo.jpg", "film.mp4", "roms", "new", "data"};
        String[] texts = {"", "the cat", "a dog\nand a cat", "nothing", "CATS", "x"};
        for (int seed = 0; seed < Integer.getInteger("test.seeds", 40); seed++) {
            Random random = new Random(seed);
            Place p = new Place("search", random.nextBoolean() ? new Can[]{Can.WATCH} : new Can[0]);
            for (int i = 0; i < 40; i++) p.text(folder(p, random) + "/" + words[random.nextInt(words.length)] + i, texts[random.nextInt(texts.length)]);
            p.delay = random.nextInt(3);
            Search s = search(query(random), p.spot("/"));
            for (int i = 0; i < 25; i++) {
                if (random.nextInt(3) == 0) s.ask(query(random));
                List<FileItem> all = p.items("/");
                FileItem one = all.isEmpty() ? null : all.get(random.nextInt(all.size()));
                switch (random.nextInt(5)) {
                    case 4:
                        List<String> folders = p.folders("/");
                        String f = folders.get(random.nextInt(folders.size()));
                        if (f.equals("/")) break;
                        p.key(f, "vault.key");
                        Events.changed(p.id(), f);
                        break;
                    case 0:
                        String in = folder(p, random);
                        p.text(in + "/" + (random.nextInt(5) == 0 ? Place.piece(random.nextInt(3)) : words[random.nextInt(words.length)] + "-" + i), texts[random.nextInt(texts.length)]);
                        Events.changed(p.id(), in.isEmpty() ? "/" : in);
                        break;
                    case 1:
                        if (one == null) break;
                        p.remove(one.path);
                        Events.changed(p.id(), FilePath.parent(one.path));
                        break;
                    case 2:
                        if (one == null || one.folder) break;
                        p.file(one.path, texts[random.nextInt(texts.length)].getBytes());
                        p.file(one.path, p.read(one.path).length(), i, pos -> (byte) "another cat".charAt((int) pos % 11));
                        Events.changed(p.id(), FilePath.parent(one.path));
                        break;
                    default:
                        Thread.sleep(random.nextInt(30));
                }
            }
            Query q = query(random);
            s.ask(q);
            try {
                long end = System.nanoTime() + 10_000_000_000L;
                while (!new TreeSet<>(found(s, q)).equals(want(p, q))) {
                    if (System.nanoTime() > end) Check.same(want(p, q).toString(), new TreeSet<>(found(s, q)).toString());
                    Thread.sleep(5);
                }
                inOrder(s, q);
            } catch (AssertionError e) {
                throw new AssertionError("seed " + seed + ": " + q, e);
            } finally {
                s.close();
            }
        }
    }

    private static String folder(Place p, Random random) {
        List<String> all = p.folders("/");
        String f = all.get(random.nextInt(all.size()));
        if (random.nextInt(4) == 0) f = FilePath.join(f, random.nextInt(9) == 0 ? "roms" : random.nextInt(3) == 0 ? IndexTest.ODD[random.nextInt(IndexTest.ODD.length)] : "f" + random.nextInt(4));
        return f.equals("/") ? "" : f;
    }

    private static Query query(Random random) {
        Query q = Query.ALL.by(Query.By.values()[random.nextInt(4)], random.nextInt(4) == 0);
        if (random.nextInt(2) == 0) q = q.name(new String[]{"cat", "a", "x1", "c t", "*.txt*", "é"}[random.nextInt(6)]);
        if (random.nextInt(2) == 0) q = q.inside(new String[]{"cat", "ca", "a", "dog and", "cats"}[random.nextInt(5)]);
        if (random.nextInt(4) == 0) q = q.what(Query.What.values()[random.nextInt(3)]);
        if (random.nextInt(4) == 0) q = q.size(random.nextInt(8), 8 + random.nextInt(20));
        if (random.nextInt(4) == 0) q = q.time(random.nextInt(20), Query.NO_END);
        if (random.nextInt(4) == 0) q = q.groups(Arrays.asList(Group.DOCUMENTS, Group.PICTURES, Group.GAMES));
        return q.hidden(random.nextBoolean());
    }

    private static Set<String> want(Place p, Query q) {
        Set<String> out = new TreeSet<>();
        Predicate<String> names = ViewMode.names(q.name());
        for (FileItem i : p.items("/")) {
            boolean games = false;
            for (String n : FilePath.parent(i.path).split("/")) games |= n.equals("roms");
            if (!names.test(i.name) || !q.hidden() && i.path.contains("/.")) continue;
            if (q.what() == Query.What.FILES && i.folder || q.what() == Query.What.FOLDERS && !i.folder) continue;
            if (i.folder && (!q.groups().isEmpty() || q.min() > 0 || q.max() != Query.NO_END)) continue;
            if (!q.groups().isEmpty() && !q.groups().contains(Group.of(Kind.of(i), games))) continue;
            if (!i.folder && (i.size < q.min() || i.size > q.max()) || i.modified < q.from() || i.modified > q.until()) continue;
            if (!q.inside().isEmpty()) {
                if (i.folder || !TextSearch.plain(p.read(i.path)).contains(TextSearch.plain(q.inside()))) continue;
                if (q.groups().isEmpty() && (Kind.of(i) == Kind.IMAGE || Kind.of(i) == Kind.VIDEO)) continue;
            }
            out.add(i.path);
        }
        return out;
    }

    private static void inOrder(Search s, Query q) {
        Search.Results r = s.results();
        for (int i = 1; i < r.size(); i++) {
            FileItem a = s.table.item(r.row(i - 1)), b = s.table.item(r.row(i));
            if (q.turned()) {
                FileItem swap = a;
                a = b;
                b = swap;
            }
            if (q.by() == Query.By.TIME) Check.that(a.modified >= b.modified, a + " before " + b);
            if (q.by() == Query.By.SIZE && !a.folder && !b.folder) Check.that(a.size >= b.size, a + " before " + b);
            char[] x = Fold.of(a.name).toCharArray(), y = Fold.of(b.name).toCharArray();
            if (q.by() == Query.By.NAME) Check.that(Natural.compare(x, x.length, y, y.length) <= 0, a + " before " + b);
        }
    }

    @Test(seconds = 120)
    public void withTheQueueOnTheDisk() throws Exception {
        File root = Check.folder();
        int many = Integer.getInteger("test.many", 5000);
        WalkerTest.fill(root, many);
        Files.write(new File(root, "part 1/group 0/read me.txt").toPath(), "The needle is here".getBytes());
        DeviceSource d = new DeviceSource("search-disk", "Disk", root, null);
        Sources.put(d);
        Ops ops = new Ops(null);
        Search s = new Search(Collections.singletonList(new Spot(d, "/")), ops, () -> { });
        long began = System.nanoTime();
        s.ask(Query.ALL.name("number 7"));
        s.start();
        int hits = found(s, Query.ALL.name("number 7")).size();
        long walk = (System.nanoTime() - began) / 1_000_000;
        Check.that(hits > many / 15, hits + " hits");
        began = System.nanoTime();
        Check.same("[/part 1/group 0/read me.txt]", ask(s, Query.ALL.inside("needle")).toString());
        System.out.println("  " + many + " files: " + walk + " ms to walk, " + (System.nanoTime() - began) / 1_000_000 + " ms to look into all of them");

        int row = s.results().row(0);
        Job j = ops.move(d.id(), Collections.singletonList("/part 1/group 0"), d.id(), "/");
        IndexTest.await("the move ends", () -> j.state().ended());
        finds(s, "/group 0/read me.txt");
        Check.same(row, s.results().row(0));
        Check.same("1: The [needle] is here", s.results().find(row).toString());
        Job k = ops.rename(d.id(), Collections.singletonMap("/group 0/read me.txt", "/group 0/needle.txt"));
        IndexTest.await("the new name", () -> k.state().ended());
        finds(s, "/group 0/needle.txt");
        s.close();
    }

    /** A million files are searched while somebody types. */
    @Test(seconds = 120)
    public void aMillionFiles() throws Exception {
        Place p = new Place("search");
        p.madeDeep = 4;
        p.madeFolders = 12;
        p.madeFiles = 45;
        long began = System.nanoTime();
        Search s = search(Query.ALL.name("file 7"), p.spot("/"));
        int hits = found(s, Query.ALL.name("file 7")).size();
        StringBuilder out = new StringBuilder("  " + s.results().seen + " files, " + hits + " hits: " + (System.nanoTime() - began) / 1_000_000 + " ms");
        for (Query q : new Query[]{Query.ALL, Query.ALL.name("1"), Query.ALL.name("1").by(Query.By.NAME, false), Query.ALL.name("le 2").by(Query.By.SIZE, true)}) {
            began = System.nanoTime();
            s.ask(q);
            IndexTest.await("the answer", () -> s.results().query == q);
            out.append(", ").append(s.results().size()).append(" in ").append((System.nanoTime() - began) / 1_000_000).append(" ms");
        }
        System.out.println(out);
        s.close();
    }

    @Test
    public void emptyAndOdd() throws Exception {
        Place p = new Place("search");
        p.file("/ leading", 1).file("/new\nline.txt", 1).file("/a'b\"c", 1).file("/%_*", 1);
        Search s = search(Query.ALL.name("line"), p.spot("/"), p.spot("/"));
        Check.same("[/new\nline.txt]", found(s).toString());
        Check.same("[/a'b\"c]", ask(s, Query.ALL.name("b\u201dC")).toString());
        Check.same("[/%_*]", ask(s, Query.ALL.expression(true).name("\\*")).toString());
        Check.same("[/%_*]", ask(s, Query.ALL.name("%_")).toString());
        s.close();
        s.close();
        Search none = new Search(Collections.singletonList(p.spot("/not there")), null, () -> { });
        Search.Results first = none.results();
        none.start();
        IndexTest.await("it ends", () -> none.results() != first && !none.results().runs);
        Check.same(0, none.results().size());
        none.close();
    }
}
