package dev.thorfiles.edit;

import java.io.Closeable;
import java.io.IOException;

/** The bytes of a file as it was opened. They don't change, and any thread may read them. */
public interface Bytes extends Closeable {
    long size();

    /** Reads exactly length bytes that start at a position. */
    void read(long at, byte[] into, int offset, int length) throws IOException;

    @Override
    default void close() throws IOException {
    }

    /** Small files stay in memory. */
    final class InMemory implements Bytes {
        final byte[] bytes;
        private final int size;

        public InMemory(byte[] bytes, int size) {
            this.bytes = bytes;
            this.size = size;
        }

        public InMemory(byte[] bytes) {
            this(bytes, bytes.length);
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public void read(long at, byte[] into, int offset, int length) {
            System.arraycopy(bytes, (int) at, into, offset, length);
        }
    }
}
