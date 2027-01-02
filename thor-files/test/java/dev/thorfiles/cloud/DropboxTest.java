package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.Collections;

/** What only Dropbox has: names that ignore case, missing folders that it makes by itself, and documents without a file. */
public class DropboxTest {
    private interface Body {
        void run(ServicesTest.Place p, DropboxStandIn d, String box) throws Exception;
    }

    private static void drive(Body body) throws Exception {
        Api.pause = 5;
        try (ServicesTest.Place p = ServicesTest.dropbox()) {
            DropboxStandIn d = (DropboxStandIn) p.standIn;
            body.run(p, d, d.child(DropboxStandIn.ROOT, "box", false).id);
        }
    }

    /** For Dropbox that is the same name, so the file gets another one in between. Whatever fails, it is never lost. */
    @Test
    public void changesOnlyTheCase() throws Exception {
        drive((p, d, box) -> {
            StandIn.Item i = d.file(box, "readme.TXT", new byte[] {1});
            p.branch.move("/box/readme.TXT", "/box/ReadMe.txt", Stop.NEVER);
            Check.same("ReadMe.txt", i.name);
            p.server.calls.clear();
            p.branch.move("/box/ReadMe.txt", "/box/README.txt", Stop.NEVER);
            Check.same(2, p.server.count("move_v2"));

            Server.Answer full = Server.Answer.json(409, Json.parse("{\"error_summary\":\"to/insufficient_space/..\",\"error\":{\".tag\":\"to\"}}"));
            int[] n = {0};
            p.server.instead(c -> c.path.endsWith("/move_v2") && ++n[0] == 2, full);
            Check.fails(Kind.NO_SPACE, () -> p.branch.move("/box/README.txt", "/box/readme.txt", Stop.NEVER));
            Check.same("README.txt", i.name, "it has its old name again");
            Check.same(Collections.singleton("README.txt"), SourceContract.list(p.branch, "/box").keySet());
        });
    }

    @Test
    public void findsNamesInAnyCase() throws Exception {
        drive((p, d, box) -> {
            StandIn.Item sub = d.folder(box, "Photos");
            d.file(sub.id, "A.jpg", new byte[] {1, 2});
            Check.same(2L, p.branch.stat("/BOX/photos/a.JPG", Stop.NEVER).size);
            Check.same(new byte[] {1, 2}, SourceContract.read(p.branch, "/box/PHOTOS/a.jpg"));
            Check.fails(Kind.EXISTS, () -> SourceContract.write(p.branch, "/box/photos/a.JPG", new byte[] {3}, false));
            Check.fails(Kind.EXISTS, () -> p.branch.makeFolder("/box/PHOTOS", Stop.NEVER));
        });
    }

    /** Dropbox would quietly make a folder that isn't there any more, and the file would be where nobody looks for it. */
    @Test
    public void makesNoFolderByAccident() throws Exception {
        drive((p, d, box) -> {
            Check.fails(Kind.NOT_FOUND, () -> SourceContract.write(p.branch, "/box/none/a.txt", new byte[] {1}, false));
            Check.fails(Kind.NOT_FOUND, () -> p.branch.makeFolder("/box/none/sub", Stop.NEVER));
            SourceContract.write(p.branch, "/box/a.txt", new byte[] {1}, false);
            Check.fails(Kind.NOT_FOUND, () -> p.branch.move("/box/a.txt", "/box/none/a.txt", Stop.NEVER));
            Check.fails(Kind.NOT_FOUND, () -> p.branch.copyInside("/box/a.txt", "/box/none/a.txt", Stop.NEVER));
            Check.same(Collections.singleton("a.txt"), SourceContract.list(p.branch, "/box").keySet());
        });
    }

    @Test
    public void leavesANewerVersionAlone() throws Exception {
        drive((p, d, box) -> {
            StandIn.Item i = d.file(box, "a.txt", new byte[] {1});
            p.server.instead(c -> {
                // While the new content is on its way, somebody changes the file.
                if (!c.path.endsWith("/upload")) return false;
                i.data = new byte[] {9, 9};
                i.version++;
                return false;
            }, null);
            Check.fails(Kind.EXISTS, () -> SourceContract.write(p.branch, "/box/a.txt", new byte[] {2}, true));
            Check.same(new byte[] {9, 9}, i.data);
        });
    }

    @Test
    public void saysWhatOnlyExistsOnTheWeb() throws Exception {
        drive((p, d, box) -> {
            d.file(box, "Notes.paper", new byte[] {1}).more.put("web", "1");
            Check.same(-1L, SourceContract.list(p.branch, "/box").get("Notes.paper").size);
            Check.same("“Notes.paper” only exists on the web. Show it there.",
                    Check.fails(Kind.UNSUPPORTED, () -> SourceContract.read(p.branch, "/box/Notes.paper")).getMessage());
            Check.same("https://www.dropbox.com/home/box?preview=Notes.paper", p.branch.page("/box/Notes.paper", Stop.NEVER));
            Check.same("https://www.dropbox.com/home/box", p.branch.page("/box", Stop.NEVER));
        });
    }

    @Test
    public void copiesAWholeFolder() throws Exception {
        drive((p, d, box) -> {
            StandIn.Item sub = d.folder(box, "sub"), deep = d.folder(sub.id, "deep");
            d.file(deep.id, "a.txt", new byte[] {1, 2}).modified = 1_500_000_000_000L;
            Check.that(p.branch.copyInside("/box/sub", "/box/copy", Stop.NEVER), "Dropbox copies folders");
            Check.same(1_500_000_000_000L, p.branch.stat("/box/copy/deep/a.txt", Stop.NEVER).modified);
            Check.same(false, p.branch.copyInside("/box/sub", "/box/sub/deep/inside", Stop.NEVER), "not into itself");
        });
    }

    /** Somebody saves the file while it is being read. What arrives is the old one or the new one, and never half of each. */
    @Test
    public void readsOneVersionToItsEnd() throws Exception {
        drive((p, d, box) -> {
            byte[] old = SourceContract.bytes(3_000_000, 1), now = SourceContract.bytes(3_000_000, 2);
            SourceContract.write(p.branch, "/box/a.bin", old, false);
            try (SeekableByteChannel c = p.branch.open("/box/a.bin", Stop.NEVER)) {
                ByteBuffer got = ByteBuffer.allocate(old.length);
                while (got.position() < 600_000) c.read(got);
                SourceContract.write(p.branch, "/box/a.bin", now, true);
                while (got.hasRemaining()) Check.that(c.read(got) > 0, "the end comes too early");
                Check.same(old, got.array());
            }
            Check.same(now, SourceContract.read(p.branch, "/box/a.bin"));
        });
    }

    @Test
    public void waitsAsLongAsItIsAskedTo() throws Exception {
        drive((p, d, box) -> {
            p.server.answer("list_folder", new Server.Answer(429).header("Retry-After", "1"), 1);
            long start = System.nanoTime();
            SourceContract.list(p.branch, "/box");
            long took = System.nanoTime() - start;
            Check.that(took >= 1_000_000_000L, "asked again after " + took / 1_000_000 + " ms");
            Check.same(2, p.server.count("list_folder"));
        });
    }

    /** The names go into a header, which can't have anything but ASCII. */
    @Test
    public void sendsAnyName() throws Exception {
        drive((p, d, box) -> {
            for (String name : new String[] {"日本 \"quoted\" \\ \u007f 🎮.txt", "%41+b&c=d#e?.txt", "ü".repeat(127)}) {
                String path = "/box/" + name.replace('\u007f', '␡');
                SourceContract.write(p.branch, path, new byte[] {7}, false);
                Check.same(new byte[] {7}, SourceContract.read(p.branch, path));
            }
            Check.fails(Kind.BAD_NAME, () -> SourceContract.write(p.branch, "/box/" + "x".repeat(300), new byte[] {7}, false));
        });
    }

    @Test
    public void startsAgainWhenAListHasEnded() throws Exception {
        drive((p, d, box) -> {
            for (int n = 0; n < 50; n++) d.file(box, n + ".txt", new byte[0]);
            d.pageSize = 20;
            p.server.instead(c -> c.path.endsWith("/continue"), Server.Answer.json(409, Json.parse("{\"error_summary\":\"reset/..\",\"error\":{\".tag\":\"reset\"}}")));
            Check.same(50, SourceContract.list(p.branch, "/box").size());
        });
    }

    @Test
    public void doesntMixUpUploads() throws Exception {
        drive((p, d, box) -> {
            byte[] big = SourceContract.bytes(9 << 20, 1);
            p.server.answer("upload_session/finish", Server.Answer.json(409, Json.parse("{\"error_summary\":\"lookup_failed/not_found/..\",\"error\":{\".tag\":\"lookup_failed\"}}")), 1);
            Check.fails(Kind.DAMAGED, () -> SourceContract.write(p.branch, "/box/a.bin", big, false));
            Check.same(0, SourceContract.list(p.branch, "/box").size());
            // What got lost on the way is found out before the file counts as there.
            p.server.answer("files/upload", Server.Answer.json(409, Json.parse("{\"error_summary\":\"content_hash_mismatch/..\",\"error\":{\".tag\":\"content_hash_mismatch\"}}")), 1);
            Check.fails(Kind.DAMAGED, () -> SourceContract.write(p.branch, "/box/b.bin", new byte[] {1}, false));
            Check.fails(IOException.class, () -> SourceContract.read(p.branch, "/box/b.bin"));
        });
    }
}
