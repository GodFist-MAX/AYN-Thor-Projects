package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** A song that has lyrics, as {@link LyricsFinder#search} finds it. The user picks one when the wrong lyrics are shown. */
public final class LyricsMatch {
    /** Never null. */
    public final String id;
    /** Never null; empty when unknown. */
    public final String title, artist, album;
    /** 0 when unknown. */
    public final long durationMs;
    /** Whether its lines have times. */
    public final boolean synced;
    /** Whether it's marked as a song without lyrics. */
    public final boolean instrumental;
    /** Where it was found, such as LRCLIB. */
    public final String sourceName;
    /** The text itself. Empty for an instrumental. */
    public final Lyrics lyrics;

    LyricsMatch(String id, String title, String artist, String album, long durationMs, boolean instrumental,
                String sourceName, Lyrics lyrics) {
        this.id = id;
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.durationMs = durationMs;
        this.synced = Lrc.isSynced(lyrics.syncedLyrics);
        this.instrumental = instrumental;
        this.sourceName = sourceName;
        this.lyrics = lyrics;
    }

    /** The same words as plain lyrics, for another recording of the song. */
    LyricsMatch withoutTimes() {
        String text = lyrics.plainLyrics != null ? lyrics.plainLyrics : Lrc.withoutTimes(lyrics.syncedLyrics);
        return new LyricsMatch(id, title, artist, album, durationMs, instrumental, sourceName, new Lyrics(null, text));
    }

    /** Reads what {@link #toJson} wrote, for a page that sends back the one that was picked. Null when it isn't usable. */
    public static LyricsMatch fromJson(JSONObject o) {
        if (o == null) return null;
        String id = Json.textOrNull(o, "id", 50), source = Json.textOrNull(o, "sourceName", 100);
        JSONObject text = o.optJSONObject("lyrics");
        boolean instrumental = Boolean.TRUE.equals(Json.flag(o, "instrumental"));
        Lyrics lyrics = text == null || instrumental ? new Lyrics(null, null) : Lyrics.fromJson(text);
        if (id == null || source == null || lyrics.isEmpty() && !instrumental) return null;
        return new LyricsMatch(id, Json.text(o, "title", Track.MAX_TEXT), Json.text(o, "artist", Track.MAX_TEXT),
                Json.text(o, "album", Track.MAX_TEXT), Json.number(o, "durationMs", 0, Integer.MAX_VALUE, 0), instrumental, source, lyrics);
    }

    /** The same fields, with the lyrics as {@code {"syncedLyrics":…,"plainLyrics":…}}. */
    public JSONObject toJson() {
        return Json.put(withoutLyrics(), "lyrics", lyrics.toJson());
    }

    JSONObject withoutLyrics() {
        JSONObject o = new JSONObject();
        Json.put(o, "id", id);
        Json.put(o, "title", title);
        Json.put(o, "artist", artist);
        Json.put(o, "album", album);
        Json.put(o, "durationMs", durationMs);
        Json.put(o, "synced", synced);
        Json.put(o, "instrumental", instrumental);
        Json.put(o, "sourceName", sourceName);
        return o;
    }

    public static JSONArray toJson(List<LyricsMatch> matches) {
        JSONArray a = new JSONArray();
        for (LyricsMatch m : matches) a.put(m.toJson());
        return a;
    }
}
