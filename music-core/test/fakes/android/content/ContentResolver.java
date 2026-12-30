package android.content;

public abstract class ContentResolver {
    /** Null when no app has this authority. */
    public abstract ContentProviderClient acquireUnstableContentProviderClient(String authority);
}
