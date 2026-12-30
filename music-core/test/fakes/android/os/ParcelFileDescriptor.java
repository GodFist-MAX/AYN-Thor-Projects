package android.os;

import java.io.Closeable;
import java.io.File;
import java.io.FileNotFoundException;

public class ParcelFileDescriptor implements Closeable {
    public static final int MODE_READ_ONLY = 0x10000000;

    /** What was opened. */
    public final File file;

    private ParcelFileDescriptor(File file) {
        this.file = file;
    }

    public static ParcelFileDescriptor open(File file, int mode) throws FileNotFoundException {
        if (!file.isFile() || mode != MODE_READ_ONLY) throw new FileNotFoundException();
        return new ParcelFileDescriptor(file);
    }

    @Override
    public void close() {
    }
}
