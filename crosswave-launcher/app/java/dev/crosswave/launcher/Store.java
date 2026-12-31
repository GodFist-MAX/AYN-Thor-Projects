package dev.crosswave.launcher;

import android.net.Uri;
import android.os.Environment;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Settings and play history, persisted as JSON in app-private storage. */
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
        if (!settings.has("musicDuringGames") && settings.has("pauseMusicOnLaunch"))
            Util.put(settings, "musicDuringGames", !settings.optBoolean("pauseMusicOnLaunch", true));
        settings.remove("pauseMusicOnLaunch");
        if (!settings.has("themeMusic") && settings.has("music")) Util.put(settings, "themeMusic", settings.optBoolean("music", true));
        if (!settings.has("themeMusicVol") && settings.has("musicVol")) Util.put(settings, "themeMusicVol", settings.optDouble("musicVol", 1.0));
        // Crosswave 1's home rows; the menu is CrossBar's XMB now.
        for (String k : new String[]{"music", "musicVol", "screenMode", "oneTap", "rowLabels", "badges", "layout", "rows"})
            settings.remove(k);
        JSONObject d = defaults();
        for (Iterator<String> it = d.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!settings.has(k)) Util.put(settings, k, d.opt(k));
        }
        mergeExternalConfig(false);
    }

    static JSONObject defaults() {
        return Util.obj(
                "theme", "crosswave",
                "themeIcons", true,
                "themedIcons", false,
                "themeSounds", true,
                "themeMusic", true,
                "themeMusicVol", 1.0,
                "stickLights", "theme",
                "banners", true,
                "edgeBar", false,
                "notifApps", new JSONObject(),
                "catApps", new JSONObject(),
                "hidden", new org.json.JSONArray(),
                "bgMode", "theme",
                "themeAnim", true,
                "themeWallSet", "",
                "themeLive", "off",
                "pioneerAnim", "off",
                "pioneerSpeed", 1.0,
                "pioneerDim", 1.0,
                "pioneerSpan", false,
                "pioneerScale", "stretch",
                "themeWave", false,
                "waveColor", "auto",
                "waveOverlay", true,
                "rotateSec", 15,
                "heroArt", true,
                "sounds", true,
                "soundVol", 0.6,
                "clock24", false,
                "showDate", true,
                "downloadArt", true,
                "onlineGameInfo", true,
                "musicDuringGames", false,
                "musicAllFolders", false,
                "organizeEpisodes", true,
                "customBg", "",
                "romRoot", new File(Environment.getExternalStorageDirectory(), "Roms").getAbsolutePath(),
                "romTree", "",
                "userName", "Player",
                "steamApiKey", "",
                "steamId", "",
                "discordServers", "",
                "discordUserIds", "",
                "youtubeChannels", "",
                "players", new JSONObject(),
                "perfPreset", "smooth60",
                "devMode", false,
                "topLayout", "xmb",
                "digiviceSkin", "stranger",
                "digiviceDock", "left",
                "digiviceSize", "standard",
                "widgetBoard", "");
    }

    /** A file in /sdcard/Crosswave, or CrossBar's copy when Crosswave has none (both launchers read the same keys). */
    static File shared(String name) {
        File f = new File(EXT_DIR, name);
        if (f.isFile()) return f;
        File cb = new File(Environment.getExternalStorageDirectory(), "CrossBar/" + name);
        return cb.isFile() ? cb : f;
    }

    /** Settings that config.json on shared storage may not change, since any app with file access can write it. */
    private static boolean localOnly(String k) {
        return k.startsWith("_") || k.equals("devMode");
    }

    /** Merges /sdcard/Crosswave/config.json when it is new or changed. */
    synchronized boolean mergeExternalConfig(boolean force) {
        File f = shared("config.json");
        if (!f.isFile()) return false;
        long mtime = f.lastModified();
        if (!force && settings.optLong("_configMtime") == mtime) return false;
        JSONObject c = Util.readJson(f);
        if (c == null) return false;
        for (Iterator<String> it = c.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!localOnly(k)) Util.put(settings, k, c.opt(k));
        }
        Util.put(settings, "_configMtime", mtime);
        save();
        return true;
    }

    synchronized JSONObject settings() {
        return Util.copy(settings);
    }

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

    /** Whether an app's notifications may show (Settings › Notification Settings, Friends › Notification Controls). */
    synchronized boolean notifAllowed(String pkg) {
        JSONObject n = settings.optJSONObject("notifApps");
        return n == null || n.optBoolean(pkg, true);
    }

    synchronized JSONObject obj(String k) {
        JSONObject o = settings.optJSONObject(k);
        return o == null ? new JSONObject() : o;
    }

    synchronized String preferredPlayer(String platform) {
        JSONObject p = settings.optJSONObject("players");
        return p == null ? "" : p.optString(platform, "");
    }

    Uri romTree() {
        String s = str("romTree");
        return s.isEmpty() ? null : Uri.parse(s);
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

    /** Where the user stopped a library video (ms); 0 when it was finished or barely started. */
    synchronized long videoPosition(long id) {
        JSONObject h = history.optJSONObject("video:" + id);
        return h == null ? 0 : h.optLong("pos");
    }

    /** A library video started in the player. Its title is kept so Coronamon's TV can say what it is. */
    synchronized void videoOpened(long id, String title, String sub) {
        String key = "video:" + id;
        JSONObject h = history.optJSONObject(key);
        if (h == null) h = new JSONObject();
        Util.put(h, "last", System.currentTimeMillis());
        // "Video" is the player's stand-in when it wasn't given a name; keep the real one.
        if (title != null && !title.isEmpty() && !"Video".equals(title)) {
            Util.put(h, "title", title);
            Util.put(h, "sub", sub);
        }
        Util.put(history, key, h);
        Util.writeText(historyFile, history.toString());
    }

    /** A played video moved and renamed (Organizer): the name kept for Coronamon's TV follows it. */
    synchronized void videoRenamed(long id, String title, String sub) {
        JSONObject h = history.optJSONObject("video:" + id);
        if (h == null || !h.has("title")) return;
        Util.put(h, "title", title);
        Util.put(h, "sub", sub);
        Util.writeText(historyFile, history.toString());
    }

    /** Library videos played in the player, most recent first: their history entries plus "id". */
    synchronized List<JSONObject> recentVideos(int max) {
        List<JSONObject> out = new ArrayList<>();
        for (Iterator<String> it = history.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject h = k.startsWith("video:") ? history.optJSONObject(k) : null;
            if (h == null || h.optLong("last") <= 0) continue;
            try {
                JSONObject o = Util.copy(h);
                o.put("id", Long.parseLong(k.substring(6)));
                out.add(o);
            } catch (Exception ignored) {
            }
        }
        out.sort((a, b) -> Long.compare(b.optLong("last"), a.optLong("last")));
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    synchronized void saveVideoPosition(long id, long ms) {
        String key = "video:" + id;
        JSONObject h = history.optJSONObject(key);
        if (h == null && ms <= 0) return;
        if (h == null) h = new JSONObject();
        else if (h.has("pos") && h.optLong("pos") == ms) return;
        Util.put(h, "pos", ms);
        Util.put(h, "last", System.currentTimeMillis());
        Util.put(history, key, h);
        Util.writeText(historyFile, history.toString());
    }
}
