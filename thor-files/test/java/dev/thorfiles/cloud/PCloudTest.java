package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/** What only pCloud has: names that differ in their case, and files that arrive in one go or not at all. */
public class PCloudTest {
    private interface Body {
        void run(ServicesTest.Place p, PCloudStandIn c, String box) throws Exception;
    }

    private static void drive(Body body) throws Exception {
        Api.pause = 5;
        try (ServicesTest.Place p = ServicesTest.pcloud()) {
            PCloudStandIn c = (PCloudStandIn) p.standIn;
            body.run(p, c, c.child(PCloudStandIn.ROOT, "box", false).id);
        }
    }

    @Test
    public void tellsNamesApartByTheirCase() throws Exception {
        drive((p, c, box) -> {
            SourceContract.write(p.branch, "/box/a.txt", new byte[] {1}, false);
            SourceContract.write(p.branch, "/box/A.txt", new byte[] {2}, false);
            Check.same(new TreeSet<>(Arrays.asList("a.txt", "A.txt")), new TreeSet<>(SourceContract.list(p.branch, "/box").keySet()));
            Check.same(new byte[] {1}, SourceContract.read(p.branch, "/box/a.txt"));
            Check.same(new byte[] {2}, SourceContract.read(p.branch, "/box/A.txt"));
            Check.fails(Kind.EXISTS, () -> p.branch.move("/box/a.txt", "/box/A.txt", Stop.NEVER));
        });
    }

    /** Until all of a file is there and right, it has a name of its own, and nothing is replaced. */
    @Test
    public void leavesNoHalfFile() throws Exception {
        drive((p, c, box) -> {
            byte[] old = {1, 2, 3}, big = SourceContract.bytes(20_000_000, 2);
            SourceContract.write(p.branch, "/box/a.bin", old, false);
            for (byte[] now : Arrays.asList(new byte[] {4}, big)) {
                FileSink out = p.branch.write("/box/a.bin", now.length, true, Stop.NEVER);
                out.write(now, 0, now.length / 2);
                out.close();
                Check.same(old, c.data(box, "a.bin"), "given up in the middle");

                // The connection breaks when all but the answer is through. A big file can't be sent twice.
                p.server.trouble("PUT", Server.Trouble.UNANSWERED, now.length > 16 << 20 ? 1 : 0);
                if (now.length > 16 << 20) {
                    Check.fails(Kind.OFFLINE, () -> SourceContract.write(p.branch, "/box/a.bin", now, true));
                    Check.same(old, c.data(box, "a.bin"), "broken");
                }
                Check.same(Collections.singleton("a.bin"), SourceContract.list(p.branch, "/box").keySet(), "nothing else is left behind");
            }
            SourceContract.write(p.branch, "/box/a.bin", big, true);
            Check.same(big, c.data(box, "a.bin"));
        });
    }

    /** When the app ends right before the file gets its name, somebody has to know what to delete. */
    @Test
    public void saysWhereItsUnfinishedFileIs() throws Exception {
        drive((p, c, box) -> {
            FileSink out = p.branch.write("/box/a.txt", 3, false, Stop.NEVER);
            String part = out.part();
            Check.that(FileSink.isPart(FilePath.name(part)) && "/box".equals(FilePath.parent(part)), part);
            out.write(new byte[] {1, 2, 3});
            p.server.instead(q -> q.path.equals("/renamefile"), Server.Answer.json(200, Json.of("result", 2003, "error", "Access denied.")));
            Check.fails(Kind.DENIED, out::commit);
            Check.same(Collections.singleton(FilePath.name(part)), SourceContract.list(p.branch, "/box").keySet());
            p.branch.delete(part, Stop.NEVER);
            out.close();
            Check.same(0, SourceContract.list(p.branch, "/box").size());
        });
    }

    @Test
    public void checksAFileBeforeItReplacesAnything() throws Exception {
        drive((p, c, box) -> {
            byte[] old = {1, 2, 3};
            SourceContract.write(p.branch, "/box/a.bin", old, false);
            p.server.instead(q -> q.path.equals("/checksumfile"), Server.Answer.json(200, Json.of("result", 0, "sha1", "00".repeat(20))));
            Check.fails(Kind.DAMAGED, () -> SourceContract.write(p.branch, "/box/a.bin", new byte[] {4, 5, 6}, true));
            Check.same(old, c.data(box, "a.bin"));
            Check.same(Collections.singleton("a.bin"), SourceContract.list(p.branch, "/box").keySet());
        });
    }

    /** Renaming replaces without a question, so the app has to look before. */
    @Test
    public void replacesNothingUnasked() throws Exception {
        drive((p, c, box) -> {
            FileSink out = p.branch.write("/box/a.txt", 1, false, Stop.NEVER);
            out.write(1);
            StandIn.Item other = c.file(box, "a.txt", new byte[] {9});
            Check.fails(Kind.EXISTS, out::commit);
            out.close();
            Check.same(new byte[] {9}, other.data);
            Check.that(!other.trashed, "it is still there");
            SourceContract.write(p.branch, "/box/b.txt", new byte[] {1}, false);
            Check.fails(Kind.EXISTS, () -> p.branch.move("/box/b.txt", "/box/a.txt", Stop.NEVER));
            Check.same(2, SourceContract.list(p.branch, "/box").size());
        });
    }

    @Test
    public void needsNoTokenForContent() throws Exception {
        drive((p, c, box) -> {
            byte[] data = SourceContract.bytes(3_000_000, 4);
            SourceContract.write(p.branch, "/box/a.bin", data, false);
            p.server.calls.clear();
            Check.same(data, SourceContract.read(p.branch, "/box/a.bin"));
            Check.same(1, p.server.count("getfilelink"), "one address is enough for the whole file");
            Check.that(p.server.count("//c63.pcloud.com/") > 0, "and the content comes from there");
        });
    }

    /**
     * pCloud only has these files encrypted, and the key for each of them belongs to the file there. What another app
     * loads is of no use to anybody, and what it deletes is gone for good. So nothing happens in there, and nothing to it.
     */
    @Test
    public void changesNothingThatIsEncrypted() throws Exception {
        drive((p, c, box) -> {
            String crypto = "/box/Crypto Folder", name = "V2WCZRP2AL52VZDP2AP5PEL34M", file = crypto + "/" + name;
            StandIn.Item folder = c.encrypted(box, "Crypto Folder"), one = c.file(folder.id, name, SourceContract.bytes(4096, 1));
            StandIn.Item deep = c.folder(folder.id, "V3DEEP"), two = c.file(deep.id, name, SourceContract.bytes(50, 2));
            c.file(box, "a.txt", new byte[] {1});
            c.folder(box, "other");
            int all = c.items.size();
            List<Check.Body> deeds = Arrays.asList(
                    () -> SourceContract.list(p.branch, crypto),
                    () -> SourceContract.list(p.branch, crypto + "/V3DEEP"),
                    () -> p.branch.stat(file, Stop.NEVER),
                    () -> p.branch.stat(crypto + "/V3DEEP/" + name, Stop.NEVER),
                    () -> SourceContract.read(p.branch, file),
                    () -> SourceContract.write(p.branch, file, new byte[] {1}, true),
                    () -> SourceContract.write(p.branch, crypto + "/new.txt", new byte[] {1}, false),
                    () -> p.branch.makeFolder(crypto + "/new", Stop.NEVER),
                    () -> p.branch.move(file, "/box/" + name, Stop.NEVER),
                    () -> p.branch.move("/box/a.txt", crypto + "/a.txt", Stop.NEVER),
                    () -> p.branch.move(crypto, "/box/Private", Stop.NEVER),
                    () -> p.branch.move(crypto, "/box/other/Crypto Folder", Stop.NEVER),
                    () -> p.branch.copyInside(file, "/box/" + name, Stop.NEVER),
                    () -> p.branch.copyInside("/box/a.txt", crypto + "/a.txt", Stop.NEVER),
                    () -> p.branch.copyInside(crypto, "/box/other/Crypto Folder", Stop.NEVER),
                    () -> p.branch.delete(file, Stop.NEVER),
                    () -> p.branch.delete(crypto, Stop.NEVER),
                    () -> p.branch.trash(file, Stop.NEVER),
                    () -> p.branch.trash(crypto, Stop.NEVER),
                    () -> p.branch.setTime(file, 1_600_000_000_000L, Stop.NEVER),
                    () -> p.branch.setTime(crypto, 1_600_000_000_000L, Stop.NEVER));
            for (boolean seen : new boolean[] {false, true}) for (Check.Body deed : deeds) {
                p.restart();
                if (seen) SourceContract.list(p.branch, "/box");
                String which = "deed " + deeds.indexOf(deed) + (seen ? ", after a list" : ", right after the start");
                try {
                    Check.same("Only pCloud's own app can open this.", Check.fails(Kind.DENIED, deed).getMessage(), which);
                } catch (AssertionError e) {
                    throw new AssertionError(which + ": " + e.getMessage(), e);
                }
            }
            Check.same(all, c.items.size());
            Check.that(c.items.values().stream().noneMatch(i -> i.trashed), "nothing is gone");
            Check.same(Arrays.asList(box, "Crypto Folder", folder.id, name, deep.id, name, 1, 1),
                    Arrays.asList(folder.parent, folder.name, one.parent, one.name, two.parent, two.name, one.version, two.version));

            // But it is there, and the website opens it.
            p.restart();
            Check.that(p.branch.stat(crypto, Stop.NEVER).folder && SourceContract.list(p.branch, "/box").get("Crypto Folder").folder, "it shows up");
            Check.same(Arrays.asList(true, false), Arrays.asList(p.branch.sealed(crypto), p.branch.sealed("/box/other")));
            Check.that(p.branch.page(crypto, Stop.NEVER).endsWith("folder=" + folder.id.substring(1)), "a page for it");
            Check.fails(Kind.EXISTS, () -> p.branch.makeFolder(crypto, Stop.NEVER));
        });
    }

    /** Folders with encrypted files can be in any other one, and would go for good with it. */
    @Test
    public void keepsWhatHoldsEncryptedFiles() throws Exception {
        drive((p, c, box) -> {
            StandIn.Item work = c.folder(box, "Work"), year = c.folder(work.id, "2026"), secret = c.encrypted(year.id, "Private"), file = c.file(secret.id, "V2", new byte[] {1});
            Check.same("“Private” in there is encrypted, and only pCloud's own app can delete it.",
                    Check.fails(Kind.DENIED, () -> p.branch.trash("/box/Work", Stop.NEVER)).getMessage());
            Check.that(!work.trashed && c.items.containsKey(file.id), "nothing is gone");
            // With another name or in another place, it is still the same folder.
            p.branch.move("/box/Work", "/box/Old work", Stop.NEVER);
            Check.same("Old work", work.name);

            StandIn.Item plain = c.folder(box, "deep");
            String in = plain.id;
            for (int n = 0; n < 150; n++) in = c.folder(in, "deeper").id;
            p.branch.restore(p.branch.trash("/box/deep", Stop.NEVER), Stop.NEVER);
            Check.that(!plain.trashed, "any other folder goes, and comes back");
        });
    }

    @Test
    public void saysWhatTheNumbersMean() throws Exception {
        drive((p, c, box) -> {
            Object[][] all = {{2003, Kind.DENIED}, {2008, Kind.NO_SPACE}, {2028, Kind.DENIED}, {2001, Kind.BAD_NAME}, {1234, Kind.UNSUPPORTED}};
            for (Object[] a : all) {
                p.server.instead(q -> q.path.equals("/createfolder"), Server.Answer.json(200, Json.of("result", a[0], "error", "Some words.")));
                Check.fails((Kind) a[1], () -> p.branch.makeFolder("/box/x", Stop.NEVER));
            }
        });
    }
}
