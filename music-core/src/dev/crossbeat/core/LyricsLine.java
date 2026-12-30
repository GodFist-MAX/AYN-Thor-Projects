package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** One line of a song's lyrics. */
public final class LyricsLine {
    /**
     * When it begins, in milliseconds from the start of the song, or -1 in plain lyrics. The song's own timing shift
     * isn't in it, see {@link SongLyrics#startOf}.
     */
    public final long startMs;
    /** Never null. Empty for a break: nobody sings for a while, or a verse of plain lyrics ends. */
    public final String text;

    public LyricsLine(long startMs, String text) {
        this.startMs = Math.max(-1, startMs);
        this.text = text == null ? "" : text;
    }

    public JSONObject toJson() {
        return Json.put(Json.put(new JSONObject(), "startMs", startMs), "text", text);
    }

    static JSONArray toJson(List<LyricsLine> lines) {
        JSONArray a = new JSONArray();
        for (LyricsLine l : lines) a.put(l.toJson());
        return a;
    }
}
