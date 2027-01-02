package dev.thorfiles.elevated;

import android.content.Intent;
import android.os.IBinder;

import com.topjohnwu.superuser.ipc.RootService;

import java.io.IOException;

/** Starts the {@link Worker} as root. Its process ends when the app lets go of it or ends itself. */
public final class RootWorker extends RootService {
    @Override
    public IBinder onBind(Intent i) {
        try {
            return new WorkerBinder(this);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
