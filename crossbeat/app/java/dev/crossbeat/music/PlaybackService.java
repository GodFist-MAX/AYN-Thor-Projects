package dev.crossbeat.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.IBinder;

import dev.crossbeat.core.Track;

import java.io.FileDescriptor;
import java.io.PrintWriter;

/** Keeps the music going while the app is closed or another one is in front, with a media notification. */
public final class PlaybackService extends Service {
    private static final String CHANNEL = "playback", ACTION = "action";
    private static final int ID = 1, TOGGLE = 1, NEXT = 2, PREVIOUS = 3, DISMISS = 4;

    private static PlaybackService running;
    private static boolean starting;

    /** @throws IllegalStateException when Android doesn't allow it from the background */
    static void foreground(Context ctx) {
        if (running != null) running.show(true);
        else if (!starting) {
            ctx.startForegroundService(new Intent(ctx, PlaybackService.class));
            starting = true;
        }
    }

    /** Paused: the notification stays until it's swiped away. */
    static void background() {
        if (running != null) running.show(false);
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationChannel c = new NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW);
        c.setDescription("The song that plays, with its buttons");
        c.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(c);
        running = this;
        starting = false;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        // Android wants the notification within seconds of every start, also when the music has stopped by now.
        startForeground(ID, build());
        int action = i == null ? 0 : i.getIntExtra(ACTION, 0);
        App.get.playback.ready(() -> act(action));
        return START_NOT_STICKY;
    }

    private void act(int action) {
        Playback p = App.get.playback;
        switch (action) {
            case TOGGLE: p.toggle(); break;
            case NEXT: p.next(); break;
            case PREVIOUS: p.previous(); break;
            case DISMISS:
                p.pause();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                return;
            default:
        }
        show(p.playing() && !p.video());
    }

    /** For {@code adb shell dumpsys activity service dev.crossbeat.music}. */
    @Override
    protected void dump(FileDescriptor fd, PrintWriter out, String[] args) {
        App.get.playback.dump(out);
    }

    private void show(boolean playing) {
        Playback p = App.get.playback;
        if (playing) {
            startForeground(ID, build());
        } else {
            stopForeground(STOP_FOREGROUND_DETACH);
            NotificationManager n = getSystemService(NotificationManager.class);
            if (p.current() == null || p.video()) {
                n.cancel(ID);
                stopSelf();
            } else {
                n.notify(ID, build());
            }
        }
    }

    private Notification build() {
        Playback p = App.get.playback;
        Track t = p.current();
        Notification.Builder b = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mark)
                .setContentTitle(t == null ? "CrossBeat" : t.title).setContentText(t == null ? null : t.artist)
                .setSubText(p.from().isEmpty() ? null : p.from()).setLargeIcon(p.sessionArt())
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .setDeleteIntent(button(DISMISS)).setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(p.playing()).setShowWhen(false).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_TRANSPORT);
        b.addAction(action(R.drawable.ic_prev, "Previous", PREVIOUS));
        b.addAction(p.playing() ? action(R.drawable.ic_pause, "Pause", TOGGLE) : action(R.drawable.ic_play, "Play", TOGGLE));
        b.addAction(action(R.drawable.ic_next, "Next", NEXT));
        return b.setStyle(new Notification.MediaStyle().setMediaSession(p.session().getSessionToken())
                .setShowActionsInCompactView(0, 1, 2)).build();
    }

    private Notification.Action action(int icon, String name, int what) {
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), name, button(what)).build();
    }

    private PendingIntent button(int what) {
        return PendingIntent.getForegroundService(this, what, new Intent(this, PlaybackService.class).putExtra(ACTION, what), PendingIntent.FLAG_IMMUTABLE);
    }

    /** The app was swiped away: music goes on, silence doesn't keep a service. */
    @Override
    public void onTaskRemoved(Intent i) {
        App.get.playback.save();
        if (App.get.playback.playing()) return;
        getSystemService(NotificationManager.class).cancel(ID);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        running = null;
        starting = false;
        super.onDestroy();
    }
}
