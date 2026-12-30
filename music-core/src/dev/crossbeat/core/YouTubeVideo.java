package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** One result of a YouTube search. */
public final class YouTubeVideo {
    /** Its title is the video's, and its artist is the channel, without the "- Topic" of a generated one. */
    public final Track track;
    /** The channel's name, as YouTube has it. */
    public final String channel;
    /** Whether it comes from the artist: an artist, "Topic", or VEVO channel. */
    public final boolean official;
    /** False when the owner only allows it on YouTube itself: hand it to the YouTube app then. */
    public final boolean embeddable;
    /** Whether YouTube lists it as made for kids. */
    public final boolean madeForKids;
    /** Whether it belongs to one of YouTube's partners. Only for finding the best video. */
    final boolean licensed;

    YouTubeVideo(Track track, String channel, boolean official, boolean embeddable, boolean madeForKids, boolean licensed) {
        this.track = track;
        this.channel = channel;
        this.official = official;
        this.embeddable = embeddable;
        this.madeForKids = madeForKids;
        this.licensed = licensed;
    }

    /** Reads what {@link #toCache()} wrote, or returns null. */
    static YouTubeVideo fromJson(JSONObject o) {
        Track t = Track.fromJson(o);
        if (t == null || t.youtubeVideoId == null) return null;
        return new YouTubeVideo(t, Json.text(o, "channel", Track.MAX_TEXT), Boolean.TRUE.equals(Json.flag(o, "official")),
                Boolean.TRUE.equals(Json.flag(o, "embeddable")), Boolean.TRUE.equals(Json.flag(o, "madeForKids")),
                Boolean.TRUE.equals(Json.flag(o, "licensed")));
    }

    /** The track's fields together with channel, official, embeddable, and madeForKids. */
    public JSONObject toJson() {
        JSONObject o = track.toJson();
        Json.put(o, "channel", channel);
        Json.put(o, "official", official);
        Json.put(o, "embeddable", embeddable);
        Json.put(o, "madeForKids", madeForKids);
        return o;
    }

    /** Everything, for {@link #fromJson}. */
    JSONObject toCache() {
        return Json.put(toJson(), "licensed", licensed);
    }

    public static JSONArray toJson(List<YouTubeVideo> videos) {
        JSONArray a = new JSONArray();
        for (YouTubeVideo v : videos) a.put(v.toJson());
        return a;
    }
}
