package android.util;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;

public class AtomicFile {
    private final File file;

    public AtomicFile(File file) {
        this.file = file;
    }

    public byte[] readFully() throws IOException {
        return Files.readAllBytes(file.toPath());
    }

    public FileOutputStream startWrite() throws IOException {
        return new FileOutputStream(file);
    }

    public void finishWrite(FileOutputStream out) {
        try {
            out.close();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public void failWrite(FileOutputStream out) {}
}
