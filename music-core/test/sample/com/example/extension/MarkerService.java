package com.example.extension;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** Marks this app as an extension. Nobody starts or binds it. */
public class MarkerService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
