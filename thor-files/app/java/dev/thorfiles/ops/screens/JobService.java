package dev.thorfiles.ops.screens;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import dev.thorfiles.app.Deck;
import dev.thorfiles.ops.Job;

import java.util.ArrayList;
import java.util.List;

/** Keeps the app and the processor awake while jobs run, and shows in the notifications how far they are. */
public final class JobService extends Service {
    static final String PAUSE = "pause", GO_ON = "go on", STOP = "stop";
    private static final long EVERY = 1000, AWAKE = 10 * 60_000;

    private static List<Job> jobs = new ArrayList<>();
    private static JobService running;
    /** It was asked for and isn't there yet. Android takes a moment for it. */
    private static boolean coming;
    /** Android doesn't let an app begin this while nobody sees it. The jobs run without it then. */
    private static boolean refused;

    private PowerManager.WakeLock awake;
    private long shown;

    /** The jobs that run now. Needed: they take longer, or nobody looks at the app. On the main thread. */
    static void follow(List<Job> active, boolean needed) {
        jobs = active;
        if (running != null) {
            running.update();
        } else if (active.isEmpty() || Deck.shows()) {
            refused = false;
        }
        if (running != null || coming || refused || !needed || active.isEmpty()) return;
        Context c = Deck.context();
        try {
            c.startForegroundService(new Intent(c, JobService.class));
            coming = true;
        } catch (IllegalStateException e) {
            refused = true;
        }
    }

    @Override
    public void onCreate() {
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "files:jobs");
        awake.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        coming = false;
        running = this;
        // Android wants this each time, also when there is nothing left to do.
        startForeground(Notes.WORK, Notes.work(jobs), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        String what = i == null ? null : i.getAction();
        for (Job j : what == null ? new ArrayList<Job>() : new ArrayList<>(jobs)) {
            if (what.equals(PAUSE)) j.pause();
            if (what.equals(GO_ON)) j.resume();
            if (what.equals(STOP)) j.stop();
        }
        shown = 0;
        update();
        return START_NOT_STICKY;
    }

    private void update() {
        if (jobs.isEmpty()) {
            running = null;
            awake.release();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        boolean works = false;
        for (Job j : jobs) works |= j.state() == Job.State.RUNNING || j.state() == Job.State.COUNTING;
        if (works) awake.acquire(AWAKE);
        else if (awake.isHeld()) awake.release();
        long now = SystemClock.elapsedRealtime();
        if (works && now - shown < EVERY) return;
        shown = now;
        getSystemService(NotificationManager.class).notify(Notes.WORK, Notes.work(jobs));
    }

    @Override
    public void onDestroy() {
        if (running == this) running = null;
        if (awake.isHeld()) awake.release();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
