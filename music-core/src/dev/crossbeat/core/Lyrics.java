package dev.crossbeat.core;

import org.json.JSONObject;

/** A track's lyrics as an extension or a file has them. {@link LyricsFinder} makes {@link SongLyrics} of them. */
public final class Lyrics {
    static final int MAX = 100_000;

    /** LRC text with a time before each line, or null. */
    public final String syncedLyrics;
    /** Or null. */
    public final String plainLyrics;

    public Lyrics(String syncedLyrics, String plainLyrics) {
        this.syncedLyrics = syncedLyrics;
        this.plainLyrics = plainLyrics;
    }

    static Lyrics fromJson(JSONObject o) {
        return new Lyrics(text(o, "syncedLyrics"), text(o, "plainLyrics"));
    }

    private static String text(JSONObject o, String key) {
        Object v = o.opt(key);
        if (!(v instanceof String) || ((String) v).trim().isEmpty()) return null;
        String s = (String) v;
        return s.length() > MAX ? s.substring(0, MAX) : s;
    }

    public boolean isEmpty() {
        return syncedLyrics == null && plainLyrics == null;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "syncedLyrics", syncedLyrics);
        Json.put(o, "plainLyrics", plainLyrics);
        return o;
    }
}
