package android.database;

import java.io.Closeable;

public interface Cursor extends Closeable {
    boolean moveToFirst();

    default boolean moveToNext() {
        return false;
    }

    default int getColumnIndexOrThrow(String name) {
        throw new IllegalArgumentException(name);
    }

    default int getInt(int column) {
        return (int) getLong(column);
    }

    String getString(int column);

    long getLong(int column);

    @Override
    void close();
}
