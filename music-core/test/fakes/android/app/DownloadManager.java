package android.app;

import android.database.Cursor;

/** The parts of Android's own class that the core uses. A test says what is downloading. */
public class DownloadManager {
    public static final String COLUMN_ID = "_id", COLUMN_URI = "uri", COLUMN_STATUS = "status", COLUMN_BYTES_DOWNLOADED_SO_FAR = "bytes_so_far";
    public static final int STATUS_RUNNING = 1 << 1, STATUS_PAUSED = 1 << 2;

    public static class Query {
    }

    public Cursor query(Query query) {
        return null;
    }

    public int remove(long... ids) {
        return 0;
    }
}
