package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

public class KindTest {
    @Test
    public void byName() {
        Check.same(Kind.IMAGE, Kind.of("Beach.JPG"));
        Check.same(Kind.ARCHIVE, Kind.of("backup.tar.xz"));
        Check.same(Kind.ARCHIVE, Kind.of("photos.zip.001"));
        Check.same(Kind.ARCHIVE, Kind.of("photos.z03"));
        Check.same(Kind.APP, Kind.of("game.apks"));
        Check.same(Kind.OTHER, Kind.of("zip"));
        Check.same(Kind.OTHER, Kind.of(".zip"));
        Check.same(Kind.FOLDER, Kind.of(FileItem.folder("/a.zip", 0)));
    }

    @Test
    public void oneEndingForTwoKinds() {
        Check.same(Kind.CODE, Kind.of(FileItem.file("/list.ts", 2_000, 0)));
        Check.same(Kind.VIDEO, Kind.of(FileItem.file("/recording.ts", 900_000_000, 0)));
    }
}
