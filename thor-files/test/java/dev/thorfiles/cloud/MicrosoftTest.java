package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.TreeSet;

/** What only OneDrive has: folders in somebody else's drive, notebooks, and addresses that are ready for some minutes. */
public class MicrosoftTest {
    private interface Body {
        void run(ServicesTest.Place p, MicrosoftStandIn m, String box) throws Exception;
    }

    private static void drive(boolean work, Body body) throws Exception {
        Api.pause = 5;
        try (ServicesTest.Place p = ServicesTest.microsoft(work)) {
            MicrosoftStandIn m = (MicrosoftStandIn) p.standIn;
            body.run(p, m, m.child(MicrosoftStandIn.ROOT, "box", false).id);
        }
    }

    private static void both(Body body) throws Exception {
        drive(false, body);
        drive(true, body);
    }

    @Test
    public void worksInAFolderThatSomebodyShares() throws Exception {
        both((p, m, box) -> {
            StandIn.Item trip = m.folder(MicrosoftStandIn.OTHER_ROOT, "Bens trip"), photo = m.file(trip.id, "photo.jpg", new byte[] {1, 2, 3});
            StandIn.Item entry = m.file(box, "Trip", new byte[0]);
            entry.more.put("leads to", trip.id);
            FileItem i = SourceContract.list(p.branch, "/box").get("Trip");
            Check.that(i.folder && !i.link, "it is a folder like any other");
            Check.same(Collections.singleton("photo.jpg"), SourceContract.list(p.branch, "/box/Trip").keySet());
            Check.same(new byte[] {1, 2, 3}, SourceContract.read(p.branch, "/box/Trip/photo.jpg"));
            byte[] data = SourceContract.bytes(11 << 20, 3);
            SourceContract.write(p.branch, "/box/Trip/new.bin", data, false);
            Check.same(data, m.data(trip.id, "new.bin"));
            p.branch.delete("/box/Trip/new.bin", Stop.NEVER);
            p.branch.makeFolder("/box/Trip/sub", Stop.NEVER);
            p.branch.move("/box/Trip/photo.jpg", "/box/Trip/sub/photo.jpg", Stop.NEVER);

            // Between two drives, a file is copied and not moved.
            Check.fails(Kind.UNSUPPORTED, () -> p.branch.move("/box/Trip/sub/photo.jpg", "/box/photo.jpg", Stop.NEVER));
            Check.same(false, p.branch.copyInside("/box/Trip/sub/photo.jpg", "/box/photo.jpg", Stop.NEVER));

            // Renaming and deleting the folder only touch the way to it.
            p.branch.move("/box/Trip", "/box/Our trip", Stop.NEVER);
            Check.same("Bens trip", trip.name);
            Check.same("Our trip", entry.name);
            p.branch.delete("/box/Our trip", Stop.NEVER);
            Check.that(entry.trashed && !trip.trashed && !photo.trashed, "Ben still has his folder");
            Check.same(0, SourceContract.list(p.branch, "/box").size());
        });
    }

    @Test
    public void trashesASharedFolderInOnePiece() throws Exception {
        drive(false, (p, m, box) -> {
            StandIn.Item trip = m.folder(MicrosoftStandIn.OTHER_ROOT, "Trip"), photo = m.file(trip.id, "photo.jpg", new byte[] {1});
            StandIn.Item entry = m.file(box, "Trip", new byte[0]);
            entry.more.put("leads to", trip.id);
            String note = p.branch.trash("/box/Trip", Stop.NEVER);
            Check.that(entry.trashed && !trip.trashed && !photo.trashed, "only the way to it is gone");
            p.branch.restore(note, Stop.NEVER);
            Check.same(new byte[] {1}, SourceContract.read(p.branch, "/box/Trip/photo.jpg"));
        });
    }

    @Test
    public void saysWhatOnlyOneNoteCanOpen() throws Exception {
        drive(false, (p, m, box) -> {
            m.file(box, "Notes", new byte[] {1}).more.put("notebook", "1");
            FileItem i = SourceContract.list(p.branch, "/box").get("Notes");
            Check.that(!i.folder, "nothing can be listed in it");
            Check.same("“Notes” is a notebook that only OneNote can open.",
                    Check.fails(Kind.UNSUPPORTED, () -> SourceContract.read(p.branch, "/box/Notes")).getMessage());
            Check.fails(Kind.UNSUPPORTED, () -> SourceContract.write(p.branch, "/box/Notes", new byte[] {2}, true));
        });
    }

    /** No app gets to see what is in the Personal Vault. A copy of it would be empty, and somebody could take it for a backup. */
    @Test
    public void saysThatTheVaultStaysClosed() throws Exception {
        drive(false, (p, m, box) -> {
            for (String state : new String[] {"empty", "error"}) {
                m.vault("Vault, " + state, state);
                Check.that(SourceContract.list(p.branch, "/").get("Vault, " + state).folder, "it shows up");
                Check.same("OneDrive doesn't show what is in “Vault, " + state + "”.",
                        Check.fails(Kind.DENIED, () -> SourceContract.list(p.branch, "/Vault, " + state)).getMessage());
            }
            // Nobody has unlocked it. Then it doesn't even say that it is a folder, and must not pass for an empty file.
            m.vault("Vault, locked", "locked");
            FileItem i = SourceContract.list(p.branch, "/").get("Vault, locked");
            Check.same(Arrays.asList(false, -1L), Arrays.asList(i.folder, i.size));
            Check.same("Only OneDrive itself can open “Vault, locked”.",
                    Check.fails(Kind.UNSUPPORTED, () -> SourceContract.read(p.branch, "/Vault, locked")).getMessage());
        });
    }

    /** OneDrive counts what is in a folder, and may need some seconds for it. */
    @Test
    public void takesAnEmptiedFolderForEmpty() throws Exception {
        both((p, m, box) -> {
            StandIn.Item sub = m.folder(box, "sub"), a = m.file(sub.id, "a.txt", new byte[] {1});
            SourceContract.list(p.branch, "/box");
            a.trashed = true;
            p.server.answer("items/" + sub.id + "?", Server.Answer.json(200, Json.of("id", sub.id, "name", "sub", "folder", Json.of("childCount", 1),
                    "parentReference", Json.of("driveId", MicrosoftStandIn.DRIVE, "id", box))), 2);
            Check.same(0, SourceContract.list(p.branch, "/box/sub").size());
            SourceContract.list(p.branch, "/box");
            p.server.calls.clear();
            Check.same(0, SourceContract.list(p.branch, "/box/sub").size());
            Check.same(1, p.server.calls.size(), "nobody asks twice about a folder with nothing in it");
        });
    }

    /** An address for a file works for some minutes. A film takes longer. */
    @Test
    public void getsANewAddressWhenTheOldOneHasEnded() throws Exception {
        drive(false, (p, m, box) -> {
            byte[] film = SourceContract.bytes(9_000_000, 7);
            m.file(box, "film.mp4", film);
            try (SeekableByteChannel c = p.branch.open("/box/film.mp4", Stop.NEVER)) {
                for (long at : new long[] {0, 8_000_000, 4_000_000, 100}) {
                    m.closeDoors();
                    ByteBuffer b = ByteBuffer.allocate(1000);
                    c.position(at);
                    while (b.hasRemaining() && c.read(b) >= 0) Thread.yield();
                    Check.same(Arrays.copyOfRange(film, (int) at, (int) at + 1000), b.array(), "at " + at);
                }
            }
        });
    }

    /** Only the servers of companies get a token, and each gets one that no other server can use. */
    @Test
    public void givesTokensOnlyToTheRightServers() throws Exception {
        drive(true, (p, m, box) -> {
            byte[] data = SourceContract.bytes(700_000, 2);
            SourceContract.write(p.branch, "/box/a.bin", data, false);
            SourceContract.write(p.branch, "/box/a.bin", data, true);
            p.branch.copyInside("/box/a.bin", "/box/b.bin", Stop.NEVER);
            Check.same(data, SourceContract.read(p.branch, "/box/b.bin"));
            Check.same(new TreeSet<>(Arrays.asList("https://contoso-my.sharepoint.com", "https://graph.microsoft.com")), new TreeSet<>(m.access.values()));
        });
        Service s = OneDrive.SERVICE;
        OneDrive one = (OneDrive) s.remote(new Api(s, new Http(), null), "");
        String[][] all = {
                {"https://contoso-my.sharepoint.com/_api/v2.0/x?y=1", "https://contoso-my.sharepoint.com"},
                {"https://contoso-my.sharepoint.com/x?tempauth=v1.e30", "open"},
                {"https://my.microsoftpersonalcontent.com/x", "open"},
                {"https://contoso.sharepoint.com.evil.example/x", "open"},
                {"https://evilsharepoint.com/x", "open"},
                {"https://evil.example/?a=.sharepoint.com", "open"},
                {"https://contoso.sharepoint.com@evil.example/x", "refused"},
                {"http://contoso.sharepoint.com/x", "refused"}};
        for (String[] a : all) {
            Request q = Request.get(a[0]);
            String got;
            try {
                one.ready(q);
                got = q.open ? "open" : q.audience;
            } catch (SourceException e) {
                got = "refused";
            }
            Check.same(a[1], got, a[0]);
        }
    }

    @Test
    public void refusesNamesBeforeTheyAreSent() throws Exception {
        drive(false, (p, m, box) -> {
            p.server.calls.clear();
            for (String name : new String[] {"a:b.txt", "what?.txt", "a|b", "x*", "\"x\"", "<x>", "a\\b", "ends with a dot.", "ends with a space ", " starts with one"}) {
                Check.fails(Kind.BAD_NAME, () -> SourceContract.write(p.branch, "/box/" + name, new byte[] {1}, false));
                Check.fails(Kind.BAD_NAME, () -> p.branch.makeFolder("/box/" + name, Stop.NEVER));
                Check.same(null, p.branch.stat("/box/" + name, Stop.NEVER));
            }
            Check.same(0, p.server.count("POST"));
            for (String name : new String[] {"#1 100% & more+.txt", "日本.txt", "it's.txt", "~$x.docx"}) {
                SourceContract.write(p.branch, "/box/" + name, new byte[] {1}, false);
                Check.same(new byte[] {1}, SourceContract.read(p.branch, "/box/" + name));
            }
        });
    }

    @Test
    public void takesOnlyTheFieldsItNeeds() throws Exception {
        drive(false, (p, m, box) -> {
            m.file(box, "a.txt", new byte[] {1}).modified = 1_600_000_000_123L;
            Map<String, FileItem> all = SourceContract.list(p.branch, "/box");
            Check.same(1_600_000_000_123L, all.get("a.txt").modified);
            Check.that(p.server.calls.stream().filter(c -> c.path.endsWith("/children")).allMatch(c -> c.query.contains("$select=")), "lists are short");
            Check.same("https://onedrive.live.com/?id=" + m.child(box, "a.txt", false).id, p.branch.page("/box/a.txt", Stop.NEVER));
        });
    }
}
