package dev.crossbeat.music;

import android.content.res.Configuration;
import android.graphics.Point;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Display;
import android.view.WindowManager;

/** The deck on the bottom screen. It stays there with a game or another app on the top one. */
public final class DeckActivity extends Screen {
    private Deck deck;
    private Point built;
    private boolean started, topResumed;
    private long returnedAt;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (misplaced()) {
            leave();
            return;
        }
        build();
    }

    /** The second screen is gone, or the user turned it off for the app. */
    private boolean misplaced() {
        Display d = getDisplay();
        return !Screens.two(this) || d == null || d.getDisplayId() == Display.DEFAULT_DISPLAY;
    }

    private void leave() {
        // Android moved it to the only display that is left, over whatever was there.
        if (!isFinishing()) finish();
    }

    private void build() {
        Point size = size();
        if (size.equals(built)) return;
        built = size;
        if (started) deck.stop();
        deck = new Deck(this, size.x, size.y, null);
        show(deck);
        if (started) deck.start();
    }

    @Override
    Notices notices() {
        return deck == null ? null : deck.notices();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (misplaced() || deck == null) {
            leave();
            return;
        }
        started = true;
        deck.start();
        focusable();
    }

    @Override
    protected void onStop() {
        if (started) deck.stop();
        started = false;
        super.onStop();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (misplaced()) leave();
        else build();
    }

    @Override
    void displays() {
        if (misplaced()) leave();
    }

    // ---- the controller stays with a game on the top screen

    @Override
    void others() {
        focusable();
        if (deck != null) deck.others();
    }

    @Override
    public void onTopResumedActivityChanged(boolean top) {
        super.onTopResumedActivityChanged(top);
        topResumed = top;
        focusable();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && covered()) App.get.main.postDelayed(this::giveBack, 300);
    }

    /** Something else than CrossBeat is on the top screen. */
    private static boolean covered() {
        return !App.get.visible(MainActivity.class) && !App.get.visible(ShareActivity.class);
    }

    /**
     * With a game on the top screen this window takes no keys, or a touch down here would leave the game without
     * its controller. It keeps them while it is the one with the focus anyway: Android waits for a window without
     * keys that has the focus, and then says the app doesn't respond.
     */
    private void focusable() {
        if (!covered() || topResumed || Field.typing() != null) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
    }

    /** Hands the focus back to the app on the top screen, once nothing down here needs the keyboard. */
    private void giveBack() {
        if (!covered() || !hasWindowFocus() || Field.typing() != null || isFinishing()) return;
        long now = SystemClock.uptimeMillis();
        if (now - returnedAt < 1000) return;
        returnedAt = now;
        Screens.start(this, FocusActivity.class, Display.DEFAULT_DISPLAY);
    }

    @Override
    void returnKeys() {
        if (covered()) App.get.main.postDelayed(this::giveBack, 300);
        focusable();
    }
}
