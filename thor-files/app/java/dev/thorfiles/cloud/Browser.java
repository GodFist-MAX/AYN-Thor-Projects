package dev.thorfiles.cloud;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screens;
import dev.thorfiles.ui.Say;

import java.lang.ref.WeakReference;

/** The user's own browser, for signing in and for everything else that a service shows on the web. */
final class Browser {
    /** With this, browsers that can do that open a tab above the app in place of a window of their own. The way back is shorter then. */
    private static final String TAB = "android.support.customtabs.extra.SESSION";

    /** What the page of a sign-in lies over. */
    private static WeakReference<Activity> covered = new WeakReference<>(null);

    private Browser() {
    }

    /** Opens the page where the user signs in, each time on the same display. False if there is no browser. */
    static boolean signIn(String page) {
        Activity on = covered.get();
        if (on == null || on.isDestroyed() || on.isFinishing()) on = Deck.activity();
        if (on == null) return false;
        covered = new WeakReference<>(on);
        Bundle tab = new Bundle();
        tab.putBinder(TAB, null);
        return open(on, intent(page).putExtras(tab), null);
    }

    /** Takes what shows the page away, so that the app is in front again. From outside, it may be that Android doesn't allow that. */
    static void back(Context from) {
        Activity on = covered.get();
        covered = new WeakReference<>(null);
        Intent i;
        Bundle where = null;
        if (on == null || on.isDestroyed() || on.isFinishing()) {
            i = from.getPackageManager().getLaunchIntentForPackage(from.getPackageName());
        } else {
            i = new Intent(from, on.getClass()).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            where = Screens.on(on.getDisplay());
        }
        from.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), where);
    }

    /** Opens any other page, in a window of its own. */
    static void show(String page) {
        show(page, null);
    }

    /** The same on the display that isn't in use, if the app is on both. What the user reads in the app stays where it is then. */
    static void beside(String page) {
        Activity on = Deck.activity();
        show(page, on == null || !Deck.onBoth() ? null : Screens.on(Screens.isTop(on.getDisplay()) ? Screens.bottom(on) : null));
    }

    private static void show(String page, Bundle where) {
        // Some of these addresses come from a server.
        if (page == null || !page.startsWith("https://")) {
            Say.it("There is no page on the web for that.");
            return;
        }
        Activity on = Deck.activity();
        if (on != null && !open(on, intent(page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), where)) Say.it("There is no browser on this device.");
    }

    /** For the browser and for no other app, also if the service has one that opens its addresses. */
    private static Intent intent(String page) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(page));
        i.setSelector(new Intent(Intent.ACTION_VIEW, Uri.parse("http:")).addCategory(Intent.CATEGORY_BROWSABLE));
        return i;
    }

    private static boolean open(Activity on, Intent i, Bundle where) {
        try {
            on.startActivity(i, where);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }
}
