package dev.thorfiles.ops.screens;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Icon;
import android.service.notification.StatusBarNotification;

import dev.thorfiles.R;
import dev.thorfiles.app.Deck;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ops.Progress;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;

import java.util.List;

/** What the user sees of the jobs outside the app. Names from private places never show here. */
final class Notes {
    static final int WORK = 0x0b51;
    private static final int QUESTION = 0x0b52, END = 0x0b53;
    private static final String RUNNING = "ops.running", NEWS = "ops.news", OFFERED = "notes-offered";

    private Notes() {
    }

    private static NotificationManager manager() {
        return Deck.context().getSystemService(NotificationManager.class);
    }

    private static Notification.Builder builder(boolean news) {
        Context c = Deck.context();
        NotificationChannel ch = new NotificationChannel(news ? NEWS : RUNNING, news ? "Questions and results" : "Progress",
                news ? NotificationManager.IMPORTANCE_DEFAULT : NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(news ? "When a task needs an answer, or has ended while you were elsewhere" : "How far copying, moving and deleting is");
        manager().createNotificationChannel(ch);
        Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        Notification.Builder b = new Notification.Builder(c, ch.getId()).setSmallIcon(icon(news)).setVisibility(Notification.VISIBILITY_PRIVATE);
        if (open != null) b.setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE));
        return b;
    }

    private static Icon icon(boolean news) {
        float size = 24 * Deck.context().getResources().getDisplayMetrics().density;
        Bitmap b = Bitmap.createBitmap(Math.round(size), Math.round(size), Bitmap.Config.ARGB_8888);
        (news ? Icons.INFO : Icons.COPY).draw(new Canvas(b), 0, 0, size, 0xFFFFFFFF);
        return Icon.createWithBitmap(b);
    }

    /** The one that stays while jobs run. */
    static Notification work(List<Job> jobs) {
        Job j = first(jobs);
        Notification.Builder b = builder(false).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_PROGRESS)
                .setContentTitle(j == null ? "Working on files" : Phrases.line(j));
        boolean paused = true;
        for (Job x : jobs) paused &= x.state() == Job.State.PAUSED;
        if (j != null) {
            Progress.Now p = j.progress();
            b.setProgress(1000, Math.round(Math.max(0, p.part) * 1000), p.part < 0 && !paused);
            if (jobs.size() > 1) b.setContentText("and " + (jobs.size() - 1) + " more");
        }
        String all = jobs.size() > 1 ? " all" : "";
        b.addAction(action(paused ? "Go on" : "Pause" + all, paused ? JobService.GO_ON : JobService.PAUSE));
        b.addAction(action("Stop" + all, JobService.STOP));
        b.setPublicVersion(builder(false).setContentTitle(Deck.context().getString(R.string.app_name) + " is working on files").setShowWhen(false).build());
        return b.build();
    }

    /** The one that says the most: what runs comes first. */
    private static Job first(List<Job> jobs) {
        for (Job j : jobs) if (j.state() == Job.State.RUNNING) return j;
        return jobs.isEmpty() ? null : jobs.get(0);
    }

    /** Android hasn't shown the icon of an action for years. */
    private static Notification.Action action(String label, String what) {
        Context c = Deck.context();
        PendingIntent i = PendingIntent.getService(c, 0, new Intent(c, JobService.class).setAction(what), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, label, i).build();
    }

    static void question(Job j) {
        manager().notify(QUESTION, builder(true).setAutoCancel(true).setContentTitle("A question is waiting for you").setContentText(Phrases.title(j)).build());
    }

    static void over(Job j, String text) {
        manager().notify(String.valueOf(j.id), END, builder(true).setAutoCancel(true).setContentTitle(j.failed() > 0 ? "Not everything worked" : "Done").setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text)).build());
    }

    /** The app shows again, so they have done their work. */
    static void clear() {
        manager().cancel(QUESTION);
        for (StatusBarNotification n : manager().getActiveNotifications()) if (n.getId() == END) manager().cancel(n.getTag(), END);
    }

    static boolean allowed() {
        return Deck.context().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Says once, while something long runs, that the notifications can show it. */
    static void offer() {
        if (allowed() || Hub.prefs().is(OFFERED, false)) return;
        Hub.prefs().put(OFFERED, true);
        Say.it("The notifications can show how far this is, also outside the app.", "Allow", () -> Deck.permission(Manifest.permission.POST_NOTIFICATIONS, ok -> { }));
    }
}
