package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One song or video from any source. The fields and their JSON are the Track of the extension contract.
 *
 * <p>A track with a {@link #playableUri()} plays in the app's own media player. A YouTube track has none: it
 * only ever plays in YouTube's own visible player, or in the YouTube or YouTube Music app.
 */
public final class Track {
    public static final String LOCAL = "local";
    public static final String YOUTUBE = "youtube";
    public static final String SOUNDCLOUD = "soundcloud";

    /** What the ID of a {@link #wanted} song starts with. */
    private static final String WANTED = "song:";
    static final int MAX_ID = 512, MAX_TEXT = 500, MAX_URL = 2048;
    private static final long MAX_DURATION = 7L * 24 * 60 * 60 * 1000;
    private static final Pattern MEDIA_STORE = Pattern.compile("content://media/[^/?#]+/audio/media/(\\d{1,18})");
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Pattern ISRC = Pattern.compile("[A-Za-z]{2}[A-Za-z0-9]{3}\\d{7}");

    /** Unique within its source. A song on the device has its MediaStore ID in digits. */
    public final String id;
    /** Never null; empty when unknown. */
    public final String title, artist, album;
    /** 0 when unknown. */
    public final long durationMs;
    /** Or null. */
    public final String isrc;
    /** An https or content address of a picture, or null. */
    public final String artworkUrl;
    /** {@link #LOCAL}, {@link #YOUTUBE}, or {@link #SOUNDCLOUD}. */
    public final String source;
    /** Where the track is, as a content or https address, or null. */
    public final String uri;
    /** YouTube's 11-character video ID, or null. */
    public final String youtubeVideoId;

    /**
     * @throws IllegalArgumentException for an empty ID or an unknown source. Other values that can't be used,
     *         such as an address that is neither https nor content, become null.
     */
    public Track(String id, String title, String artist, String album, long durationMs, String isrc,
                 String artworkUrl, String source, String uri, String youtubeVideoId) {
        if (id == null || id.isEmpty() || id.length() > MAX_ID) throw new IllegalArgumentException("track id");
        if (!LOCAL.equals(source) && !YOUTUBE.equals(source) && !SOUNDCLOUD.equals(source))
            throw new IllegalArgumentException("track source");
        this.id = id;
        this.title = title == null ? "" : Json.line(title, MAX_TEXT);
        this.artist = artist == null ? "" : Json.line(artist, MAX_TEXT);
        this.album = album == null ? "" : Json.line(album, MAX_TEXT);
        this.durationMs = Math.max(0, Math.min(durationMs, MAX_DURATION));
        this.isrc = isrc != null && ISRC.matcher(isrc).matches() ? isrc : null;
        this.artworkUrl = address(artworkUrl);
        this.source = source;
        this.uri = address(uri);
        this.youtubeVideoId = isVideoId(youtubeVideoId) ? youtubeVideoId : null;
    }

    /** A song in the device's media library. */
    public static Track local(long mediaStoreId, String title, String artist, String album, long durationMs) {
        return new Track(Long.toString(mediaStoreId), title, artist, album, durationMs, null, null, LOCAL,
                "content://media/external/audio/media/" + mediaStoreId, null);
    }

    /** @throws IllegalArgumentException when it isn't a YouTube video ID. */
    public static Track youtube(String videoId, String title, String artist, long durationMs, String artworkUrl) {
        if (!isVideoId(videoId)) throw new IllegalArgumentException("video id");
        return new Track(videoId, title, artist, "", durationMs, null, artworkUrl, YOUTUBE, null, videoId);
    }

    /**
     * A song known only by its title and artist: a YouTube track without a video yet. Look the video up with
     * {@link YouTube#findTrack} when its turn comes, or open a search with {@link YouTube#musicUrl}.
     */
    public static Track wanted(String title, String artist) {
        String key = Song.key(title, artist);
        return new Track(WANTED + key.substring(0, Math.min(key.length(), MAX_ID - WANTED.length())), title, artist, "", 0, null,
                null, YOUTUBE, null, null);
    }

    /** This track with the video that was found for it. Its own title and artist stay. */
    public Track withVideo(Track video) {
        return new Track(id, title, artist, album, video.durationMs, isrc, video.artworkUrl, source, uri, video.youtubeVideoId);
    }

    /** Whether the title and the artist are a song's, and not those of a video and its channel. */
    boolean namesSong() {
        return !artist.isEmpty() && (LOCAL.equals(source) || id.startsWith(WANTED) || !album.isEmpty() || isrc != null);
    }

    /** The same track in every list: two tracks with the same key are the same song from the same place. */
    public String key() {
        if (YOUTUBE.equals(source)) return YOUTUBE + ":" + (youtubeVideoId != null ? youtubeVideoId : id);
        long mediaStoreId = mediaStoreId();
        if (mediaStoreId >= 0) return LOCAL + ":" + mediaStoreId;
        return source + ":" + (uri != null ? uri : id);
    }

    public boolean isYouTube() {
        return YOUTUBE.equals(source);
    }

    /** What a media player can open: a content or https address, or null for YouTube tracks and unknown places. */
    public String playableUri() {
        return isYouTube() ? null : uri;
    }

    /** The song's ID in the device's media library, or -1 when it isn't there. */
    public long mediaStoreId() {
        if (!LOCAL.equals(source)) return -1;
        if (uri == null) return id.matches("\\d{1,18}") ? Long.parseLong(id) : -1;
        Matcher m = MEDIA_STORE.matcher(uri);
        return m.matches() ? Long.parseLong(m.group(1)) : -1;
    }

    /** Reads a track from anywhere, or returns null when it has no usable ID or source. */
    public static Track fromJson(JSONObject o) {
        if (o == null) return null;
        Object id = o.opt("id");
        // Some providers write numeric IDs as numbers.
        String text = id instanceof String ? (String) id : id instanceof Integer || id instanceof Long ? id.toString() : null;
        Object source = o.opt("source");
        try {
            return new Track(text, Json.text(o, "title", MAX_TEXT), Json.text(o, "artist", MAX_TEXT),
                    Json.text(o, "album", MAX_TEXT), Json.number(o, "durationMs", 0, MAX_DURATION, 0),
                    Json.textOrNull(o, "isrc", 12), Json.textOrNull(o, "artworkUrl", MAX_URL + 1),
                    source instanceof String ? (String) source : null, Json.textOrNull(o, "uri", MAX_URL + 1),
                    Json.textOrNull(o, "youtubeVideoId", 12));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The usable tracks of a JSON list, at most max. */
    public static List<Track> listFromJson(JSONArray a, int max) {
        List<Track> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length() && out.size() < max; i++) {
            Track t = fromJson(a.optJSONObject(i));
            if (t != null) out.add(t);
        }
        return out;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "id", id);
        Json.put(o, "title", title);
        Json.put(o, "artist", artist);
        Json.put(o, "album", album);
        Json.put(o, "durationMs", durationMs);
        Json.put(o, "isrc", isrc);
        Json.put(o, "artworkUrl", artworkUrl);
        Json.put(o, "source", source);
        Json.put(o, "uri", uri);
        Json.put(o, "youtubeVideoId", youtubeVideoId);
        return o;
    }

    public static JSONArray toJson(List<Track> tracks) {
        JSONArray a = new JSONArray();
        for (Track t : tracks) a.put(t.toJson());
        return a;
    }

    static boolean isVideoId(String s) {
        return s != null && VIDEO_ID.matcher(s).matches();
    }

    /** An https or content address, or null. Any other scheme could reach the app's own files. */
    static String address(String s) {
        if (s == null || s.length() > MAX_URL) return null;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) <= ' ') return null;
        boolean https = s.regionMatches(true, 0, "https://", 0, 8) && s.length() > 8;
        boolean content = s.startsWith("content://") && s.length() > 10;
        return https || content ? s : null;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof Track)) return false;
        Track t = (Track) other;
        return id.equals(t.id) && title.equals(t.title) && artist.equals(t.artist) && album.equals(t.album)
                && durationMs == t.durationMs && Objects.equals(isrc, t.isrc) && Objects.equals(artworkUrl, t.artworkUrl)
                && source.equals(t.source) && Objects.equals(uri, t.uri) && Objects.equals(youtubeVideoId, t.youtubeVideoId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, source, title, artist);
    }

    @Override
    public String toString() {
        return key() + " " + artist + " - " + title;
    }
}
