package android.content;

import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;

public abstract class ContentProvider {
    private final ThreadLocal<String> caller = new ThreadLocal<>();
    private Context context;

    /** What Android does before the first call. */
    public final void attach(Context owner) {
        context = owner;
        onCreate();
    }

    /** What Android does for a call from another app, whose package name it has checked. */
    public final Bundle callFrom(String packageName, String method, String arg, Bundle extras) {
        caller.set(packageName);
        try {
            return call(method, arg, extras);
        } finally {
            caller.remove();
        }
    }

    /** The same for a file. */
    public final ParcelFileDescriptor openFrom(String packageName, Uri uri) throws FileNotFoundException {
        caller.set(packageName);
        try {
            return openFile(uri, "r");
        } finally {
            caller.remove();
        }
    }

    public final Context getContext() {
        return context;
    }

    public final String getCallingPackage() {
        return caller.get();
    }

    public abstract boolean onCreate();

    public Bundle call(String method, String arg, Bundle extras) {
        return null;
    }

    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        throw new FileNotFoundException();
    }

    public abstract Cursor query(Uri uri, String[] columns, String where, String[] args, String order);

    public abstract String getType(Uri uri);

    public abstract Uri insert(Uri uri, ContentValues values);

    public abstract int delete(Uri uri, String where, String[] args);

    public abstract int update(Uri uri, ContentValues values, String where, String[] args);
}
