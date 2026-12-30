package android.content.res;

import java.io.Closeable;

/** An open file with nothing in it. */
public class AssetFileDescriptor implements Closeable {
    public final String name;
    public volatile boolean closed;

    public AssetFileDescriptor(String name) {
        this.name = name;
    }

    @Override
    public void close() {
        closed = true;
    }
}
