package dev.crosswave.launcher;

import android.app.role.RoleManager;
import android.content.Intent;
import android.net.Uri;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Display;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

/** Methods the top page calls through window.Native. Launchers return "" on success or a message. */
final class Bridge {
    private final MainActivity act;
    private final App app = App.I;

    Bridge(MainActivity act) {
        this.act = act;
    }

    private static String ok(String err) {
        return err == null ? "" : err;
    }

    @JavascriptInterface
    public String launchApp(String pkg) {
        app.opening(true, app.apps.isGame(pkg), pkg);
        if (!app.apps.launch(pkg)) {
            app.back(true);
            CoroBugs.launchFailed(act, "Couldn't open an app from the home screen", "package " + pkg);
            return "Couldn't open that app";
        }
        app.store.launched("app:" + pkg);
        return "";
    }

    @JavascriptInterface
    public String launchAppOnBottom(String pkg) {
        Display d = Screens.bottom(act);
        if (d == null) return "There is no second screen";
        app.opening(false, app.apps.isGame(pkg), pkg);
        if (!app.apps.launch(pkg, d.getDisplayId())) {
            app.back(false);
            return "Couldn't open that app on the bottom screen";
        }
        app.store.opened("app:" + pkg);
        return "";
    }

    @JavascriptInterface
    public String launchGame(String id, String player) {
        JSONObject g = app.games.byId(id);
        if (g == null) return "Game not found. Try Rescan Games.";
        Platforms.Platform p = Platforms.byId(g.optString("platform"));
        Platforms.Player pl = p == null ? null : Platforms.resolve(act, p,
                player == null || player.isEmpty() ? app.store.preferredPlayer(p.id) : player);
        app.opening(true, true, pl == null ? null : pl.pkg);
        String err = Platforms.launch(act, g, player);
        if (err == null) app.store.launched("game:" + id);
        else {
            app.back(true);
            CoroBugs.launchFailed(act, err, "game " + id + (player == null || player.isEmpty() ? "" : ", player " + player));
        }
        return ok(err);
    }

    @JavascriptInterface
    public String shortcuts(String pkg) {
        return app.apps.shortcuts(pkg).toString();
    }

    @JavascriptInterface
    public String startShortcut(String pkg, String id) {
        app.opening(true, app.apps.isGame(pkg), pkg);
        String err = app.apps.startShortcut(pkg, id);
        if (err != null) {
            app.back(true);
            CoroBugs.launchFailed(act, "Couldn't open an app shortcut", "package " + pkg + ", shortcut " + id + ": " + err);
        }
        return ok(err);
    }

    @JavascriptInterface
    public void closeApp(String pkg) {
        app.apps.close(pkg);
    }

    @JavascriptInterface
    public String openSettings(String which) {
        String action;
        Uri data = null;
        switch (which) {
            case "wifi": action = Settings.ACTION_WIFI_SETTINGS; break;
            case "bluetooth": action = Settings.ACTION_BLUETOOTH_SETTINGS; break;
            case "display": action = Settings.ACTION_DISPLAY_SETTINGS; break;
            case "sound": action = Settings.ACTION_SOUND_SETTINGS; break;
            case "battery": action = Intent.ACTION_POWER_USAGE_SUMMARY; break;
            case "storage": action = Settings.ACTION_INTERNAL_STORAGE_SETTINGS; break;
            case "apps": action = Settings.ACTION_APPLICATION_SETTINGS; break;
            case "home": action = Settings.ACTION_HOME_SETTINGS; break;
            case "notifications": action = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS; break;
            case "usage": action = Settings.ACTION_USAGE_ACCESS_SETTINGS; break;
            case "write": action = Settings.ACTION_MANAGE_WRITE_SETTINGS; data = Uri.parse("package:" + act.getPackageName()); break;
            case "allfiles": action = Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION; data = Uri.parse("package:" + act.getPackageName()); break;
            case "app": action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS; data = Uri.parse("package:" + act.getPackageName()); break;
            case "thor": {
                Intent i = act.getPackageManager().getLaunchIntentForPackage("com.odin.settings");
                if (i != null) return start(i);
                action = Settings.ACTION_SETTINGS;
                break;
            }
            default: action = Settings.ACTION_SETTINGS; break;
        }
        Intent i = new Intent(action);
        if (data != null) i.setData(data);
        String err = start(i);
        return err.isEmpty() ? "" : start(new Intent(Settings.ACTION_SETTINGS));
    }

    private String start(Intent i) {
        try {
            app.opening(true, false, null);
            act.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), Screens.top());
            return "";
        } catch (Exception e) {
            app.back(true);
            return "Settings unavailable";
        }
    }

    @JavascriptInterface
    public void appInfo(String pkg) {
        start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
    }

    @JavascriptInterface
    public void uninstall(String pkg) {
        start(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)));
    }

    @JavascriptInterface
    public void requestDefaultHome() {
        act.runOnUiThread(() -> {
            try {
                RoleManager rm = act.getSystemService(RoleManager.class);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                    act.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), MainActivity.REQ_HOME);
                    return;
                }
            } catch (Exception ignored) {
            }
            openSettings("home");
        });
    }

    /** A quick-panel switch (see Quick); returns the panel's new state as JSON. */
    @JavascriptInterface
    public String quick(String what, String value) {
        return app.quick.act(what, value).toString();
    }

    @JavascriptInterface
    public String mediaControl(String cmd) {
        return ok(NotifListener.control(act, cmd));
    }

    @JavascriptInterface
    public String openNotification(String key) {
        return ok(NotifListener.open(key));
    }

    @JavascriptInterface
    public String notificationAction(String key, int index) {
        return ok(NotifListener.action(key, index));
    }

    @JavascriptInterface
    public void dismissNotification(String key) {
        NotifListener.cancel(key);
    }

    @JavascriptInterface
    public void clearNotifications() {
        NotifListener.cancelAll();
    }

    /** The page applied a theme or changed a setting the native side follows (lights, music, frame rate). */
    @JavascriptInterface
    public void settingsChanged() {
        app.settingsChanged();
    }

    @JavascriptInterface
    public void rescan() {
        app.io.execute(() -> {
            app.games.scan(true);
            act.js("window.CW&&CW.reload(true)");
        });
    }

    @JavascriptInterface
    public void haptic(int ms) {
        Vibrator v = act.getSystemService(Vibrator.class);
        if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(Math.max(5, Math.min(ms, 60)), 80));
    }

    @JavascriptInterface
    public void setTextMode(boolean on) {
        act.textMode = on;
        act.runOnUiThread(() -> act.showKeyboard(on));
    }

    @JavascriptInterface
    public void reload() {
        act.runOnUiThread(act::load);
    }

    /** The view model for the bottom screen (JSON), sent whenever the selection changes. */
    @JavascriptInterface
    public void bottom(String json) {
        app.toBottom(json);
    }

    /** A message for the bottom page that isn't the selection (theme changed, quick panel, a forwarded key). */
    @JavascriptInterface
    public void bottomEvent(String json) {
        app.bottomEvent(json);
    }

    @JavascriptInterface
    public boolean hasBottomScreen() {
        return Screens.bottom(act) != null;
    }

    @JavascriptInterface
    public void setScreenMode(String mode) {
        act.runOnUiThread(() -> act.setScreenMode(mode));
    }

    @JavascriptInterface
    public void openShot(String id) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(PlayLog.shotUri(Long.parseLong(id)), "image/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            start(i);
        } catch (NumberFormatException ignored) {
        }
    }
}
