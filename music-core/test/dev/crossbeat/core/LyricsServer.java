package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stands in for LRCLIB: has the songs that a test puts there, and answers as its documentation says. */
final class LyricsServer implements Http {
    private static final String API = "https://lrclib.net/api/";

    /** Every address in order, decoded and without the part that all have. */
    final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    /** When each one came and when it was answered, in milliseconds. */
    final List<Long> times = Collections.synchronizedList(new ArrayList<>());
    Map<String, String> headers;
    /** What comes instead of the next answers: a reply or an exception. */
    final Deque<Object> instead = new ArrayDeque<>();
    /** Runs while a request is on its way. */
    Runnable meanwhile;
    private final List<JSONObject> songs = new ArrayList<>();

    /** @param plain or null */
    LyricsServer song(String title, String artist, double seconds, String plain, String synced) {
        JSONObject o = new JSONObject();
        Json.put(o, "id", songs.size() + 1);
        Json.put(o, "trackName", title);
        Json.put(o, "artistName", artist);
        Json.put(o, "albumName", "Dawn");
        Json.put(o, "duration", seconds);
        Json.put(o, "instrumental", plain == null && synced == null);
        Json.put(o, "plainLyrics", plain);
        Json.put(o, "syncedLyrics", synced);
        songs.add(o);
        return this;
    }

    void forget() {
        songs.clear();
        requests.clear();
    }

    @Override
    public Reply send(String url, Map<String, String> headers, String form) throws MusicException {
        if (!url.startsWith(API) || form != null) throw new AssertionError(url);
        String what = URLDecoder.decode(url.substring(API.length()), StandardCharsets.UTF_8);
        requests.add(what);
        times.add(System.nanoTime() / 1_000_000);
        this.headers = headers;
        if (meanwhile != null) meanwhile.run();
        times.add(System.nanoTime() / 1_000_000);
        Object other = instead.poll();
        if (other instanceof MusicException) throw (MusicException) other;
        if (other != null) return (Reply) other;
        Map<String, String> query = new HashMap<>();
        for (String part : url.substring(url.indexOf('?') + 1).split("&"))
            query.put(part.substring(0, part.indexOf('=')), URLDecoder.decode(part.substring(part.indexOf('=') + 1), StandardCharsets.UTF_8));
        return what.startsWith("get?") ? get(query) : search(query);
    }

    private Reply get(Map<String, String> query) {
        for (JSONObject o : songs)
            if (o.optString("trackName").equalsIgnoreCase(query.get("track_name")) && o.optString("artistName").equalsIgnoreCase(query.get("artist_name"))
                    && Math.abs(((Number) o.opt("duration")).doubleValue() - Integer.parseInt(query.get("duration"))) <= 2) return new Reply(200, o.toString());
        return new Reply(404, "{\"code\":404,\"name\":\"TrackNotFound\",\"message\":\"Failed to find specified track\"}");
    }

    private Reply search(Map<String, String> query) {
        JSONArray found = new JSONArray();
        for (JSONObject o : songs) {
            String title = o.optString("trackName"), artist = o.optString("artistName");
            boolean fits = query.containsKey("q") ? hasAll(title + " " + artist, query.get("q"))
                    : hasAll(title, query.get("track_name")) && hasAll(artist, query.getOrDefault("artist_name", ""));
            if (fits && found.length() < 20) found.put(o);
        }
        return new Reply(200, found.toString());
    }

    private static boolean hasAll(String text, String words) {
        for (String w : Words.plain(words).split(" ")) if (!w.isEmpty() && !Words.contains(Words.plain(text), w)) return false;
        return true;
    }
}
