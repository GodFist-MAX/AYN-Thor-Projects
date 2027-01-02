package dev.thorfiles.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Window;

import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Theme;

import java.util.ArrayList;

/** What both activities have in common. Each one is only a frame for its {@link Stage}; {@link Show} fills it. */
abstract class DeckActivity extends Activity {
    private static final String SCREENS = "screens";

    private Stage stage;
    private boolean alone, inRecents = true;
    /** The density and the width of the display that the views were made for. */
    private int density, width;
    private float letters;

    Stage stage() {
        return stage;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Theme.update(this);
        boolean fresh = Show.activities().isEmpty() && Show.stack().isEmpty();
        make();
        Show.there(this);
        if (!fresh) return;
        Show.open(Deck.home(), null, null);
        ArrayList<String> saved = state == null ? null : state.getStringArrayList(SCREENS);
        if (saved != null) Openings.restore(saved);
        else if (Welcome.due()) Show.open(new Welcome(), null, null);
    }

    private void make() {
        stage = new Stage(this, Screens.isTop(getDisplay()));
        resized(getResources().getConfiguration());
        stage.onFocus(Buttons::moved);
        Stage s = stage;
        stage.first(() -> Show.first(s));
        setContentView(stage);
        stage.requestFocus();
        // The stage reaches under Android's bars, so that they have the color of the app.
        Window w = getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        w.setNavigationBarContrastEnforced(false);
    }

    /** Whether the other activity was just started and shows in a moment. */
    boolean coming() {
        return false;
    }

    @Override
    protected void onStart() {
        super.onStart();
        Theme.update(this);
        Show.started(this, coming());
    }

    @Override
    protected void onResume() {
        super.onResume();
        Access.look();
    }

    @Override
    protected void onStop() {
        super.onStop();
        Show.stopped(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Show.gone(this);
        if (isFinishing() && !alone) Screens.leave();
    }

    /** Whether Android's list of recent apps may show what is on this display. */
    void inRecents(boolean on) {
        if (on == inRecents) return;
        inRecents = on;
        setRecentsScreenshotEnabled(on);
    }

    /** Ends only this one. The app stays on the other display. */
    void endAlone() {
        alone = true;
        finish();
    }

    /** The stage uses Back like the B button. Only when no view had the focus does it come here, and it must not end the app. */
    @Override
    public void onBackPressed() {
        stage.requestFocus();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArrayList(SCREENS, Openings.save());
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        // When a display goes away, Android moves what was on it to the other one.
        if (stage.top != Screens.isTop(getDisplay())) {
            if (Show.activities().size() > 1 && this instanceof SecondActivity) {
                endAlone();
                return;
            }
            Stage old = stage;
            make();
            Show.replaced(old, this);
        }
        boolean resized = resized(c);
        if (!Theme.update(this) && resized) Show.look();
    }

    /** Whether the views need other sizes, for example because the user has changed Android's text size. Each display hears of it in its own time. */
    private boolean resized(Configuration c) {
        if (c.densityDpi == density && c.screenWidthDp == width && c.fontScale == letters) return false;
        density = c.densityDpi;
        width = c.screenWidthDp;
        letters = c.fontScale;
        return true;
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        Results.result(code, result, data);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        Results.permission(code, grants);
    }
}
