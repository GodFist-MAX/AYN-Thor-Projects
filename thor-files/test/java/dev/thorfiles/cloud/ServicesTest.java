package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** What has to work in the same way with each of the four services. */
public class ServicesTest {
    /** One service with its stand-in, and an empty folder "/box" in the account. */
    static final class Place implements AutoCloseable {
        final Server server;
        final StandIn standIn;
        Branch branch;

        Place(Server server, StandIn standIn) throws IOException {
            this.server = server;
            this.standIn = standIn;
            branch = standIn.branch(Check.folder());
            branch.makeFolder("/box");
            server.calls.clear();
        }

        String name() {
            return standIn.service().name;
        }

        /** The same account after the app was started again. */
        void restart() {
            branch = standIn.branch(Check.folder());
        }

        @Override
        public void close() throws IOException {
            server.close();
            Check.same(new ArrayList<String>(), new ArrayList<>(server.mistakes), name());
        }
    }

    interface Body {
        void run(Place p) throws Exception;
    }

    private interface Opener {
        Place open() throws IOException;
    }

    static Place google() throws IOException {
        Server s = new Server();
        return new Place(s, new GoogleStandIn(s));
    }

    static Place dropbox() throws IOException {
        Server s = new Server();
        return new Place(s, new DropboxStandIn(s));
    }

    static Place microsoft(boolean work) throws IOException {
        Server s = new Server();
        MicrosoftStandIn m = new MicrosoftStandIn(s);
        m.work = work;
        return new Place(s, m);
    }

    static Place pcloud() throws IOException {
        Server s = new Server();
        return new Place(s, new PCloudStandIn(s));
    }

    static void each(Body body) throws Exception {
        Api.pause = 5;
        for (Opener o : Arrays.<Opener>asList(ServicesTest::google, ServicesTest::dropbox, () -> microsoft(false), () -> microsoft(true), ServicesTest::pcloud)) {
            Place one = o.open();
            try (Place p = one) {
                body.run(p);
            } catch (Exception | AssertionError e) {
                throw new AssertionError(one.name() + ": " + e + "\n" + String.join("\n", one.server.mistakes), e);
            }
        }
    }

    @Test
    public void keepsToTheContract() throws Exception {
        each(p -> {
            SourceContract.writing(p.branch, "/box");
            if (!(p.standIn instanceof GoogleStandIn)) {
                p.branch.delete("/box");
                SourceContract.writing(p.branch, "/");
            }
        });
    }

    @Test
    public void readsAndWritesBigFiles() throws Exception {
        byte[] big = SourceContract.bytes(21_000_123, 5);
        each(p -> {
            // Ends exactly where a piece ends.
            byte[] even = SourceContract.bytes(p.standIn instanceof MicrosoftStandIn ? 20 << 20 : 16 << 20, 6);
            SourceContract.write(p.branch, "/box/even.iso", even, false);
            Check.same(even, SourceContract.read(p.branch, "/box/even.iso"), "even");
            p.branch.delete("/box/even.iso");
            p.standIn.emptyTrash();
            SourceContract.write(p.branch, "/box/big.iso", big, false);
            Check.same(big, SourceContract.read(p.branch, "/box/big.iso"), "big");
            p.branch.delete("/box/big.iso");
            p.standIn.emptyTrash();
            try (FileSink out = p.branch.write("/box/stream.iso", -1, false, Stop.NEVER)) {
                for (int at = 0; at < big.length; at += 1_000_000) out.write(big, at, Math.min(1_000_000, big.length - at));
                out.commit();
            }
            Check.same(big, SourceContract.read(p.branch, "/box/stream.iso"), "of unknown size");
        });
    }

    @Test
    public void listsManyFiles() throws Exception {
        each(p -> {
            String box = null;
            for (StandIn.Item i : p.standIn.items.values()) if (i.name.equals("box")) box = i.id;
            p.standIn.pageSize = 100;
            TreeSet<String> names = new TreeSet<>();
            for (int n = 0; n < 2345; n++) {
                StandIn.Item i = p.standIn.item((p.standIn instanceof PCloudStandIn ? "f" : "x") + (5_000_000 + n), box, "file " + n + ".txt", false);
                i.data = new byte[n % 7];
                i.more.put("mime", "text/plain");
                names.add(i.name);
            }
            Map<String, FileItem> all = SourceContract.list(p.branch, "/box");
            Check.same(names, new TreeSet<>(all.keySet()));
            Check.same(3L, all.get("file 10.txt").size);
        });
    }

    /** A folder that only looks empty would take all that is in it to the trash. */
    @Test
    public void goesOnAfterAnEmptyPage() throws Exception {
        each(p -> {
            SourceContract.write(p.branch, "/box/a.txt", new byte[] {1}, false);
            p.branch.makeFolder("/box/empty");
            p.standIn.emptyFirst = true;
            p.restart();
            Check.same(2, SourceContract.list(p.branch, "/box").size());
            Check.fails(Kind.EXISTS, () -> p.branch.delete("/box"));
            Check.same(new byte[] {1}, SourceContract.read(p.branch, "/box/a.txt"));
            p.branch.delete("/box/empty");
            Check.same(1, SourceContract.list(p.branch, "/box").size());
        });
    }

    @Test
    public void survivesLostConnections() throws Exception {
        byte[] data = SourceContract.bytes(21_000_000, 8), small = SourceContract.bytes(200_000, 9);
        each(p -> {
            SourceContract.write(p.branch, "/box/a.bin", data, false);
            for (Server.Trouble t : Server.Trouble.values()) {
                // Every third request of each kind goes wrong.
                for (String part : new String[] {"GET ", "POST ", "PUT ", "PATCH "}) p.server.trouble(part, t, 1);
                Check.same(data, SourceContract.read(p.branch, "/box/a.bin"), "read with " + t);
                if (p.standIn instanceof PCloudStandIn) {
                    SourceContract.write(p.branch, "/box/" + t + ".bin", small, false);
                    Check.same(small, SourceContract.read(p.branch, "/box/" + t + ".bin"), "written with " + t);
                } else {
                    SourceContract.write(p.branch, "/box/" + t + ".bin", data, false);
                    Check.same(data, SourceContract.read(p.branch, "/box/" + t + ".bin"), "written with " + t);
                }
                p.branch.makeFolder("/box/folder " + t);
                p.branch.move("/box/" + t + ".bin", "/box/folder " + t + "/moved.bin");
                p.branch.delete("/box/folder " + t + "/moved.bin");
                p.branch.delete("/box/folder " + t);
                p.standIn.emptyTrash();
            }
            Check.same(new TreeSet<>(Arrays.asList("a.bin")), new TreeSet<>(SourceContract.list(p.branch, "/box").keySet()));
        });
    }

    /** Each single request of an upload may be the one whose answer gets lost. Afterwards the file is there once and is right. */
    @Test(seconds = 120)
    public void uploadsOnceWhateverGetsLost() throws Exception {
        byte[] data = SourceContract.bytes(20_500_000, 3), small = SourceContract.bytes(1000, 4);
        each(p -> {
            boolean whole = p.standIn instanceof PCloudStandIn;
            for (byte[] file : Arrays.asList(whole ? small : data, small, new byte[0])) {
                SourceContract.write(p.branch, "/box/count.bin", file, false);
                p.branch.delete("/box/count.bin");
                p.server.calls.clear();
                SourceContract.write(p.branch, "/box/count.bin", file, false);
                List<String> requests = new ArrayList<>();
                for (Server.Call c : p.server.calls) requests.add(c.method + " " + c.url().replaceAll("upload/[A-Za-z0-9]{24}", "upload/"));
                p.branch.delete("/box/count.bin");
                for (int n = 0; n < requests.size(); n++) for (Server.Trouble t : Server.Trouble.values()) {
                    int[] left = {n};
                    String name = "/box/lost " + n + " " + t + ".bin";
                    p.server.only(c -> left[0]-- == 0, t);
                    SourceContract.write(p.branch, name, file, false);
                    Check.same(file, SourceContract.read(p.branch, name), requests.get(n) + " " + t);
                    Check.same(1, SourceContract.list(p.branch, "/box").size(), requests.get(n) + " " + t);
                    p.branch.delete(name);
                    p.standIn.emptyTrash();
                }
            }
        });
    }

    @Test
    public void waitsWhenTheServiceIsBusy() throws Exception {
        each(p -> {
            Server.Answer busy = p.standIn instanceof PCloudStandIn ? Server.Answer.json(200, Json.of("result", 5000, "error", "Internal error. Try again later."))
                    : p.standIn instanceof GoogleStandIn ? Server.Answer.json(403, Json.parse("{\"error\":{\"code\":403,\"errors\":[{\"reason\":\"userRateLimitExceeded\"}]}}"))
                    : new Server.Answer(429).header("Retry-After", "0");
            byte[] data = SourceContract.bytes(9_000_000, 1);
            p.server.answer("", busy, 3);
            SourceContract.write(p.branch, "/box/a.bin", data, false);
            p.server.answer("", new Server.Answer(503), 2);
            Check.same(data, SourceContract.read(p.branch, "/box/a.bin"));
            p.server.answer("", busy, 2);
            Check.same(1, SourceContract.list(p.branch, "/box").size());
        });
    }

    @Test
    public void getsNewTokensByItself() throws Exception {
        each(p -> {
            SourceContract.write(p.branch, "/box/a.txt", new byte[] {1, 2, 3}, false);
            if (p.standIn instanceof PCloudStandIn) return;
            p.standIn.expire();
            Check.same(new byte[] {1, 2, 3}, SourceContract.read(p.branch, "/box/a.txt"));
            p.standIn.expire();
            SourceContract.write(p.branch, "/box/b.txt", new byte[] {4}, false);
            p.standIn.expire();
            p.standIn.lasting.clear();
            Check.fails(Kind.SIGN_IN, () -> SourceContract.list(p.branch, "/box"));
            p.server.calls.clear();
            Check.fails(Kind.SIGN_IN, () -> SourceContract.list(p.branch, "/"));
            Check.same(0, p.server.calls.size(), "nobody asks any more after the permission has ended");
        });
    }

    @Test
    public void copiesInsideTheService() throws Exception {
        each(p -> {
            byte[] data = SourceContract.bytes(5000, 2);
            SourceContract.write(p.branch, "/box/a.txt", data, false);
            if (p.branch.can().contains(Can.SET_TIME)) p.branch.setTime("/box/a.txt", 1_500_000_000_000L);
            long time = p.branch.stat("/box/a.txt", Stop.NEVER).modified;
            p.branch.makeFolder("/box/to");
            Check.that(p.branch.copyInside("/box/a.txt", "/box/to/b.txt", Stop.NEVER), "a file can be copied inside");
            Check.same(data, SourceContract.read(p.branch, "/box/to/b.txt"));
            Check.same(data, SourceContract.read(p.branch, "/box/a.txt"));
            Check.same(time, p.branch.stat("/box/to/b.txt", Stop.NEVER).modified, "a copy keeps its time");
            Check.fails(Kind.EXISTS, () -> p.branch.copyInside("/box/a.txt", "/box/to/b.txt", Stop.NEVER));
            boolean folders = p.branch.copyInside("/box/to", "/box/again", Stop.NEVER);
            Check.same(p.standIn instanceof DropboxStandIn, folders, "whole folders");
            Check.same(folders ? 3 : 2, SourceContract.list(p.branch, "/box").size());
        });
    }

    @Test
    public void bringsBackWhatIsInTheTrash() throws Exception {
        each(p -> {
            SourceContract.write(p.branch, "/box/a.txt", new byte[] {1, 2, 3}, false);
            String note = p.branch.trash("/box/a.txt", Stop.NEVER);
            Check.same(null, p.branch.stat("/box/a.txt", Stop.NEVER));
            p.branch.restore(note, Stop.NEVER);
            Check.same(new byte[] {1, 2, 3}, SourceContract.read(p.branch, "/box/a.txt"));
            p.branch.trash("/box", Stop.NEVER);
            Check.same(null, p.branch.stat("/box", Stop.NEVER));
            Check.fails(Kind.NOT_FOUND, () -> SourceContract.list(p.branch, "/box"));
        });
    }
}
