package dev.crossbeat.core;

import android.content.Context;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Google's YouTube Data API v3 with the user's own API key and Google account: the user's playlists and liked
 * videos, and a search for official tracks. It only reads. Playing is up to {@link YouTubePlayer} or the YouTube
 * apps, see {@link #watchUrl} and {@link #musicUrl}.
 *
 * <p>Without a key everything here throws {@link MusicException#NOT_CONFIGURED} and nothing goes over the network,
 * so an app can offer YouTube from the start and show the setup steps when {@link #status()} says so.
 *
 * <p>The key and the client are encrypted with a key from the Android Keystore, outside of backups. Search results
 * are cached for up to 30 days, because Google allows 100 searches a day. Playlists and liked videos stay in
 * memory only.
 *
 * <p>The methods that throw {@link MusicException} read files or the network: call them off the main thread.
 */
public final class YouTube {
    /** Show these three wherever the app offers YouTube: Google's terms for the API ask for it. */
    public static final String TERMS_URL = "https://www.youtube.com/t/terms";
    public static final String PRIVACY_URL = "https://policies.google.com/privacy";
    /** Where the user can take the app's access back. */
    public static final String PERMISSIONS_URL = "https://security.google.com/settings/security/permissions";

    /** Package names for {@code Intent.setPackage}. */
    public static final String YOUTUBE_APP = "com.google.android.youtube";
    public static final String YOUTUBE_MUSIC_APP = "com.google.android.apps.youtube.music";

    public enum State {
        /** No API key yet. */
        NOT_CONFIGURED,
        /** Search works. Playlists and liked videos need a Google account. */
        SIGNED_OUT,
        /** Google no longer accepts the sign-in. Search still works. */
        SIGN_IN_AGAIN,
        READY
    }

    /** What the settings screen shows. The API key itself isn't in it. */
    public static final class Status {
        public final State state;
        /** The last four characters of the saved API key, or null. */
        public final String keyHint;
        /** The Android OAuth client the user noted down, or null. Google doesn't need it from the app. */
        public final String clientId;
        /** The signed-in Google account, or null. */
        public final String account;
        /** Searches today, and how many are left of Google's daily 100. Cached results don't count. */
        public final int searchesUsed, searchesLeft;
        /** When the count starts over, in milliseconds since 1970: midnight Pacific Time. */
        public final long searchesResetAt;
        /** What the Android OAuth client has to be registered with: this app's package name and signing SHA-1. */
        public final String packageName, sha1;

        Status(State state, String keyHint, String clientId, String account, int searchesUsed, int searchesLeft,
               long searchesResetAt, String packageName, String sha1) {
            this.state = state;
            this.keyHint = keyHint;
            this.clientId = clientId;
            this.account = account;
            this.searchesUsed = searchesUsed;
            this.searchesLeft = searchesLeft;
            this.searchesResetAt = searchesResetAt;
            this.packageName = packageName;
            this.sha1 = sha1;
        }

        /** The same fields, with the state as not_configured, signed_out, sign_in_again, or ready. */
        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            Json.put(o, "state", state.name().toLowerCase(Locale.ROOT));
            Json.put(o, "keyHint", keyHint);
            Json.put(o, "clientId", clientId);
            Json.put(o, "account", account);
            Json.put(o, "searchesUsed", searchesUsed);
            Json.put(o, "searchesLeft", searchesLeft);
            Json.put(o, "searchesResetAt", searchesResetAt);
            Json.put(o, "packageName", packageName);
            Json.put(o, "sha1", sha1);
            return o;
        }
    }

    private final Context context;
    private final TokenSource account;

    /** Make one for the whole app. */
    public YouTube(Context context, TokenSource account) {
        this.context = context.getApplicationContext();
        this.account = account;
    }

    public Status status() {
        return new Status(State.NOT_CONFIGURED, null, null, null, 0, 100, 0, context.getPackageName(), "");
    }

    /**
     * Saves what the user typed in, encrypted.
     *
     * @param apiKey   the YouTube Data API key, or null to keep the saved one
     * @param clientId the Android OAuth client ID, for the user's own reference. Null or empty for none.
     * @throws MusicException {@link MusicException#INVALID} when one of them can't be right
     */
    public void configure(String apiKey, String clientId) throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /**
     * Saves the settings from a JSON file the user picked, so nobody has to type a key on the device. See
     * youtube-config.example.json in the core's folder.
     */
    public void configure(InputStream file) throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /** Signs out, and deletes the key, the client, and every cached result. */
    public void clearConfiguration() throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /** Takes the app's access back at Google, and forgets the account and everything that was read with it. */
    public void signOut() throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /** The user's own playlists, 50 at a time. Their IDs work with {@link #playlist}. */
    public Page playlists(String pageToken) throws MusicException {
        throw new MusicException(MusicException.NOT_CONFIGURED, "Set up YouTube first.");
    }

    /** The videos the user liked on YouTube, 50 at a time. */
    public Page liked(String pageToken) throws MusicException {
        throw new MusicException(MusicException.NOT_CONFIGURED, "Set up YouTube first.");
    }

    /** The videos in a playlist, 50 at a time. */
    public Page playlist(String playlistId, String pageToken) throws MusicException {
        throw new MusicException(MusicException.NOT_CONFIGURED, "Set up YouTube first.");
    }

    /**
     * Music videos for a search, in YouTube's own order. Show them as they are, marked as YouTube's, and not
     * mixed with results from elsewhere. Costs one of the day's searches unless it's cached.
     *
     * @throws MusicException {@link MusicException#SEARCH_LIMIT} when today's searches are used up
     */
    public List<YouTubeVideo> search(String query) throws MusicException {
        throw new MusicException(MusicException.NOT_CONFIGURED, "Set up YouTube first.");
    }

    /**
     * The official video for a song: one from the artist's own, "Topic", or VEVO channel where there is one, else
     * the best match. The answer is cached, also when there is none.
     *
     * @return a track with the title and artist from here, for {@link PlayQueue#replace}, or null when nothing fits
     */
    public Track findTrack(String title, String artist) throws MusicException {
        throw new MusicException(MusicException.NOT_CONFIGURED, "Set up YouTube first.");
    }

    /** The address that opens a track in the YouTube app or a browser: its video, or a search for its song. */
    public static String watchUrl(Track track) {
        return track.youtubeVideoId != null ? "https://www.youtube.com/watch?v=" + track.youtubeVideoId
                : "https://www.youtube.com/results?search_query=" + query(track);
    }

    /** The address that opens a track in YouTube Music: its video, or a search for its song. Needs no setup. */
    public static String musicUrl(Track track) {
        return track.youtubeVideoId != null ? "https://music.youtube.com/watch?v=" + track.youtubeVideoId
                : "https://music.youtube.com/search?q=" + query(track);
    }

    private static String query(Track track) {
        return URLEncoder.encode((track.artist + " " + track.title).trim(), StandardCharsets.UTF_8);
    }
}
