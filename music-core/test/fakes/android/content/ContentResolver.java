package android.content;

import android.database.Cursor;
import android.net.Uri;

public abstract class ContentResolver {
    /** Null when no app has this authority. */
    public abstract ContentProviderClient acquireUnstableContentProviderClient(String authority);

    public abstract Cursor query(Uri uri, String[] columns, String where, String[] args, String order);
}
