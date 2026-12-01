package dev.crosswave.launcher;

import android.os.Environment;

import org.json.JSONObject;

import java.io.File;
import java.util.Iterator;

/** Settings (including the home layout the page manages) and play history, as JSON in app-private storage. */
final class Store {
    static final File EXT_DIR = new File(Environment.getExternalStorageDirectory(), "Crosswave");

    private final File settingsFile;
    private final File historyFile;
    private JSONObject settings;
    private JSONObject history;
    private String pendingKey;
    private long pendingStart;

    Store(App app) {
        settingsFile = new File(app.getFilesDir(), "settings.json");
        historyFile = new File(app.getFilesDir(), "history.json");
        settings = Util.readJson(settingsFile);
        if (settings == null) settings = new JSONObject();
        history = Util.readJson(historyFile);
        if (history == null) history = new JSONObject();
        JSONObject d = defaults();
        for (Iterator<String> it = d.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!settings.has(k)) Util.put(settings, k, d.opt(k));
        }
    }

    static JSONObject defaults() {
        return Util.obj(
                "theme", "crosswave",
                "themedIcons", false,
                "stickLights", "theme",
                "music", true,
                "musicVol", 1.0,
                "sounds", true,
                "soundVol", 1.0,
                "screenMode", "dual",
                "oneTap", false,
                "rowLabels", true,
                "badges", true,
                "banners", true,
                "notifApps", new JSONObject(),
                "labels", new JSONObject(),
                "hidden", new org.json.JSONArray(),
                "clock24", false,
                "romRoot", new File(Environment.getExternalStorageDirectory(), "Roms").getAbsolutePath(),
                "downloadArt", true,
                "onlineGameInfo", true,
                "players", new JSONObject(),
                "perfPreset", "smooth60",
                "devMode", false);
    }

    synchronized JSONObject settings() {
        return Util.copy(settings);
    }

    /** Keys starting with "_" are the app's own and can't be set from the page. */
    synchronized void update(JSONObject patch) {
        for (Iterator<String> it = patch.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!k.startsWith("_")) Util.put(settings, k, patch.opt(k));
        }
        save();
    }

    synchronized void put(String k, Object v) {
        Util.put(settings, k, v);
        save();
    }

    synchronized String str(String k) {
        return settings.optString(k, "");
    }

    synchronized boolean bool(String k) {
        return settings.optBoolean(k);
    }

    synchronized double num(String k, double def) {
        return settings.optDouble(k, def);
    }

    synchronized JSONObject obj(String k) {
        JSONObject o = settings.optJSONObject(k);
        return o == null ? new JSONObject() : o;
    }

    synchronized String preferredPlayer(String platform) {
        JSONObject p = settings.optJSONObject("players");
        return p == null ? "" : p.optString(platform, "");
    }

    /** Whether notifications from an app may show (quick panel, badges, banners): on unless the user turned it off. */
    synchronized boolean notifAllowed(String pkg) {
        JSONObject n = settings.optJSONObject("notifApps");
        return n == null || n.optBoolean(pkg, true);
    }

    private void save() {
        Util.writeText(settingsFile, settings.toString());
    }

    synchronized void launched(String key) {
        long now = System.currentTimeMillis();
        record(key, now);
        pendingKey = key;
        pendingStart = now;
        Util.writeText(historyFile, history.toString());
    }

    /** Records a launch without timing it: apps on the bottom screen run while the menu stays up. */
    synchronized void opened(String key) {
        record(key, System.currentTimeMillis());
        Util.writeText(historyFile, history.toString());
    }

    private void record(String key, long now) {
        JSONObject h = history.optJSONObject(key);
        if (h == null) h = new JSONObject();
        Util.put(h, "last", now);
        Util.put(h, "count", h.optInt("count") + 1);
        Util.put(history, key, h);
    }

    synchronized void returned() {
        if (pendingKey == null) return;
        long dt = System.currentTimeMillis() - pendingStart;
        JSONObject h = history.optJSONObject(pendingKey);
        if (h != null && dt > 5000 && dt < 12L * 3600_000L) {
            Util.put(h, "time", h.optLong("time") + dt);
            Util.writeText(historyFile, history.toString());
        }
        pendingKey = null;
    }

    synchronized JSONObject history() {
        return Util.copy(history);
    }
}
