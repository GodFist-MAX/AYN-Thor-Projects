package dev.thor.livewallpaper;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Bundle;
import android.view.Display;
import android.view.KeyEvent;
import android.view.View;

import dev.thor.livewallpaper.ui.Oel;

/**
 * The deck on the bottom screen. {@link PickerActivity} opens it there, fills it and closes it.
 *
 * <p>It is an activity and not a Presentation, because Android lets an activity hide the navigation
 * bar of its screen even while the other screen has the focus. Over a Presentation that bar stays,
 * and it takes the touches meant for the buttons under it. An activity also hears about Home.
 */
public final class DeckActivity extends Activity {
    /** The picker on the top screen. Both windows run on the same thread. */
    interface Owner {
        /** @return what to show here */
        View deckOpened(DeckActivity window);

        /** Android took this window away. It may be about to make it again. */
        void deckClosed(DeckActivity window);

        /** The window came up, for the first time or after sleep. */
        void deckUp();

        /** Somebody went home on this screen, or to another app. */
        void deckLeft();

        /** @return true if this was one of the picker's buttons */
        boolean deckKey(KeyEvent event);
    }

    /** Who wants a deck on the bottom screen now. A window that opens after that closes again. */
    private static Owner wanted;

    private Owner owner;
    private boolean up;

    static void open(Activity from, Owner owner, int displayId) {
        wanted = owner;
        // The person did not leave the picker, so onUserLeaveHint must not hear about this.
        Intent intent = new Intent(from, DeckActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        from.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle());
    }

    /** Closes a window that is still on its way. */
    static void cancel(Owner owner) {
        if (wanted == owner) wanted = null;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        fill();
    }

    /** The picker was restarted and takes over the window that is already here. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        fill();
    }

    private void fill() {
        // Android falls back to the top screen when it cannot use the one it was asked for.
        boolean misplaced = getDisplay().getDisplayId() == Display.DEFAULT_DISPLAY;
        if (wanted == null || misplaced) {
            finish();
            return;
        }
        owner = wanted;
        setContentView(owner.deckOpened(this));
        FullScreen.fill(getWindow(), Oel.VOID);
    }

    @Override
    protected void onStart() {
        super.onStart();
        up = true;
        if (owner != null) owner.deckUp();
    }

    @Override
    protected void onStop() {
        up = false;
        super.onStop();
    }

    /** @return false while its screen is off */
    boolean isUp() {
        return up;
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (owner != null && !isFinishing()) owner.deckLeft();
    }

    @Override
    protected void onDestroy() {
        if (owner != null) owner.deckClosed(this);
        super.onDestroy();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return owner != null && owner.deckKey(event) || super.dispatchKeyEvent(event);
    }
}
