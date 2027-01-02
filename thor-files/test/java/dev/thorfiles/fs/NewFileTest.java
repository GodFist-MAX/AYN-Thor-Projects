package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class NewFileTest {
    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void takesTheOldPlaceOnlyWhenComplete() throws Exception {
        File f = new File(Check.folder(), "deep/er/state.txt");
        NewFile.write(f, bytes("old"));
        NewFile n = new NewFile(f);
        n.write(bytes("new"));
        Check.same("old", text(f));
        n.close();
        n.close();
        Check.same("new", text(f));
        Check.same(1, f.getParentFile().list().length);
    }

    @Test
    public void aGivenUpOneLeavesTheOld() throws Exception {
        File f = new File(Check.folder(), "state.txt");
        NewFile.write(f, bytes("old"));
        try (NewFile n = new NewFile(f)) {
            n.write(bytes("half"));
            n.abort();
        }
        Check.same("old", text(f));
        Check.same(1, f.getParentFile().list().length);
    }

    @Test
    public void aRestIsKnown() throws Exception {
        File folder = Check.folder();
        new NewFile(new File(folder, "state.txt")).write(1);
        File[] all = folder.listFiles();
        Check.same(1, all.length);
        Check.that(NewFile.isRest(all[0]), all[0].getName());
        Check.that(!NewFile.isRest(new File(folder, "state.txt")), "the real name");
    }
}
