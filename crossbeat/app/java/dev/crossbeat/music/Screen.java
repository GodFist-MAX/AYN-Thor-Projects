package dev.crossbeat.music;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Point;
import android.graphics.Rect;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import dev.crossbeat.core.GoogleAccount;

/** A full-screen window. It hides the system bars, and starts the pickers whose results the app needs. */
abstract class Screen extends Activity {
    private static final int IMPORT = 1, ACCOUNT = 2, CONFIG = 3, PERMISSION = 4;

    private Stage stage;
    private Runnable whenFocused;

    final void show(View content) {
        stage = new Stage(this, content);
        setContentView(stage);
        stage.requestFocus();
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        hideBars();
    }

    /** Where messages show, or null when this window has no place for them. */
    Notices notices() {
        return null;
    }

    /** Another window of the app came into view or left it. */
    void others() {}

    /** The displays in use changed. */
    void displays() {}

    /** The window's size in design pixels. */
    final Point size() {
        Rect b = getWindowManager().getCurrentWindowMetrics().getBounds();
        float scale = Stage.scale(b.width(), b.height());
        return new Point(Math.round(b.width() / scale), Math.round(b.height() / scale));
    }

    @Override
    public void onBackPressed() {
        if (!Pad.back()) App.get.leave();
    }

    private void hideBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsets.Type.systemBars());
    }

    @Override
    protected void onStart() {
        super.onStart();
        App.get.opened(this);
    }

    @Override
    protected void onStop() {
        App.get.closed(this);
        super.onStop();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) return;
        hideBars();
        if (stage != null && !stage.hasFocus()) stage.requestFocus();
        Runnable r = whenFocused;
        whenFocused = null;
        if (r != null) r.run();
    }

    // ---- the keyboard

    /** Runs this once the window has the keys, or shortly after when the system doesn't say so. */
    void takeKeys(Runnable then) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        if (hasWindowFocus()) {
            then.run();
            return;
        }
        whenFocused = then;
        Screens.start(this, getClass(), getDisplay().getDisplayId());
        App.get.main.postDelayed(() -> {
            if (whenFocused != then || isDestroyed()) return;
            whenFocused = null;
            then.run();
        }, 1500);
    }

    void returnKeys() {}

    // ---- pickers and permissions

    /** Lets the user pick a TikTok export. ZIP and JSON files don't always have their proper type, so all show. */
    void pickExport() {
        pick(IMPORT);
    }

    void pickYouTubeFile() {
        pick(CONFIG);
    }

    private void pick(int request) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        if (request == IMPORT) i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed",
                "application/json", "text/plain", "application/octet-stream"});
        start(i, request, "This device has no file picker");
    }

    void pickAccount() {
        start(GoogleAccount.chooser(), ACCOUNT, "This device has no Google accounts");
    }

    private void start(Intent i, int request, String missing) {
        try {
            startActivityForResult(i, request);
        } catch (RuntimeException e) {
            App.get.notice(missing);
        }
    }

    /**
     * Asks for a permission, or opens the app's settings once Android no longer asks. It wants the app to give a
     * reason after the first no, and stops asking after the second one.
     */
    void ask(String permission) {
        Prefs p = App.get.prefs;
        if (shouldShowRequestPermissionRationale(permission)) {
            p.refused(permission, true);
        } else if (p.refused(permission)) {
            Links.appSettings(this);
            return;
        }
        p.setAsked(permission);
        requestPermissions(new String[]{permission}, PERMISSION);
    }

    /** Asks once, at the moment it makes sense. After that it's up to the user. */
    void askOnce(String permission) {
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED && !App.get.prefs.asked(permission)) ask(permission);
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        App app = App.get;
        for (int i = 0; i < results.length; i++) {
            if (results[i] == PackageManager.PERMISSION_GRANTED) app.prefs.refused(permissions[i], false);
            else if (shouldShowRequestPermissionRationale(permissions[i])) app.prefs.refused(permissions[i], true);
            // Closed without an answer. Android's focus stays on the frame around the buttons, and A closes that.
            else if (!app.prefs.refused(permissions[i])) app.notice("Android's question needs a tap, not the D-pad");
        }
        app.library.recheck();
        app.playback.recheck();
        app.tell();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        App app = App.get;
        switch (request) {
            case IMPORT:
                if (data.getData() != null) app.importer.start(data.getData());
                break;
            case ACCOUNT:
                app.account.signIn(this, data, error -> {
                    app.notice(error == null ? "Signed in" : error.getMessage());
                    app.youtubeChanged();
                });
                break;
            case CONFIG:
                if (data.getData() != null) YouTubeSetup.read(app, data.getData());
                break;
            default:
        }
    }
}
