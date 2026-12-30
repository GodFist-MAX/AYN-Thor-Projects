package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** A playlist from YouTube or an extension. The fields and their JSON are the Playlist of the extension contract. */
public final class Playlist {
    /** Pass it back to the same source to get the tracks. */
    public final String id;
    /** Never null. */
    public final String title;
    /** -1 when unknown. */
    public final int trackCount;
    /** An https or content address of a picture, or null. */
    public final String artworkUrl;

    /** @throws IllegalArgumentException for an empty ID. */
    public Playlist(String id, String title, int trackCount, String artworkUrl) {
        if (id == null || id.isEmpty() || id.length() > Track.MAX_ID) throw new IllegalArgumentException("playlist id");
        this.id = id;
        this.title = title == null ? "" : Json.line(title, Track.MAX_TEXT);
        this.trackCount = Math.max(-1, trackCount);
        this.artworkUrl = Track.address(artworkUrl);
    }

    /** Reads a playlist from anywhere, or returns null when it has no usable ID. */
    public static Playlist fromJson(JSONObject o) {
        if (o == null) return null;
        Object id = o.opt("id");
        String text = id instanceof String ? (String) id : id instanceof Integer || id instanceof Long ? id.toString() : null;
        try {
            return new Playlist(text, Json.text(o, "title", Track.MAX_TEXT),
                    (int) Json.number(o, "trackCount", -1, 10_000_000, -1), Json.textOrNull(o, "artworkUrl", Track.MAX_URL + 1));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The usable playlists of a JSON list, at most max. */
    public static List<Playlist> listFromJson(JSONArray a, int max) {
        List<Playlist> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length() && out.size() < max; i++) {
            Playlist p = fromJson(a.optJSONObject(i));
            if (p != null) out.add(p);
        }
        return out;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "id", id);
        Json.put(o, "title", title);
        Json.put(o, "trackCount", trackCount < 0 ? null : trackCount);
        Json.put(o, "artworkUrl", artworkUrl);
        return o;
    }

    public static JSONArray toJson(List<Playlist> playlists) {
        JSONArray a = new JSONArray();
        for (Playlist p : playlists) a.put(p.toJson());
        return a;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof Playlist)) return false;
        Playlist p = (Playlist) other;
        return id.equals(p.id) && title.equals(p.title) && trackCount == p.trackCount && Objects.equals(artworkUrl, p.artworkUrl);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, title);
    }

    @Override
    public String toString() {
        return id + " " + title;
    }
}
