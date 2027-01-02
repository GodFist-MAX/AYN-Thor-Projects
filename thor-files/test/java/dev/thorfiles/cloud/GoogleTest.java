package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** What only Google Drive has: several items with one name, documents without a file, shortcuts, and late lists. */
public class GoogleTest {
    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String read(Branch b, String path) throws Exception {
        return new String(SourceContract.read(b, path), StandardCharsets.UTF_8);
    }

    private static Set<String> names(Branch b, String folder) throws Exception {
        return new TreeSet<>(SourceContract.list(b, folder).keySet());
    }

    private static String mark(StandIn.Item i) {
        return i.id.substring(i.id.length() - 6);
    }

    private static Set<String> set(String... all) {
        return new TreeSet<>(Arrays.asList(all));
    }

    private interface Body {
        void run(ServicesTest.Place p, GoogleStandIn g, String box) throws Exception;
    }

    private static void drive(Body body) throws Exception {
        Api.pause = 5;
        try (ServicesTest.Place p = ServicesTest.google()) {
            GoogleStandIn g = (GoogleStandIn) p.standIn;
            body.run(p, g, g.child(g.root, "box", false).id);
        }
    }

    @Test
    public void reachesEveryItemOfTheSameName() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item one = g.file(box, "report.pdf", b("one")), two = g.file(box, "report.pdf", b("two"));
            StandIn.Item a = g.folder(box, "Photos"), c = g.folder(box, "Photos");
            g.file(a.id, "in a.txt", b("a"));
            g.file(c.id, "in c.txt", b("c"));
            g.file(box, "single.txt", b("single"));
            String r1 = "report [" + mark(one) + "].pdf", r2 = "report [" + mark(two) + "].pdf", fa = "Photos [" + mark(a) + "]", fc = "Photos [" + mark(c) + "]";
            Check.same(set(r1, r2, fa, fc, "single.txt"), names(p.branch, "/box"));
            Check.same("one", read(p.branch, "/box/" + r1));
            Check.same("two", read(p.branch, "/box/" + r2));
            Check.same(set("in a.txt"), names(p.branch, "/box/" + fa));
            Check.same("c", read(p.branch, "/box/" + fc + "/in c.txt"));

            // After a restart, nobody has seen the folder yet, and the paths still lead to the same items.
            p.restart();
            Check.same("two", read(p.branch, "/box/" + r2));
            Check.same("a", read(p.branch, "/box/" + fa + "/in a.txt"));
            SourceContract.write(p.branch, "/box/" + fc + "/new.txt", b("new"), false);
            Check.same("new", new String(g.data(c.id, "new.txt"), StandardCharsets.UTF_8));

            // The plain name doesn't say which one it means, so nothing is changed on a guess.
            p.restart();
            Check.that(p.branch.stat("/box/report.pdf", Stop.NEVER) != null, "something is there");
            for (SourceException e : Arrays.asList(
                    Check.fails(Kind.UNSUPPORTED, () -> read(p.branch, "/box/report.pdf")),
                    Check.fails(Kind.UNSUPPORTED, () -> p.branch.delete("/box/report.pdf", Stop.NEVER)),
                    Check.fails(Kind.UNSUPPORTED, () -> p.branch.move("/box/report.pdf", "/box/x.pdf", Stop.NEVER)),
                    Check.fails(Kind.UNSUPPORTED, () -> SourceContract.write(p.branch, "/box/report.pdf", b("x"), true)))) {
                Check.same("Several items are called “report.pdf”. Refresh the folder to see them one by one.", e.getMessage());
            }
            Check.fails(Kind.EXISTS, () -> SourceContract.write(p.branch, "/box/report.pdf", b("x"), false));

            // Replacing and renaming one of them leaves the other alone.
            SourceContract.write(p.branch, "/box/" + r1, b("one, changed"), true);
            Check.same("one, changed", new String(one.data, StandardCharsets.UTF_8));
            Check.same("two", new String(two.data, StandardCharsets.UTF_8));
            p.branch.delete("/box/" + r2, Stop.NEVER);
            Check.same(set("report.pdf", fa, fc, "single.txt"), names(p.branch, "/box"));
            Check.same("one, changed", read(p.branch, "/box/report.pdf"));
            Check.same("one, changed", read(p.branch, "/box/" + r1));
            p.branch.move("/box/" + fa, "/box/Photos 2026", Stop.NEVER);
            Check.same("Photos 2026", a.name);
            Check.same(set("report.pdf", "Photos 2026", "Photos", "single.txt"), names(p.branch, "/box"));
        });
    }

    /** "report [x7Kd2a].pdf" becomes "invoice.pdf" and not "invoice [x7Kd2a].pdf" there. */
    @Test
    public void leavesItsMarkOutOfTheRealName() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item one = g.file(box, "report.pdf", b("one")), two = g.file(box, "report.pdf", b("two"));
            String m = " [" + mark(one) + "]";
            names(p.branch, "/box");
            p.branch.move("/box/report" + m + ".pdf", "/box/invoice" + m + ".pdf", Stop.NEVER);
            Check.same("invoice.pdf", one.name);
            Check.same("one", read(p.branch, "/box/invoice.pdf"));
            p.branch.makeFolder("/box/sub", Stop.NEVER);
            p.branch.move("/box/report [" + mark(two) + "].pdf", "/box/sub/report [" + mark(two) + "].pdf", Stop.NEVER);
            Check.same("report.pdf", two.name);

            // A file can really be called like that. Then it isn't a mark.
            StandIn.Item real = g.file(box, "notes" + m + ".txt", b("real"));
            Check.same("real", read(p.branch, "/box/notes" + m + ".txt"));
            p.branch.move("/box/notes" + m + ".txt", "/box/words" + m + ".txt", Stop.NEVER);
            Check.same("words" + m + ".txt", real.name);
        });
    }

    @Test
    public void tellsAFileFromAMarkedOne() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item one = g.file(box, "a.txt", b("one")), two = g.file(box, "a.txt", b("two"));
            StandIn.Item trap = g.file(box, "a [" + mark(one) + "].txt", b("trap"));
            Map<String, FileItem> all = SourceContract.list(p.branch, "/box");
            Check.same(3, all.size(), all.keySet().toString());
            Set<String> read = new TreeSet<>();
            for (String name : all.keySet()) read.add(read(p.branch, "/box/" + name));
            Check.same(set("one", "two", "trap"), read);
            Check.same("trap", read(p.branch, "/box/" + trap.name));
            Check.that(all.containsKey("a [" + mark(two) + "].txt"), all.keySet().toString());
        });
    }

    @Test
    public void readsDocumentsAsFiles() throws Exception {
        drive((p, g, box) -> {
            g.document(box, "Plan", "document");
            StandIn.Item costs = g.document(box, "Costs 1.5", "spreadsheet");
            g.document(box, "Talk", "presentation");
            g.document(box, "Sketch", "drawing");
            g.document(box, "Survey", "form");
            Map<String, FileItem> all = SourceContract.list(p.branch, "/box");
            Check.same(set("Plan.docx", "Costs 1.5.xlsx", "Talk.pptx", "Sketch.png", "Survey"), new TreeSet<>(all.keySet()));
            Check.same(-1L, all.get("Plan.docx").size, "nobody knows the size before it is made");
            Check.same("exported Plan", read(p.branch, "/box/Plan.docx"));
            p.restart();
            Check.same("exported Costs 1.5", read(p.branch, "/box/Costs 1.5.xlsx"));
            SourceException e = Check.fails(Kind.UNSUPPORTED, () -> read(p.branch, "/box/Survey"));
            Check.same("“Survey” only exists on Google's own pages. Show it on the web.", e.getMessage());

            // Renaming keeps the ending out of the document's own name, with and without it.
            p.branch.move("/box/Costs 1.5.xlsx", "/box/Costs 2.xlsx", Stop.NEVER);
            Check.same("Costs 2", costs.name);
            p.branch.move("/box/Costs 2.xlsx", "/box/Costs 3", Stop.NEVER);
            Check.same("Costs 3", costs.name);
            Check.same("exported Costs 1.5", read(p.branch, "/box/Costs 3.xlsx"));

            // A file can't take the place of a document, and a real file with the same name comes first.
            Check.fails(Kind.UNSUPPORTED, () -> SourceContract.write(p.branch, "/box/Talk.pptx", b("x"), true));
            StandIn.Item real = g.file(box, "Plan.docx", b("a real one"));
            Check.same("a real one", read(p.branch, "/box/Plan.docx"));
            all = SourceContract.list(p.branch, "/box");
            Check.same((long) real.data.length, all.get("Plan.docx").size);
            Check.same(6, all.size(), all.keySet().toString());
            for (String name : all.keySet()) if (name.startsWith("Plan [")) Check.same("exported Plan", read(p.branch, "/box/" + name));

            g.document(box, "Huge", "document").more.put("huge", "1");
            Check.same("Google only turns documents of up to 10 MB into a file. “Huge.docx” is bigger.",
                    Check.fails(Kind.TOO_BIG, () -> read(p.branch, "/box/Huge.docx")).getMessage());

            String copy = "/box/Plan copy.docx";
            for (String name : all.keySet()) if (name.startsWith("Plan [")) Check.that(p.branch.copyInside("/box/" + name, copy, Stop.NEVER), "copies");
            Check.same("application/vnd.google-apps.document", g.child(box, "Plan copy", false).more.get("mime"));
        });
    }

    /** Google gives out what it has, which nobody can open, and what belongs to the key stays there with the file. */
    @Test
    public void readsNothingThatACompanyHasEncrypted() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item i = g.encrypted(box, "contract.pdf", b("nobody can read this"));
            for (boolean seen : new boolean[] {false, true}) {
                if (seen) Check.same(-1L, SourceContract.list(p.branch, "/box").get("contract.pdf").size);
                Check.same("“contract.pdf” is encrypted. Only Google Drive itself can open it.",
                        Check.fails(Kind.UNSUPPORTED, () -> read(p.branch, "/box/contract.pdf")).getMessage());
            }
            Check.same("“contract.pdf” is encrypted and can't be replaced by a file.",
                    Check.fails(Kind.UNSUPPORTED, () -> SourceContract.write(p.branch, "/box/contract.pdf", b("x"), true)).getMessage());
            // In another place there, it is still the same file.
            p.branch.makeFolder("/box/old", Stop.NEVER);
            p.branch.move("/box/contract.pdf", "/box/old/2026.pdf", Stop.NEVER);
            Check.same("2026.pdf", i.name);
            p.branch.trash("/box/old/2026.pdf", Stop.NEVER);
            Check.that(i.trashed, "it can go into the trash");
        });
    }

    /** In a shared folder, somebody can keep one to himself. Google sends an empty list for it, and no error. */
    @Test
    public void saysWhatItDoesntShow() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item trip = g.folder(box, "Trip"), ben = g.folder(trip.id, "Bens photos");
            g.file(ben.id, "photo.jpg", b("photo"));
            g.folder(trip.id, "empty");
            ben.more.put("limited", "1");
            Check.same(set("Bens photos", "empty"), names(p.branch, "/box/Trip"));
            Check.same("Google Drive doesn't show what is in “Bens photos”.", Check.fails(Kind.DENIED, () -> names(p.branch, "/box/Trip/Bens photos")).getMessage());
            Check.same(set(), names(p.branch, "/box/Trip/empty"));
            Check.same(set(), names(p.branch, "/Shared with me"));
        });
    }

    @Test
    public void followsShortcuts() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item far = g.folder(g.root, "Far"), deep = g.folder(far.id, "Deep"), file = g.file(deep.id, "a.txt", b("far away"));
            g.link(box, "to file", file);
            g.link(box, "to folder", deep);
            StandIn.Item lost = g.file(box, "lost.txt", b("x"));
            g.link(box, "dead", lost);
            lost.trashed = true;
            Map<String, FileItem> all = SourceContract.list(p.branch, "/box");
            Check.that(all.get("to folder").link && !all.get("to folder").folder, "a link isn't a folder itself");
            Check.same("far away", read(p.branch, "/box/to file"));
            Check.same("/Far/Deep/a.txt", p.branch.follow("/box/to file", Stop.NEVER));
            Check.same("/Far/Deep", p.branch.follow("/box/to folder", Stop.NEVER));
            Check.same(null, p.branch.follow("/box/dead", Stop.NEVER));
            Check.fails(Kind.NOT_FOUND, () -> read(p.branch, "/box/dead"));
            Check.fails(Kind.UNSUPPORTED, () -> read(p.branch, "/box/to folder"));

            p.branch.move("/box/to folder", "/box/renamed", Stop.NEVER);
            Check.same("Deep", deep.name, "the folder behind it keeps its name");
            p.branch.delete("/box/renamed", Stop.NEVER);
            Check.that(!deep.trashed && !file.trashed, "only the link went into the trash");

            // Replacing a link puts a file in its place and leaves alone what it leads to.
            SourceContract.write(p.branch, "/box/to file", b("here"), true);
            Check.same("far away", new String(file.data, StandardCharsets.UTF_8));
            Check.same("here", read(p.branch, "/box/to file"));
            Check.that(!p.branch.stat("/box/to file", Stop.NEVER).link, "it is a file now");
        });
    }

    @Test
    public void showsWhatOthersShare() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item trip = g.folder("somebody's folder", "Trip"), photo = g.file(trip.id, "photo.jpg", b("photo"));
            for (StandIn.Item i : Arrays.asList(trip, photo)) i.more.put("owner", "ben@example.com");
            trip.more.put("shared", "1");
            g.link(box, "to Trip", trip);
            Check.same(set("box", "Shared with me"), names(p.branch, "/"));
            Check.same(set("Trip"), names(p.branch, "/Shared with me"));
            Check.same("photo", read(p.branch, "/Shared with me/Trip/photo.jpg"));
            Check.same("/Shared with me/Trip", p.branch.follow("/box/to Trip", Stop.NEVER));
            Check.same("Only its owner can delete “photo.jpg”.", Check.fails(Kind.DENIED, () -> p.branch.delete("/Shared with me/Trip/photo.jpg", Stop.NEVER)).getMessage());
            Check.fails(Kind.DENIED, () -> SourceContract.write(p.branch, "/Shared with me/new.txt", b("x"), false));
            Check.fails(Kind.DENIED, () -> p.branch.makeFolder("/Shared with me/new", Stop.NEVER));
            Check.fails(Kind.DENIED, () -> p.branch.move("/Shared with me", "/x", Stop.NEVER));
            Check.fails(Kind.DENIED, () -> p.branch.trash("/Shared with me", Stop.NEVER));
            Check.that(p.branch.copyInside("/Shared with me/Trip/photo.jpg", "/box/mine.jpg", Stop.NEVER), "a copy of it is the user's own");
            p.branch.delete("/box/mine.jpg", Stop.NEVER);
        });
    }

    /** For some seconds after a change, Google's lists still show what was there before. */
    @Test
    public void knowsItsOwnChangesBeforeTheListDoes() throws Exception {
        drive((p, g, box) -> {
            SourceContract.write(p.branch, "/box/old.txt", b("old"), false);
            SourceContract.write(p.branch, "/box/away.txt", b("away"), false);
            p.branch.makeFolder("/box/sub", Stop.NEVER);
            g.lag(true);
            SourceContract.write(p.branch, "/box/new.txt", b("new"), false);
            p.branch.delete("/box/old.txt", Stop.NEVER);
            p.branch.move("/box/away.txt", "/box/sub/here.txt", Stop.NEVER);
            p.branch.makeFolder("/box/sub 2", Stop.NEVER);
            Check.same(set("new.txt", "sub", "sub 2"), names(p.branch, "/box"));
            Check.same(set("here.txt"), names(p.branch, "/box/sub"));
            Check.same(null, p.branch.stat("/box/old.txt", Stop.NEVER));
            Check.same(null, p.branch.stat("/box/away.txt", Stop.NEVER));
            Check.same("new", read(p.branch, "/box/new.txt"));
            Check.fails(Kind.EXISTS, () -> SourceContract.write(p.branch, "/box/new.txt", b("x"), false));
            Check.fails(Kind.EXISTS, () -> p.branch.delete("/box/sub", Stop.NEVER));
            p.branch.delete("/box/sub/here.txt", Stop.NEVER);
            p.branch.delete("/box/sub", Stop.NEVER);
            g.lag(false);
            Check.same(set("new.txt", "sub 2"), names(p.branch, "/box"));
        });
    }

    @Test
    public void showsNamesThatAPathCantHave() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item slash = g.file(box, "AC/DC.mp3", b("music")), up = g.folder(box, ".."), line = g.file(box, "two\nlines", b("lines"));
            g.file(up.id, "in it's \\ folder.txt", b("in it"));
            g.file(box, "real／sign.txt", b("real"));
            Check.same(set("AC／DC.mp3", "．．", "two␊lines", "real／sign.txt"), names(p.branch, "/box"));
            p.restart();
            Check.same("music", read(p.branch, "/box/AC／DC.mp3"));
            Check.same("lines", read(p.branch, "/box/two␊lines"));
            Check.same("real", read(p.branch, "/box/real／sign.txt"));
            Check.same("in it", read(p.branch, "/box/．．/in it's \\ folder.txt"));
            p.branch.move("/box/AC／DC.mp3", "/box/AC／DC live.mp3", Stop.NEVER);
            Check.same("AC/DC live.mp3", slash.name);
            p.branch.delete("/box/two␊lines", Stop.NEVER);
            Check.that(line.trashed, "it is gone");
        });
    }

    @Test
    public void noticesWhenAFolderWasReplaced() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item old = g.folder(box, "sub");
            g.file(old.id, "a.txt", b("old"));
            Check.same("old", read(p.branch, "/box/sub/a.txt"));
            // Somebody deletes the folder on the web and makes a new one.
            old.trashed = true;
            StandIn.Item now = g.folder(box, "sub");
            g.file(now.id, "b.txt", b("new"));
            names(p.branch, "/box");
            Check.same("new", read(p.branch, "/box/sub/b.txt"));
            Check.same(null, p.branch.stat("/box/sub/a.txt", Stop.NEVER));
        });
    }

    /** To Google, a folder in the trash looks like an empty one. */
    @Test
    public void noticesWhenAFolderHasGone() throws Exception {
        drive((p, g, box) -> {
            StandIn.Item sub = g.folder(box, "sub"), a = g.file(sub.id, "a.txt", b("a"));
            Check.same(set("a.txt"), names(p.branch, "/box/sub"));
            sub.trashed = a.trashed = true;
            Check.same(set(), names(p.branch, "/box"));
            Check.fails(Kind.NOT_FOUND, () -> names(p.branch, "/box/sub"));
        });
    }

    /** The account's token goes along with each piece of an upload. */
    @Test
    public void sendsPiecesOnlyToGoogle() throws Exception {
        drive((p, g, box) -> {
            for (String at : new String[] {"https://www.googleapis.com.example.com/upload?id=1", "http://www.googleapis.com/upload?id=1", ""}) {
                p.server.instead(c -> c.query.contains("uploadType=resumable"), new Server.Answer(200).header("Location", at));
                Check.fails(Kind.UNSUPPORTED, () -> SourceContract.write(p.branch, "/box/a.txt", b("a"), false));
            }
            Check.same(0, p.server.count("PUT "));
        });
    }
}
