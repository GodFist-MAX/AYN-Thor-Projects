package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;

/** What an extension found out about a video. */
public final class Identification {
    static final int MAX_CAPTION = 4000, MAX_HASHTAGS = 60, MAX_HASHTAG = 100;

    /** The song's title and artist. Never null; empty when unknown. */
    public final String title, artist;
    /** Never null; empty when unknown. */
    public final String caption;
    /** Without the #. Never null. */
    public final List<String> hashtags;
    /** Whether the video was made with AI, or null when the extension doesn't say. */
    public final Boolean isAi;

    public Identification(String title, String artist, String caption, List<String> hashtags, Boolean isAi) {
        this.title = title == null ? "" : Json.line(title, Track.MAX_TEXT);
        this.artist = artist == null ? "" : Json.line(artist, Track.MAX_TEXT);
        this.caption = caption == null ? "" : Json.line(caption, MAX_CAPTION);
        this.hashtags = hashtags == null ? Collections.emptyList()
                : Collections.unmodifiableList(Json.texts(new JSONArray(hashtags), MAX_HASHTAGS, MAX_HASHTAG));
        this.isAi = isAi;
    }

    static Identification fromJson(JSONObject o) {
        return new Identification(Json.text(o, "title", Track.MAX_TEXT), Json.text(o, "artist", Track.MAX_TEXT),
                Json.text(o, "caption", MAX_CAPTION), Json.texts(o.optJSONArray("hashtags"), MAX_HASHTAGS, MAX_HASHTAG),
                Json.flag(o, "isAi"));
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "title", title);
        Json.put(o, "artist", artist);
        Json.put(o, "caption", caption);
        Json.put(o, "hashtags", new JSONArray(hashtags));
        Json.put(o, "isAi", isAi);
        return o;
    }
}
