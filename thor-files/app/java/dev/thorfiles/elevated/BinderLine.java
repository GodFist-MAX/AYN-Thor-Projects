package dev.thorfiles.elevated;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.io.IOException;

/** The app's end of the {@link Line} to a {@link WorkerBinder}. */
final class BinderLine implements Line {
    private final IBinder worker;

    BinderLine(IBinder worker) {
        this.worker = worker;
    }

    boolean alive() {
        return worker.isBinderAlive();
    }

    @Override
    public byte[] send(byte[] call, Pages pages) throws IOException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(WorkerBinder.NAME);
            data.writeByteArray(call);
            data.writeStrongBinder(pages == null ? null : new Receiver(pages));
            if (!worker.transact(WorkerBinder.SEND, data, reply, 0)) throw new IOException("not understood");
            reply.readException();
            return reply.createByteArray();
        } catch (RemoteException | RuntimeException e) {
            throw new IOException(e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Gets the parts of a long answer, on the thread that waits for its end. */
    private static final class Receiver extends Binder {
        private final Pages pages;

        Receiver(Pages pages) {
            this.pages = pages;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != WorkerBinder.PAGE) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(WorkerBinder.NAME);
            boolean more = pages.page(data.createByteArray());
            reply.writeNoException();
            reply.writeInt(more ? 1 : 0);
            return true;
        }
    }
}
