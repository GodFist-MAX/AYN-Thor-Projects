package android.content;

import android.os.Bundle;
import android.os.RemoteException;

public abstract class ContentProviderClient implements AutoCloseable {
    public abstract Bundle call(String method, String arg, Bundle extras) throws RemoteException;

    @Override
    public abstract void close();
}
