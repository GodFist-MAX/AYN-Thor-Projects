package dev.thorfiles.cloud;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.IBinder;

import dev.thorfiles.app.Deck;
import dev.thorfiles.ui.Icons;

/**
 * Keeps the app awake for as long as a sign-in is open. The browser covers the app then, and without this, Android may
 * put it to sleep before it could hear the answer.
 */
public final class SignInService extends Service {
    private static final String CHANNEL = "cloud.sign-in", AT = "at";
    private static final int NUMBER = 28417;

    /** At: the name of the service that asks the user. */
    static void start(String at) {
        Context c = Deck.context();
        try {
            c.startService(new Intent(c, SignInService.class).putExtra(AT, at));
        } catch (IllegalStateException e) {
            // The app doesn't show any more. Most of the time, the sign-in works without this too.
        }
    }

    static void stop() {
        Deck.context().stopService(new Intent(Deck.context(), SignInService.class));
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "Signing in", NotificationManager.IMPORTANCE_LOW));
        PendingIntent back = PendingIntent.getActivity(this, 0, new Intent(Intent.ACTION_VIEW, Uri.parse(BackActivity.DONE), this, BackActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(sign()).setContentTitle("Waiting for the browser")
                .setContentText(i.getStringExtra(AT) + " asks there whether this app may see your files.").setContentIntent(back).setOngoing(true).build();
        try {
            startForeground(NUMBER, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch (IllegalStateException e) {
            // The browser covers the app already, and then Android doesn't allow it any more.
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Icon sign() {
        int size = Math.round(24 * getResources().getDisplayMetrics().density);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Icons.CLOUD.draw(new Canvas(b), 0, 0, size, Color.WHITE);
        return Icon.createWithBitmap(b);
    }

    /** The user has swiped the app away. */
    @Override
    public void onTaskRemoved(Intent i) {
        SignInScreen.giveUp();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
