package dev.thorfiles.gallery;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.View;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Work;

/**
 * Lets a script open folders, to take pictures and to try things:
 * {@code adb shell am broadcast -a dev.thorfiles.GO --es a /Pictures --es b /Download}. With {@code --es tab /Music} the
 * folder opens in a new tab of the pane in use. {@code --es settings look} opens a page of the settings, and
 * {@code --es screens one} or {@code both} chooses the displays. Each time it answers with what is in use: the pane and what
 * is marked there, the display, and what has the focus.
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
        String page = i.getStringExtra("settings"), screens = i.getStringExtra("screens");
        if (page != null) Deck.settings(page);
        if (screens != null) Deck.screens(screens.equals("both"));
        if (isOrderedBroadcast()) setResultData(state());
    }

    private static String state() {
        Pane p = Deck.front();
        Stage s = Stages.front();
        View f = s == null ? null : s.focus();
        return (p == Deck.first() ? "first" : "second") + " pane, " + p.marked().size() + " marked, "
                + (s == null ? "no display" : (s.top ? "top" : "bottom") + (Deck.onBoth() ? "" : " alone") + (s.ringShows() ? ", ring" : ", focus") + " on " + name(f) + (s.front() == null ? "" : ", with an overlay"));
    }

    private static String name(View v) {
        if (v == null) return "nothing";
        CharSequence d = v.getContentDescription();
        return d == null ? v.getClass().getSimpleName() : d.toString();
    }

    private static void go(String folder, Pane p, boolean tab) {
        if (folder == null) return;
        Work.run(stop -> Spot.parse(Spot.save(Volumes.INTERNAL, folder)), s -> {
            if (tab) p.newTab(s);
            else p.go(s);
        }, Say::failed);
    }
}
