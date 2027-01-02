package dev.thorfiles.apk;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.pm.PackageInstaller;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** What came of an install or an uninstall. */
final class Answer {
    /** Starts it, and hands over whom to tell. */
    interface Start {
        void with(IntentSender answer) throws IOException;
    }

    private static final AtomicInteger NEXT = new AtomicInteger();

    final int status;
    /** What Android adds for developers, or null. */
    final String words;

    private Answer(int status, String words) {
        this.status = status;
        this.words = words;
    }

    boolean done() {
        return status == PackageInstaller.STATUS_SUCCESS;
    }

    /** Whether the user said no. */
    boolean refused() {
        return status == PackageInstaller.STATUS_FAILURE_ABORTED;
    }

    /** Starts something that Android asks the user about, shows that question, and waits for the outcome. */
    static Answer wait(Start start, Stop stop) throws IOException {
        Context c = Deck.context();
        int n = NEXT.incrementAndGet();
        String action = c.getPackageName() + ".ANSWER." + n;
        BlockingQueue<Answer> answers = new LinkedBlockingQueue<>();
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                Intent question = i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && question != null) Front.run(() -> Deck.start(question, null));
                else answers.add(new Answer(status, i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)));
            }
        };
        c.registerReceiver(r, new IntentFilter(action), Context.RECEIVER_NOT_EXPORTED);
        // Android writes the outcome into it, so it can't be one that stays as it is.
        PendingIntent p = PendingIntent.getBroadcast(c, n, new Intent(action).setPackage(c.getPackageName()), PendingIntent.FLAG_MUTABLE);
        try {
            start.with(p.getIntentSender());
            while (true) {
                stop.check();
                Answer a = answers.poll(200, TimeUnit.MILLISECONDS);
                if (a != null) return a;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        } finally {
            p.cancel();
            c.unregisterReceiver(r);
        }
    }
}
