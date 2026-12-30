package android.content;

import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.RemoteException;

import java.io.FileNotFoundException;

/** The connection to another app's provider, for its files only. */
public abstract class ContentProviderClient implements AutoCloseable {
    public abstract AssetFileDescriptor openAssetFile(Uri uri, String mode) throws RemoteException, FileNotFoundException;

    @Override
    public void close() {}
}
