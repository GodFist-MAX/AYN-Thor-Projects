package dev.crosswave.launcher;

import android.app.role.RoleManager;
import android.content.Intent;
import android.net.Uri;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.Display;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/** Methods the web UI calls through window.Native. Each returns "" on success or a message. */
final class Bridge {
    private final MainActivity act;
    private final App app = App.I;

    Bridge(MainActivity act) {
        this.act = act;
    }

    private static String ok(String err) {
        return err == null ? "" : err;
    }

    /** The theme's moving wallpaper for the native layer behind the page (WallLayer); false when the page draws it itself. */
    @JavascriptInterface
    public boolean wall(String themeId, String rel) {
        File f = WallLayer.file(themeId, rel);
        boolean video = WallLayer.isVideo(rel);
        act.runOnUiThread(() -> act.setWall(f, video));
        return f != null;
    }

    /** Plays an imported .lkd behind the page. False while that one isn't on the screen yet: MainActivity.pioneer tells the page. */
    @JavascriptInterface
    public boolean lkd(String id) {
        act.runOnUiThread(() -> LkdDirector.apply(app));
        return LkdDirector.playing(id);
    }

    /** Storage picker. The file lands in /sdcard/Crosswave/lkd and the page is told its name. */
    @JavascriptInterface
    public void pickLkd() {
        act.runOnUiThread(() -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try {
                act.startActivityForResult(i, MainActivity.REQ_LKD);
            } catch (Exception e) {
                act.js("window.CB&&CB.toast('Could not open storage')");
            }
        });
    }

    /** Downloads one .lkd from an https link the user typed. The link is not stored. */
    @JavascriptInterface
    public void importLkdUrl(String url) {
        app.io.execute(() -> {
            try {
                File saved = LkdLibrary.importUrl(act, url);
                act.js("window.CB&&CB.pioneerImported(" + org.json.JSONObject.quote(saved.getName()) + ")");
            } catch (Exception e) {
                act.js("window.CB&&CB.toast('Could not import that link')");
            }
        });
    }

    @JavascriptInterface
    public String launchApp(String pkg) {
        app.opening(true, app.apps.isGame(pkg));
        app.edge.covered(Platforms.twoScreens(pkg));
        if (!app.apps.launch(pkg)) {
            app.back(true);
            CoroBugs.launchFailed(act, "Couldn't open an app from the menu", "package " + pkg);
            return "Couldn't open that app";
        }
        app.store.launched("app:" + pkg);
        return "";
    }

    @JavascriptInterface
    public void clearMediaHistory() {
        app.mediaHistory.clear();
    }

    /** An item from an app's feed (see Feeds): the app's launch intent, with the extras the app gave for it. */
    @JavascriptInterface
    public String openFeed(String pkg, String extras) {
        Intent i = act.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return "That app isn't installed";
        try {
            JSONObject o = new JSONObject(extras);
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                Object v = o.get(k);
                if (v instanceof Integer) i.putExtra(k, (int) (Integer) v);
                else if (v instanceof Long) i.putExtra(k, (long) (Long) v);
                else if (v instanceof Boolean) i.putExtra(k, (boolean) (Boolean) v);
                else if (v instanceof String) i.putExtra(k, (String) v);
            }
        } catch (Exception e) {
            return "Couldn't open that";
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.opening(true, app.apps.isGame(pkg));
        try {
            act.startActivity(i, Screens.on(android.view.Display.DEFAULT_DISPLAY));
        } catch (Exception e) {
            app.back(true);
            CoroBugs.launchFailed(act, "Couldn't open a bottom-screen feed item", "package " + pkg + ": " + e);
            return "Couldn't open that app";
        }
        app.store.launched("app:" + pkg);
        return "";
    }

    @JavascriptInterface
    public String launchGame(String id, String player) {
        JSONObject g = app.games.byId(id);
        if (g == null) return "Game not found. Try Rescan Games.";
        app.opening(true, true);
        String err = Platforms.launch(act, g, player);
        if (err == null) app.store.launched("game:" + id);
        else {
            app.back(true);
            CoroBugs.launchFailed(act, err, "game " + id + (player == null || player.isEmpty() ? "" : ", player " + player));
        }
        return ok(err);
    }

    @JavascriptInterface
    public String startShortcut(String pkg, String id) {
        app.opening(true, app.apps.isGame(pkg));
        String err = app.apps.startShortcut(pkg, id);
        if (err != null && app.apps.launch(pkg)) return "";
        if (err != null) {
            app.back(true);
            CoroBugs.launchFailed(act, "Couldn't open an app shortcut", "package " + pkg + ", shortcut " + id + ": " + err);
        }
        return ok(err);
    }

    @JavascriptInterface
    public String openUrl(String url, String pkg) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (pkg != null && !pkg.isEmpty() && Platforms.installed(act, pkg)) i.setPackage(pkg);
        app.opening(true, app.apps.isGame(i.getPackage()));
        try {
            act.startActivity(i);
            return "";
        } catch (Exception e) {
            try {
                i.setPackage(null);
                act.startActivity(i);
                return "";
            } catch (Exception e2) {
                app.back(true);
                return "Nothing can open that link";
            }
        }
    }

    @JavascriptInterface
    public String openSettings(String which) {
        String action;
        switch (which) {
            case "wifi": action = Settings.ACTION_WIFI_SETTINGS; break;
            case "bluetooth": action = Settings.ACTION_BLUETOOTH_SETTINGS; break;
            case "display": action = Settings.ACTION_DISPLAY_SETTINGS; break;
            case "sound": action = Settings.ACTION_SOUND_SETTINGS; break;
            case "battery": action = Intent.ACTION_POWER_USAGE_SUMMARY; break;
            case "storage": action = Settings.ACTION_INTERNAL_STORAGE_SETTINGS; break;
            case "apps": action = Settings.ACTION_APPLICATION_SETTINGS; break;
            case "date": action = Settings.ACTION_DATE_SETTINGS; break;
            case "home": action = Settings.ACTION_HOME_SETTINGS; break;
            case "notifications": action = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS; break;
            case "allfiles": action = Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION; break;
            case "usage": action = Settings.ACTION_USAGE_ACCESS_SETTINGS; break;
            case "overlay": action = Settings.ACTION_MANAGE_OVERLAY_PERMISSION; break;
            default: action = Settings.ACTION_SETTINGS; break;
        }
        Intent i = new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if ("allfiles".equals(which)) i.setData(Uri.parse("package:" + act.getPackageName()));
        try {
            act.startActivity(i);
            return "";
        } catch (Exception e) {
            try {
                act.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return "";
            } catch (Exception e2) {
                return "Settings unavailable";
            }
        }
    }

    @JavascriptInterface
    public void appInfo(String pkg) {
        try {
            act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + AppsRepo.pkgOf(pkg)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
        }
    }

    @JavascriptInterface
    public void uninstall(String pkg) {
        try {
            act.startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + AppsRepo.pkgOf(pkg))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
        }
    }

    @JavascriptInterface
    public void requestRomAccess() {
        act.runOnUiThread(() -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            String root = app.store.str("romRoot");
            String sd = "/storage/emulated/0/";
            String rel = root.startsWith(sd) ? root.substring(sd.length()) : "Roms";
            i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + rel));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try {
                act.startActivityForResult(i, MainActivity.REQ_TREE);
            } catch (Exception ignored) {
            }
        });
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

    @JavascriptInterface
    public void music(String cmd, String arg) {
        MusicService.command(act, cmd, arg);
    }

    @JavascriptInterface
    public String mediaControl(String pkg, String cmd) {
        return ok(NotifListener.control(act, pkg, cmd));
    }

    /** Plays in Crosswave's own player: {"i": index, "items": [{id, title, sub}]}, or one video's id. */
    @JavascriptInterface
    public void playVideoNative(String arg) {
        Intent i = new Intent(act, PlayerActivity.class);
        try {
            if (arg != null && arg.startsWith("{")) {
                JSONObject o = new JSONObject(arg);
                JSONArray items = o.getJSONArray("items");
                int at = Math.max(0, Math.min(o.optInt("i"), items.length() - 1));
                i.setData(MediaRepo.uri("video", items.getJSONObject(at).getLong("id")))
                        .putExtra(PlayerActivity.EXTRA_LIST, items.toString())
                        .putExtra(PlayerActivity.EXTRA_INDEX, at);
            } else {
                i.setData(MediaRepo.uri("video", Long.parseLong(arg)));
            }
        } catch (Exception e) {
            return;
        }
        app.opening(true, false);
        if (MusicService.playing()) MusicService.command(act, "pause", null);
        act.startActivity(i);
    }

    /** The video player's cast entry: the TV session's state, or that none is active. */
    @JavascriptInterface
    public String castStatus() {
        return CastEntry.report();
    }

    /** The web video player started ("" when it paused or closed), for the joystick lights. */
    @JavascriptInterface
    public void videoPlaying(String id) {
        try {
            app.lights.video(id == null || id.isEmpty() ? null : MediaRepo.uri("video", Long.parseLong(id)));
        } catch (NumberFormatException e) {
            app.lights.video(null);
        }
    }

    @JavascriptInterface
    public String openNotification(String key) {
        return ok(NotifListener.open(key));
    }

    @JavascriptInterface
    public void rescan() {
        app.io.execute(() -> {
            app.games.scan(true);
            act.js("window.CB&&CB.reload()");
        });
    }

    @JavascriptInterface
    public void refreshSocial() {
        app.social.refreshAsync();
    }

    @JavascriptInterface
    public boolean reloadConfig() {
        boolean changed = app.store.mergeExternalConfig(true);
        app.social.refreshAsync();
        return changed;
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

    @JavascriptInterface
    public String serverUrl() {
        return app.server.url("");
    }

    /** The view model for the bottom screen (JSON), sent whenever the selection changes. */
    @JavascriptInterface
    public void bottom(String json) {
        app.toBottom(json);
    }

    @JavascriptInterface
    public boolean hasBottomScreen() {
        return Screens.bottom(act) != null;
    }

    @JavascriptInterface
    public String launchAppOnBottom(String pkg) {
        Display d = Screens.bottom(act);
        if (d == null) return "There is no second screen";
        app.opening(false, app.apps.isGame(pkg));
        if (!app.apps.launch(pkg, d.getDisplayId())) {
            app.back(false);
            return "Couldn't open that app on the bottom screen";
        }
        app.store.opened("app:" + pkg);
        return "";
    }

    @JavascriptInterface
    public void setBottomScreen(boolean on) {
        act.runOnUiThread(() -> act.setBottomScreen(on));
    }

    @JavascriptInterface
    public void closeApp(String pkg) {
        app.apps.close(pkg);
    }

    /** A quick menu switch or slider (Quick.act); returns the new state as JSON. */
    @JavascriptInterface
    public String quick(String what, String value) {
        return app.quick.act(what, value).toString();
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

    /** Digivice layout: which side the wheel is on, whether the widget panel should show, and the look it matches. */
    @JavascriptInterface
    public void widgetFrame(String dock, String size, boolean on, String look) {
        act.runOnUiThread(() -> {
            if (act.widgets != null) act.widgets.frame(dock, size, on, look);
        });
    }

    /** The startup logo has faded, so the widget panel, which lies over the page, can show. */
    @JavascriptInterface
    public void logoGone() {
        act.runOnUiThread(() -> {
            if (act.widgets != null) act.widgets.cover(false);
        });
    }

    /** Something opened over the page's menu, such as the music player or a dialog, or the last of it has closed. */
    @JavascriptInterface
    public void widgetsAway(boolean on) {
        act.runOnUiThread(() -> {
            if (act.widgets != null) act.widgets.away(on);
        });
    }

    /** The category list beside the ring is this wide, or 0 when it is closed, so the widget host leaves that strip. */
    @JavascriptInterface
    public void widgetList(int width) {
        act.runOnUiThread(() -> {
            if (act.widgets != null) act.widgets.showList(width);
        });
    }

    /** The widest that list can be with a column of widgets beside it. 0 until the panel has been laid out. */
    @JavascriptInterface
    public int listRoom() {
        return act.widgets == null ? 0 : act.widgets.listRoom();
    }

    @JavascriptInterface
    public void pickWidget() {
        act.runOnUiThread(() -> {
            if (act.widgets != null) act.widgets.pickWidget();
        });
    }

    @JavascriptInterface
    public void pinApp() {
        act.runOnUiThread(() -> {
            if (act.widgets != null) act.widgets.pinApp();
        });
    }

    /** The page applied a theme or changed a setting the native side follows (lights, theme music, frame rate). */
    @JavascriptInterface
    public void settingsChanged() {
        app.settingsChanged();
    }

    /** Something for the bottom page besides the selection (the quick menu opening, a key while it's open). */
    @JavascriptInterface
    public boolean bottomEvent(String json) {
        if (app.bottom == null) return false;
        app.bottomEvent(json);
        return true;
    }

    @JavascriptInterface
    public void openShot(String id) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(PlayLog.shotUri(Long.parseLong(id)), "image/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            app.opening(true, false);
            act.startActivity(i, Screens.top());
        } catch (Exception e) {
            app.back(true);
        }
    }
}
