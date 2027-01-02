package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.IOException;
import java.util.Arrays;

public class FilePathTest {
    @Test
    public void partsOfAPath() {
        Check.same("b.txt", FilePath.name("/a/b.txt"));
        Check.same("", FilePath.name("/"));
        Check.same("/a", FilePath.parent("/a/b.txt"));
        Check.same("/", FilePath.parent("/a"));
        Check.same(null, FilePath.parent("/"));
        Check.same("/a", FilePath.join("/", "a"));
        Check.same("/a/b", FilePath.join("/a", "b"));
        Check.same(Arrays.asList("/", "/a", "/a/b"), FilePath.chain("/a/b"));
    }

    @Test
    public void namesThatLeadElsewhereAreRefused() {
        for (String bad : new String[] {"", ".", "..", "a/b", "a\0b"}) {
            Check.fails(IllegalArgumentException.class, () -> FilePath.join("/x", bad));
        }
        Check.same(null, FilePath.clean("a/../../b"));
        Check.same(null, FilePath.clean("/a/\0"));
        Check.same("/a/b", FilePath.clean("a//./b/"));
        Check.same("/", FilePath.clean(""));
    }

    @Test
    public void insideAFolder() {
        Check.that(FilePath.isIn("/", "/a"), "everything is in the root");
        Check.that(FilePath.isIn("/a", "/a"), "the folder itself");
        Check.that(FilePath.isIn("/a", "/a/b/c"), "deeper");
        Check.that(!FilePath.isIn("/a", "/ab"), "only the start of the name is the same");
    }

    @Test
    public void endings() {
        Check.same("jpg", FilePath.ending("A.JPG"));
        Check.same("", FilePath.ending(".nomedia"));
        Check.same("", FilePath.ending("name."));
        Check.same("gz", FilePath.ending("a.tar.gz"));
        Check.same("a", FilePath.stem("a.tar.gz"));
        Check.same("a.b", FilePath.stem("a.b.c"));
        Check.same(".nomedia", FilePath.stem(".nomedia"));
        Check.same("photo (2).jpg", FilePath.numbered("photo.jpg", 2));
        Check.same("a (3).tar.gz", FilePath.numbered("a.tar.gz", 3));
        Check.same("folder (2)", FilePath.numbered("folder", 2));
    }

    @Test
    public void unfinishedFilesHaveTheirOwnNames() {
        Check.that(FileSink.isPart(FileSink.partName()), "a name for an unfinished file");
        Check.that(!FileSink.partName().equals(FileSink.partName()), "a new one each time");
        Check.that(!FileSink.isPart("report.part"), "someone else's");
    }

    @Test
    public void aSpotSurvivesARestart() throws IOException {
        DeviceSource s = new DeviceSource("archive:device:/Download/a.zip", "a.zip", Check.folder(), null);
        Sources.maker("archive", id -> id.equals(s.id()) ? s : null);
        Spot spot = new Spot(s, "/x:y/z");
        Check.same(spot, Spot.parse(spot.save()));
        Check.same("/", new Spot(s, "/x:y").up().path);
        Check.same(null, new Spot(s, "/").up());
        Check.fails(SourceException.Kind.NOT_FOUND, () -> Spot.parse("7:archive/x"));
        Check.fails(SourceException.Kind.NOT_FOUND, () -> Spot.parse("garbage"));
        Sources.drop(s.id());
    }
}
