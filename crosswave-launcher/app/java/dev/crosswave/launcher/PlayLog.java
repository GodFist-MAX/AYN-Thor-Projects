package dev.crosswave.launcher;

import android.app.usage.UsageStats;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cocoon's "Log" and "Picnic" pods, Crosswave's way: playtime and launch ranking for every app and
 * game, and the device's screenshots grouped by the app they were taken in.
 */
final class PlayLog {
    /** Android names screenshots "Screenshot_20261130-181848_App Name.png". */
    private static final Pattern SHOT = Pattern.compile("^Screenshot_(\\d{8})[-_](\\d{6})(?:_(.+?))?\\.(?:png|jpe?g|webp)$",
            Pattern.CASE_INSENSITIVE);

    private PlayLog() {
    }

    /** Apps by time in front over the last 90 days (as the menu shows elsewhere) (Android's usage stats), plus emulator games Crosswave started. */
    static JSONArray ranking(App app) {
        Map<String, UsageStats> usage = app.apps.usage(90);
        JSONObject history = app.store.history();
        JSONArray apps = app.apps.json();
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < apps.length(); i++) {
            JSONObject a = apps.optJSONObject(i);
            String pkg = a.optString("pkg");
            // Android counts a package's time as one.
            if (!pkg.equals(AppsRepo.pkgOf(pkg))) continue;
            UsageStats u = usage.get(pkg);
            long time = u == null ? 0 : u.getTotalTimeInForeground();
            JSONObject h = history.optJSONObject("app:" + pkg);
            int count = h == null ? 0 : h.optInt("count");
            long last = Math.max(u == null ? 0 : u.getLastTimeUsed(), h == null ? 0 : h.optLong("last"));
            if (time < 60_000 && count == 0) continue;
            out.add(Util.obj("id", "app:" + pkg, "pkg", pkg, "cls", a.optString("cls"), "label", a.optString("label"),
                    "kind", a.optString("kind"), "updated", a.optLong("updated"), "time", time, "count", count, "last", last));
        }
        for (Iterator<String> it = history.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!k.startsWith("game:")) continue;
            JSONObject h = history.optJSONObject(k);
            JSONObject g = app.games.byId(k.substring(5));
            if (h == null || g == null) continue;
            out.add(Util.obj("id", k, "game", g.optString("id"), "label", g.optString("title"),
                    "platform", g.optString("platform"), "kind", "rom", "time", h.optLong("time"),
                    "count", h.optInt("count"), "last", h.optLong("last")));
        }
        Collections.sort(out, (a, b) -> Long.compare(b.optLong("time"), a.optLong("time")));
        JSONArray arr = new JSONArray();
        for (JSONObject o : out) arr.put(o);
        return arr;
    }

    /** Screenshots, newest first, grouped by the app named in the file name. */
    static JSONArray screenshots(App app) {
        LinkedHashMap<String, JSONObject> groups = new LinkedHashMap<>();
        Map<String, String> pkgByLabel = new HashMap<>();
        JSONArray apps = app.apps.json();
        for (int i = 0; i < apps.length(); i++) {
            JSONObject a = apps.optJSONObject(i);
            pkgByLabel.put(a.optString("label").toLowerCase(Locale.ROOT), a.optString("pkg"));
        }
        String[] cols = {MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT};
        Uri uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
        try (Cursor c = app.getContentResolver().query(uri, cols,
                MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", new String[]{"%Screenshots%"},
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            int n = 0;
            while (c != null && c.moveToNext() && n < 800) {
                n++;
                long id = c.getLong(0);
                String name = c.getString(1);
                long taken = c.getLong(2);
                if (taken <= 0) taken = c.getLong(3) * 1000;
                Matcher m = SHOT.matcher(name == null ? "" : name);
                String label = m.matches() && m.group(3) != null ? m.group(3).replace('_', ' ').trim() : "";
                String key = label.isEmpty() ? "Other" : label;
                JSONObject g = groups.get(key);
                if (g == null) {
                    String pkg = pkgByLabel.get(label.toLowerCase(Locale.ROOT));
                    g = Util.obj("app", key, "pkg", pkg == null ? "" : pkg, "items", new JSONArray(), "latest", taken);
                    groups.put(key, g);
                }
                g.optJSONArray("items").put(Util.obj("id", id, "time", taken, "w", c.getInt(4), "h", c.getInt(5)));
            }
        } catch (Exception ignored) {
        }
        JSONArray arr = new JSONArray();
        for (JSONObject g : groups.values()) {
            Util.put(g, "count", g.optJSONArray("items").length());
            arr.put(g);
        }
        return arr;
    }

    static Uri shotUri(long id) {
        return ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), id);
    }
}
