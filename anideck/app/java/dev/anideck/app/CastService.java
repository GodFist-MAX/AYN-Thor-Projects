package dev.anideck.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

/**
 * Keeps AniDeck running while it casts, with a notification to stop: the TV reads the episode from the Thor, so the
 * app has to keep serving it in the background, where Android would otherwise freeze or close it.
 */
public final class CastService extends Service {
    private static final String STOP = "dev.anideck.app.CAST_STOP";
    private static final int NOTE_ID = 0xCA57;
    private static volatile boolean running;

    /** Shows (or updates) the notification for what's on the TV. */
    static void show(Context c, String tv, String what) {
        if (running) {
            c.getSystemService(NotificationManager.class).notify(NOTE_ID, note(c, tv, what));
            return;
        }
        try {
            c.startForegroundService(new Intent(c, CastService.class).putExtra("tv", tv).putExtra("what", what));
        } catch (RuntimeException e) {
            android.util.Log.w(App.TAG, "cast service: " + e);
        }
    }

    static void hide(Context c) {
        if (running) c.stopService(new Intent(c, CastService.class));
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && STOP.equals(i.getAction())) {
            Casting.stopActive();
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        String tv = i == null ? null : i.getStringExtra("tv"), what = i == null ? null : i.getStringExtra("what");
        startForeground(NOTE_ID, note(this, tv == null ? "the TV" : tv, what == null ? "" : what),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        // The session ended before the service got going.
        if (!Casting.isActive()) stopSelf();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) {
        return null;
    }

    private static Notification note(Context c, String tv, String what) {
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent pi = PendingIntent.getActivity(c, 2, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(c, 3, new Intent(c, CastService.class).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(c, App.CHANNEL_PROGRESS)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Casting to " + tv)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "Stop casting", stop).build());
        if (!what.isEmpty()) b.setContentText(what);
        return b.build();
    }
}
