package dev.thorfiles.view;

import android.app.ForegroundServiceStartNotAllowedException;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.IBinder;
import android.util.Log;

import dev.thorfiles.R;
import dev.thorfiles.ui.Work;

/** Keeps the app alive while its music plays, and shows the music's controls among the notifications. */
public final class MusicService extends Service {
    private static final int ID = 7201;
    private static final String CHANNEL = "music", TOGGLE = "toggle", NEXT = "next", PREVIOUS = "previous", STOP = "stop";
    /** So long after a pause, Android may end the app if it needs the memory. */
    private static final long HOLD_MS = 10 * 60_000;

    private Music music;
    private Runnable watcher;
    private boolean front;
    private String shown = "";

    @Override
    public void onCreate() {
        super.onCreate();
        music = Music.get();
        NotificationChannel c = new NotificationChannel(CHANNEL, "Music", NotificationManager.IMPORTANCE_LOW);
        c.setDescription("The controls of the music that plays");
        c.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(c);
        watcher = this::show;
        music.watch(watcher);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        // Android wants this within a few seconds after each start, also when there is nothing to play any more.
        front();
        String what = i == null ? null : i.getAction();
        if (TOGGLE.equals(what)) music.toggle();
        else if (NEXT.equals(what)) music.next();
        else if (PREVIOUS.equals(what)) music.previous();
        else if (STOP.equals(what)) music.stop();
        if (!music.on()) stopSelf();
        return START_NOT_STICKY;
    }

    private void front() {
        try {
            startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            front = true;
        } catch (ForegroundServiceStartNotAllowedException e) {
            Log.w("FileDeck", "The music plays without its service: " + e.getMessage());
        }
    }

    private final Runnable lets = () -> {
        front = false;
        stopForeground(STOP_FOREGROUND_DETACH);
    };

    private void show() {
        if (!music.on()) return;
        Song s = music.song();
        String now = name(s) + "\n" + from(s) + "\n" + music.playing() + (s.cover == null ? "" : s.cover.hashCode());
        if (now.equals(shown)) return;
        shown = now;
        Work.never(lets);
        if (music.playing() && !front) front();
        else getSystemService(NotificationManager.class).notify(ID, notification());
        if (!music.playing()) Work.later(HOLD_MS, lets);
    }

    private static String name(Song s) {
        return s.isPrivate() ? "Private music" : s.name();
    }

    private static String from(Song s) {
        return s.isPrivate() ? "" : s.from();
    }

    private Notification notification() {
        Notification.Builder b = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.icon_mono)
                .setVisibility(Notification.VISIBILITY_PUBLIC).setShowWhen(false).setOnlyAlertOnce(true);
        Song s = music.song();
        if (s == null || music.session() == null) return b.setContentTitle("Music").build();
        b.setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MusicActivity.class), PendingIntent.FLAG_IMMUTABLE));
        boolean playing = music.playing();
        return b.setContentTitle(name(s)).setContentText(from(s)).setLargeIcon(s.cover == null || s.isPrivate() ? null : Icon.createWithBitmap(s.cover))
                .setOngoing(playing).setDeleteIntent(order(STOP))
                .addAction(action(android.R.drawable.ic_media_previous, "Previous", PREVIOUS))
                .addAction(action(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", TOGGLE))
                .addAction(action(android.R.drawable.ic_media_next, "Next", NEXT))
                .setStyle(new Notification.MediaStyle().setMediaSession(music.session().session.getSessionToken()).setShowActionsInCompactView(0, 1, 2)).build();
    }

    private Notification.Action action(int icon, String name, String what) {
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), name, order(what)).build();
    }

    private PendingIntent order(String what) {
        return PendingIntent.getForegroundService(this, 0, new Intent(this, MusicService.class).setAction(what), PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onDestroy() {
        music.forget(watcher);
        Work.never(lets);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
