package dev.thorfiles.elevated;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

import java.io.File;
import java.io.IOException;

/** The far end of the {@link Line}: a {@link Worker} that only the app can call. Shizuku makes one by its class name. */
public final class WorkerBinder extends Binder {
    static final String NAME = "dev.thorfiles.elevated.Line";
    static final int SEND = IBinder.FIRST_CALL_TRANSACTION, PAGE = SEND + 1;
    /** Shizuku's own number for the call that ends the process. */
    private static final int END = 16777115;

    private final Worker worker = new Worker(new File("/"), new FileRights());
    private final int app;

    public WorkerBinder(Context context) throws IOException {
        app = context.getApplicationInfo().uid;
        attachInterface(null, NAME);
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        int caller = getCallingUid();
        if (code == END) {
            // From Shizuku's server, which runs as the same user as this process.
            if (caller == Process.myUid() || caller == app) System.exit(0);
            return true;
        }
        if (code != SEND) return super.onTransact(code, data, reply, flags);
        if (caller != app) throw new SecurityException("only for the app itself");
        data.enforceInterface(NAME);
        byte[] call = data.createByteArray();
        IBinder pages = data.readStrongBinder();
        byte[] answer;
        try {
            answer = worker.answer(call, page -> hand(page, pages));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        reply.writeNoException();
        reply.writeByteArray(answer);
        return true;
    }

    private static boolean hand(byte[] page, IBinder to) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(NAME);
            data.writeByteArray(page);
            to.transact(PAGE, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (RemoteException e) {
            return false; // The app is gone, so nobody wants more.
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
