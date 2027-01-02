package dev.thorfiles.gallery;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

/**
 * Lets a script open folders, to take pictures and to try things:
 * {@code adb shell am broadcast -a dev.thorfiles.GO --es a /Pictures --es b /Download}. With {@code --es tab /Music} the
 * folder opens in a new tab of the pane in use.
 */
final class Remote extends BroadcastReceiver {
    static void start(Context c) {
        c.registerReceiver(new Remote(), new IntentFilter("dev.thorfiles.GO"));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        go(i.getStringExtra("a"), Deck.first(), false);
        go(i.getStringExtra("b"), Deck.second(), false);
        go(i.getStringExtra("tab"), Deck.front(), true);
    }

    private static void go(String folder, Pane p, boolean tab) {
        if (folder == null) return;
        Work.run(stop -> Spot.parse(Spot.save(Volumes.INTERNAL, folder)), s -> {
            if (tab) p.newTab(s);
            else p.go(s);
        }, Say::failed);
    }
}
