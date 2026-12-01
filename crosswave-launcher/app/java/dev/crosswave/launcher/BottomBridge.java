package dev.crosswave.launcher;

import android.content.Intent;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Display;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

/** Methods the bottom-screen page calls through window.NativeB. */
final class BottomBridge {
    private final BottomActivity act;
    private final App app = App.I;

    BottomBridge(BottomActivity act) {
        this.act = act;
    }

    /** The last view model from the top screen, or "" before the top screen has sent one. */
    @JavascriptInterface
    public String state() {
        return app.bottomState;
    }

    @JavascriptInterface
    public boolean topVisible() {
        return app.topVisible;
    }

    @JavascriptInterface
    public String lastOpened() {
        return app.lastOpened;
    }

    /** Sends a command (a JSON object) to the top screen's home. */
    @JavascriptInterface
    public void toTop(String json) {
        try {
            app.toTop(new JSONObject(json).toString());
        } catch (Exception ignored) {
        }
    }

    /** Brings the Crosswave home back on the top screen, like the Home button. */
    @JavascriptInterface
    public void showTop() {
        act.runOnUiThread(() -> {
            try {
                act.startActivity(new Intent(act, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), Screens.top());
            } catch (Exception ignored) {
            }
        });
    }

    @JavascriptInterface
    public String launchHere(String pkg) {
        Display d = act.getDisplay();
        if (d == null) return "Couldn't open that app on this screen";
        app.opening(false, app.apps.isGame(pkg), pkg);
        if (!app.apps.launch(pkg, d.getDisplayId())) {
            app.back(false);
            CoroBugs.launchFailed(act, "Couldn't open an app on the bottom screen", "package " + pkg);
            return "Couldn't open that app on this screen";
        }
        app.store.opened("app:" + pkg);
        return "";
    }

    @JavascriptInterface
    public String quick(String what, String value) {
        return app.quick.act(what, value).toString();
    }

    @JavascriptInterface
    public String mediaControl(String cmd) {
        String err = NotifListener.control(act, cmd);
        return err == null ? "" : err;
    }

    @JavascriptInterface
    public String openNotification(String key) {
        String err = NotifListener.open(key);
        return err == null ? "" : err;
    }

    @JavascriptInterface
    public String notificationAction(String key, int index) {
        String err = NotifListener.action(key, index);
        return err == null ? "" : err;
    }

    @JavascriptInterface
    public void dismissNotification(String key) {
        NotifListener.cancel(key);
    }

    @JavascriptInterface
    public void clearNotifications() {
        NotifListener.cancelAll();
    }

    @JavascriptInterface
    public void haptic(int ms) {
        Vibrator v = act.getSystemService(Vibrator.class);
        if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(Math.max(5, Math.min(ms, 40)), 60));
    }

    @JavascriptInterface
    public void reload() {
        act.runOnUiThread(act::load);
    }
}
