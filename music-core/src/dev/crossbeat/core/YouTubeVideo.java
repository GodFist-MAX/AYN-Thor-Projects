package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** One result of a YouTube search. */
public final class YouTubeVideo {
    /** Its title and artist are the video's title and channel, as YouTube has them. */
    public final Track track;
    /** The channel's name. */
    public final String channel;
    /** Whether it comes from the artist: an artist, "Topic", or VEVO channel. */
    public final boolean official;
    /** False when the owner only allows it on YouTube itself: hand it to the YouTube app then. */
    public final boolean embeddable;
    /** Whether YouTube lists it as made for kids. */
    public final boolean madeForKids;

    YouTubeVideo(Track track, String channel, boolean official, boolean embeddable, boolean madeForKids) {
        this.track = track;
        this.channel = channel;
        this.official = official;
        this.embeddable = embeddable;
        this.madeForKids = madeForKids;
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

    public static JSONArray toJson(List<YouTubeVideo> videos) {
        JSONArray a = new JSONArray();
        for (YouTubeVideo v : videos) a.put(v.toJson());
        return a;
    }
}
