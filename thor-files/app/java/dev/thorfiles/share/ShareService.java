package dev.thorfiles.share;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.IBinder;
import dev.thorfiles.R;

/** Lets the sharing go on while another app is in front. Its notification says so the whole time, and can end it. */
public final class ShareService extends Service {
    private static final String CHANNEL = "share", STOP = "stop";
    private static final int ID = 7201;

    /** From the front only: Android refuses it otherwise. */
    static void start(Context c) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Wi-Fi sharing", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Shows for as long as a folder is shared.");
        c.getSystemService(NotificationManager.class).createNotificationChannel(channel);
        c.startForegroundService(new Intent(c, ShareService.class));
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, ShareService.class));
    }

    /** Whether the user gets to see the notification. */
    static boolean shows(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        NotificationChannel channel = m.getNotificationChannel(CHANNEL);
        return m.areNotificationsEnabled() && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    static void update(Context c) {
        c.getSystemService(NotificationManager.class).notify(ID, notification(c));
    }

    private static Notification notification(Context c) {
        Intent app = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        PendingIntent open = PendingIntent.getActivity(c, 0, app, PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(c, 0, new Intent(c, ShareService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.icon_mono).setContentTitle(Shares.title()).setContentText(Shares.where())
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(new Notification.Action.Builder(Icon.createWithResource(c, R.drawable.icon_mono), "Stop sharing", stop).build()).build();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        // Android wants this within seconds of each start, also of one that only ends it.
        startForeground(ID, notification(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (i != null && STOP.equals(i.getAction())) Shares.stop();
        if (Shares.now() == null) stopSelf();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
