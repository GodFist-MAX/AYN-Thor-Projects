package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException.Kind;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

/** What only real storage does. The tests of the vault use it as well. */
public class FolderDiskTest {
    /** Android has other words for it than Linux. The memory of each process has such a spot, right at its start. */
    @Test
    public void aBadSpotIsToldAsOne() throws IOException {
        try (Disk.Handle h = new FolderDisk(new File("/proc/self")).open("mem", Disk.Mode.READ)) {
            Check.fails(Kind.DAMAGED, () -> h.read(ByteBuffer.allocate(16), 0));
        }
    }

    /** Somebody can delete or replace a film that another one still watches. */
    @Test
    public void aFileThatIsGoneCanBeClosed() throws IOException {
        Path in = Check.folder().toPath();
        Files.write(in.resolve("a"), new byte[] {1});
        Files.write(in.resolve("b"), new byte[] {2});
        Disk disk = new FolderDisk(in.toFile());
        Disk.Handle first = disk.open("a", Disk.Mode.READ);
        disk.move("b", "a");
        first.close();
        Disk.Handle second = disk.open("a", Disk.Mode.READ);
        disk.delete("a");
        second.close();
    }

    /** Programs for backups compare size and date, and most changes in a vault leave a file as long as it was. */
    @Test
    public void whatReplacesAFileKeepsItsOwnDate() throws IOException {
        Path in = Check.folder().toPath();
        Files.write(in.resolve("old"), new byte[] {1});
        Files.write(in.resolve("new"), new byte[] {2});
        FileTime before = FileTime.fromMillis(1_300_000_000_000L), after = FileTime.fromMillis(1_400_000_000_000L);
        Files.setLastModifiedTime(in.resolve("old"), before);
        Files.setLastModifiedTime(in.resolve("new"), after);
        new FolderDisk(in.toFile()).move("new", "old");
        Check.same(after, Files.getLastModifiedTime(in.resolve("old")));
        Check.same((byte) 2, Files.readAllBytes(in.resolve("old"))[0]);
    }
}
