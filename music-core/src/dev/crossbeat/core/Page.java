package dev.crossbeat.core;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One page of playlists or tracks from YouTube or an extension. */
public final class Page {
    private static final int MAX_PAGES = 200;

    /** Never null. */
    public final List<Playlist> playlists;
    /** Never null. */
    public final List<Track> tracks;
    /** Pass it to the same call to get the next page. Null on the last page. */
    public final String nextPageToken;

    public Page(List<Playlist> playlists, List<Track> tracks, String nextPageToken) {
        this.playlists = Collections.unmodifiableList(new ArrayList<>(playlists));
        this.tracks = Collections.unmodifiableList(new ArrayList<>(tracks));
        this.nextPageToken = nextPageToken == null || nextPageToken.isEmpty() ? null : nextPageToken;
    }

    /** Loads one page, such as {@code token -> youtube.playlist(id, token)}. */
    public interface Loader {
        /** @param pageToken null for the first page */
        Page load(String pageToken) throws MusicException;
    }

    /**
     * Loads page after page into one. It stops at maxItems, and when a source repeats a page token, so a faulty
     * one can't keep it going. The result's nextPageToken is set when there was more.
     */
    public static Page all(Loader loader, int maxItems) throws MusicException {
        List<Playlist> playlists = new ArrayList<>();
        List<Track> tracks = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String token = null;
        for (int i = 0; i < MAX_PAGES; i++) {
            Page p = loader.load(token);
            for (Playlist x : p.playlists) if (playlists.size() + tracks.size() < maxItems) playlists.add(x);
            for (Track x : p.tracks) if (playlists.size() + tracks.size() < maxItems) tracks.add(x);
            token = p.nextPageToken;
            if (token == null || !seen.add(token)) return new Page(playlists, tracks, null);
            if (playlists.size() + tracks.size() >= maxItems) break;
        }
        return new Page(playlists, tracks, token);
    }

    /** {@code {"playlists":[…],"tracks":[…],"nextPageToken":…}}, as in the extension contract. */
    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "playlists", Playlist.toJson(playlists));
        Json.put(o, "tracks", Track.toJson(tracks));
        Json.put(o, "nextPageToken", nextPageToken);
        return o;
    }
}
