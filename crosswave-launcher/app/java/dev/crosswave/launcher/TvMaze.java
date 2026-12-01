package dev.crosswave.launcher;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * A show's premiere year and episode titles from TVmaze (free, no account). Only the show's name is sent.
 * Some franchises are one TVmaze show with a season per series ("Kamen Rider Series", season 36 "Kamen
 * Rider Zeztz"), so when no show has the exact name, seasons of shows named by its first words are tried.
 * Answers, misses included, are cached for a day in tvmaze.json.
 */
final class TvMaze {
    private static final String API = "https://api.tvmaze.com";
    private static final long DAY = 24 * 3600_000L;

    static final class Show {
        final String name;
        final int year;
        /** "season:episode" → title; for a franchise season, "0:episode". */
        private final Map<String, String> titles = new HashMap<>();
        private final boolean oneSeason;

        Show(String name, int year, boolean oneSeason) {
            this.name = name;
            this.year = year;
            this.oneSeason = oneSeason;
        }

        /** The episode's title, or null when TVmaze has none worth showing ("TBA", "Episode 12"). */
        String title(int season, int episode) {
            return titles.get((oneSeason ? 0 : season) + ":" + episode);
        }
    }

    private TvMaze() {
    }

    /** Looks the show up (blocking; call it off the main thread). Null when TVmaze doesn't know it or can't be reached. */
    static synchronized Show find(File cacheDir, String showName, int year) {
        String key = EpisodeName.norm(showName) + (year > 0 ? " " + year : "");
        File cacheFile = new File(cacheDir, "tvmaze.json");
        JSONObject cache = Util.readJson(cacheFile);
        if (cache == null) cache = new JSONObject();
        JSONObject hit = cache.optJSONObject(key);
        if (hit != null && System.currentTimeMillis() - hit.optLong("at") < DAY) return fromJson(hit);
        JSONObject fresh;
        try {
            fresh = lookup(showName, year);
        } catch (Exception e) {
            Log.w(Organizer.TAG, "TVmaze lookup failed for " + showName + ": " + e);
            return hit != null ? fromJson(hit) : null;
        }
        Util.put(fresh, "at", System.currentTimeMillis());
        Util.put(cache, key, fresh);
        Util.writeText(cacheFile, cache.toString());
        return fromJson(fresh);
    }

    private static Show fromJson(JSONObject o) {
        if (o.optString("name").isEmpty()) return null;
        Show s = new Show(o.optString("name"), o.optInt("year"), o.optBoolean("oneSeason"));
        JSONObject t = o.optJSONObject("titles");
        if (t != null) for (java.util.Iterator<String> it = t.keys(); it.hasNext(); ) {
            String k = it.next();
            s.titles.put(k, t.optString(k));
        }
        return s;
    }

    /** {name, year, oneSeason, titles}, or {} when there's no match. */
    private static JSONObject lookup(String showName, int year) throws Exception {
        String want = EpisodeName.norm(showName);
        JSONArray found = new JSONArray(get("/search/shows?q=" + Util.enc(showName)));
        for (int i = 0; i < found.length(); i++) {
            JSONObject show = found.getJSONObject(i).getJSONObject("show");
            int premiered = year(show.optString("premiered"));
            if (!EpisodeName.norm(show.optString("name")).equals(want) || (year > 0 && premiered != year)) continue;
            JSONObject titles = new JSONObject();
            JSONArray eps = new JSONArray(get("/shows/" + show.getInt("id") + "/episodes"));
            for (int k = 0; k < eps.length(); k++) {
                JSONObject e = eps.getJSONObject(k);
                String t = usable(e.optString("name"));
                if (t != null && !e.isNull("number")) Util.put(titles, e.optInt("season") + ":" + e.optInt("number"), t);
            }
            return Util.obj("name", show.optString("name"), "year", premiered, "oneSeason", false, "titles", titles);
        }
        // A franchise show with this series as one of its seasons. Two prefixes at most: TVmaze allows 20 calls per 10 s.
        String[] words = showName.trim().split("\\s+");
        for (int n = words.length - 1; n >= Math.max(2, words.length - 2); n--) {
            String prefix = String.join(" ", java.util.Arrays.copyOf(words, n));
            JSONArray shows = new JSONArray(get("/search/shows?q=" + Util.enc(prefix)));
            for (int i = 0; i < Math.min(3, shows.length()); i++) {
                JSONObject show = shows.getJSONObject(i).getJSONObject("show");
                JSONArray seasons = new JSONArray(get("/shows/" + show.getInt("id") + "/seasons"));
                for (int k = 0; k < seasons.length(); k++) {
                    JSONObject season = seasons.getJSONObject(k);
                    int premiered = year(season.optString("premiereDate"));
                    if (!EpisodeName.norm(season.optString("name")).equals(want) || (year > 0 && premiered != year)) continue;
                    JSONObject titles = new JSONObject();
                    JSONArray eps = new JSONArray(get("/seasons/" + season.getInt("id") + "/episodes"));
                    for (int j = 0; j < eps.length(); j++) {
                        JSONObject e = eps.getJSONObject(j);
                        String t = usable(e.optString("name"));
                        if (t != null && !e.isNull("number")) Util.put(titles, "0:" + e.optInt("number"), t);
                    }
                    return Util.obj("name", season.optString("name"), "year", premiered, "oneSeason", true, "titles", titles);
                }
            }
        }
        return new JSONObject();
    }

    private static String get(String path) throws Exception {
        return Util.httpGet(API + path, 10_000);
    }

    private static int year(String date) {
        return date != null && date.length() >= 4 && date.substring(0, 4).matches("\\d{4}") ? Integer.parseInt(date.substring(0, 4)) : 0;
    }

    private static String usable(String title) {
        String t = title == null ? "" : title.trim();
        if (t.isEmpty() || t.equalsIgnoreCase("TBA") || t.equalsIgnoreCase("TBD") || t.matches("(?i)episode\\s*#?\\d+")) return null;
        return t;
    }
}
