package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

public class SpotTest {
    private static final String TRIP = Spot.save("device", "/Trip");

    private static String renamed(String saved) {
        return Spot.moved(saved, "device", "/Trip", "device", "/Journey");
    }

    private static String archive(String file) {
        return "archive:" + file;
    }

    @Test
    public void knowsWhatItLiesIn() {
        FileSource vault = new EmptySource("vault-1", null);
        FileSource zip = new EmptySource("archive:7:vault-1/a.zip", new Spot(vault, "/a.zip"));
        FileSource inner = new EmptySource("archive:" + new Spot(zip, "/b.zip").save(), new Spot(zip, "/b.zip"));
        Spot deep = new Spot(inner, "/c/d.txt");
        for (FileSource s : new FileSource[] {vault, zip, inner}) Check.that(deep.isIn(s.id()), s.id());
        Check.that(!deep.isIn("vault-2"), "another vault");
        Check.that(!new Spot(vault, "/b.txt").isIn(zip.id()), "what lies beside the archive isn't in it");
    }

    @Test
    public void followsAFolderAndWhatIsInIt() {
        Check.same(Spot.save("device", "/Journey"), renamed(TRIP));
        Check.same(Spot.save("device", "/Journey/Day 1/a.jpg"), renamed(TRIP + "/Day 1/a.jpg"));
        Check.same(Spot.save("card-7", "/Old/Trip/a.jpg"), Spot.moved(TRIP + "/a.jpg", "device", "/Trip", "card-7", "/Old/Trip"));
    }

    @Test
    public void leavesTheRestAlone() {
        for (String s : new String[] {Spot.save("device", "/Trips"), Spot.save("device", "/a/Trip"), Spot.save("device", "/"),
                Spot.save("card-7", "/Trip"), Spot.save("content:content://a/Trip", "/Trip"), Spot.save("smb-3f2a", "/Trip/a"), "", "Trip", "9:x/Trip"}) {
            Check.same(s, renamed(s));
        }
    }

    @Test
    public void followsIntoArchives() {
        String file = "/Trip/all.zip", inner = Spot.save(archive(Spot.save("device", file)), "/more.7z");
        String file2 = "/Journey/all.zip", inner2 = Spot.save(archive(Spot.save("device", file2)), "/more.7z");
        Check.same(inner2, renamed(inner));
        Check.same(Spot.save(archive(inner2), "/Trip/b.txt"), renamed(Spot.save(archive(inner), "/Trip/b.txt")), "an archive in an archive");
        String beside = Spot.save(archive(Spot.save("device", "/b.zip")), "/Trip/b.txt");
        Check.same(beside, renamed(beside), "a folder with the same path in another archive");
    }

    @Test
    public void followsASourceWithItsFile() throws Exception {
        Sources.maker("spottest", id -> new EmptySource(id, Spot.parse(id.substring("spottest:".length()))));
        Sources.maker("spotdevice", id -> new EmptySource(id, null));
        Spot before = Spot.parse(Spot.save("spottest:" + Spot.save("spotdevice", "/Trip/a.zip"), "/x"));
        Spot now = Spot.parse(Spot.moved(before.save(), "spotdevice", "/Trip", "spotdevice", "/Journey"));
        Check.same("/x", now.path);
        Check.same("/Journey/a.zip", now.source.inside().path);
    }
}
