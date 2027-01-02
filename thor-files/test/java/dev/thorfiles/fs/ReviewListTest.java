package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** What a job counts while the card is being pulled out. */
public final class ReviewListTest {
    /** An open folder can still be read after that, but nothing in it can be reached by its path any more. */
    @Test
    public void aCardThatGoesAwayInTheMiddle() throws Exception {
        File root = new File(Check.folder(), "card"), away = new File(root.getParentFile(), "away"), in = new File(root, "in");
        Check.that(in.mkdirs(), "in");
        for (int i = 0; i < 50; i++) Files.write(new File(in, "game " + i).toPath(), new byte[] {1});
        DeviceSource s = new DeviceSource("card-1234", "SD card", root, null);
        List<String> names = new ArrayList<>();
        SourceException.Kind kind = null;
        try {
            s.list("/in", i -> {
                names.add(i.name);
                if (names.size() == 10) Check.that(root.renameTo(away), "pulled");
            }, Stop.NEVER);
        } catch (SourceException e) {
            kind = e.kind;
        }
        Check.same(SourceException.Kind.OFFLINE, kind, names.size() + " of 50 files, and the list says that it is complete");
    }
}
