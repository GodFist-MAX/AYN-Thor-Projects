package dev.crossbeat.core;

import android.content.Context;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Google's YouTube Data API v3 with the user's own API key and Google account: the user's playlists and liked
 * videos, and a search for official tracks. It only reads. Playing is up to {@link YouTubePlayer} or the YouTube
 * apps, see {@link #watchUrl} and {@link #musicUrl}.
 *
 * <p>Without a key everything here throws {@link MusicException#NOT_CONFIGURED} and nothing goes over the network,
 * so an app can offer YouTube from the start and show the setup steps when {@link #status()} says so.
 *
 * <p>The key and the client are encrypted with a key from the Android Keystore, outside of backups. Search results
 * are cached for up to 30 days, because Google allows 100 searches a day. Playlists and liked videos aren't
 * stored here at all.
 *
 * <p>The methods that throw {@link MusicException} read files or the network, and so does the first
 * {@link #status()}: call them off the main thread.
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

    private static final String API = "https://youtube.googleapis.com/youtube/v3/", SETTINGS = "settings";
    private static final int PAGE = 50, RESULTS = 25, MAX_QUERY = 200, MAX_SETTINGS = 1 << 16;
    private static final Pattern API_KEY = Pattern.compile("[A-Za-z0-9_.\\-]{20,200}");
    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9_\\-]{1,200}\\.apps\\.googleusercontent\\.com");
    private static final Pattern PLAYLIST_ID = Pattern.compile("[A-Za-z0-9_\\-]{2,100}");
    private static final Pattern PAGE_TOKEN = Pattern.compile("[A-Za-z0-9_.=\\-]{1,1000}");

    private static final class Settings {
        final String apiKey, clientId;

        Settings(String apiKey, String clientId) {
            this.apiKey = apiKey;
            this.clientId = clientId;
        }
    }

    private final SecretStore secrets;
    private final Http http;
    private final SearchCache cache;
    private final String packageName, sha1;
    private final TokenSource account;
    private final Object searching = new Object();
    private Settings settings;

    /** Make one for the whole app. */
    public YouTube(Context context, TokenSource account) {
        this(new SecretStore(folder(context), new SecretStore.AndroidKeystore()), new Http.Network("Google"),
                new SearchCache(folder(context), System::currentTimeMillis), context.getPackageName(), sha1(context), account);
    }

    YouTube(SecretStore secrets, Http http, SearchCache cache, String packageName, String sha1, TokenSource account) {
        this.secrets = secrets;
        this.http = http;
        this.cache = cache;
        this.packageName = packageName;
        this.sha1 = sha1;
        this.account = account;
    }

    /** Where everything about YouTube is: in the part of the app's storage that backups leave out. */
    static File folder(Context context) {
        return new File(context.getNoBackupFilesDir(), "youtube");
    }

    private static String sha1(Context context) {
        try {
            return Signers.fingerprint(context.getPackageManager(), context.getPackageName(), "SHA-1");
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    public Status status() {
        Settings s = settings();
        String name = account.account();
        State state = s.apiKey == null ? State.NOT_CONFIGURED : name == null ? State.SIGNED_OUT
                : account.needsSignIn() ? State.SIGN_IN_AGAIN : State.READY;
        return new Status(state, s.apiKey == null ? null : s.apiKey.substring(s.apiKey.length() - 4), s.clientId, name,
                cache.used(), cache.left(), cache.resetAt(), packageName, sha1);
    }

    private synchronized Settings settings() {
        if (settings != null) return settings;
        JSONObject o = secrets.read(SETTINGS);
        Settings s = o == null ? new Settings(null, null) : new Settings(Json.textOrNull(o, "apiKey", 300), Json.textOrNull(o, "clientId", 300));
        // What's there and can't be read now may be readable the next time.
        if (o != null || !secrets.has(SETTINGS)) settings = s;
        return s;
    }

    private Settings configured() throws MusicException {
        Settings s = settings();
        if (s.apiKey == null) throw new MusicException(MusicException.NOT_CONFIGURED, "Set up YouTube first.");
        return s;
    }

    /**
     * Saves what the user typed in, encrypted.
     *
     * @param apiKey   the YouTube Data API key, or null or empty to keep the saved one
     * @param clientId the Android OAuth client ID, for the user's own reference. Null or empty for none.
     * @throws MusicException {@link MusicException#INVALID} when one of them can't be right
     */
    public void configure(String apiKey, String clientId) throws MusicException {
        String key = apiKey == null ? "" : apiKey.trim(), client = clientId == null ? "" : clientId.trim();
        if (CLIENT_ID.matcher(key).matches())
            throw invalid("That's the OAuth client ID. The API key is another value from the same page, and usually starts with AIza.");
        if (!key.isEmpty() && !API_KEY.matcher(key).matches())
            throw invalid("This doesn't look like an API key. Copy it again from the Credentials page of your Google Cloud project.");
        if (!client.isEmpty() && !CLIENT_ID.matcher(client).matches())
            throw invalid("This doesn't look like an OAuth client ID. It ends with .apps.googleusercontent.com.");
        synchronized (this) {
            String old = settings().apiKey;
            if (key.isEmpty() && settings == null)
                throw new MusicException(MusicException.STORAGE, "The saved API key can't be read right now. Try again, or enter it once more.");
            if (key.isEmpty() && old == null && client.isEmpty()) throw invalid("Enter your YouTube Data API key first.");
            Settings s = new Settings(key.isEmpty() ? old : key, client.isEmpty() ? null : client);
            secrets.write(SETTINGS, Json.put(Json.put(new JSONObject(), "apiKey", s.apiKey), "clientId", s.clientId));
            settings = s;
            if (!Objects.equals(old, s.apiKey)) cache.resetCount();
        }
    }

    /**
     * Saves the settings from a JSON file the user picked, so nobody has to type a key on the device. See
     * youtube-config.example.json in the core's folder. The client's own file from Google Cloud works too, and
     * leaves the saved key as it is.
     */
    public void configure(InputStream file) throws MusicException {
        JSONObject o;
        try {
            o = Json.parse(new String(Disk.read(file, MAX_SETTINGS), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw invalid("This file couldn't be read, or it's too large for a settings file.");
        }
        if (o == null) throw invalid("This isn't a settings file in JSON. Start from youtube-config.example.json.");
        JSONObject google = o.optJSONObject("installed");
        String key = Json.text(o, "apiKey", 300), client = google == null ? Json.text(o, "clientId", 300) : Json.text(google, "client_id", 300);
        if (key.isEmpty() && client.isEmpty()) throw invalid("This file has no API key in it. Fill in apiKey, save the file, and pick it again.");
        configure(key, client);
    }

    /**
     * Signs out, and deletes the key, the client, and every cached result.
     *
     * @throws MusicException when Google couldn't be told about the sign-out. Everything here is deleted all the same.
     */
    public void clearConfiguration() throws MusicException {
        synchronized (this) {
            secrets.delete(SETTINGS);
            settings = new Settings(null, null);
            try {
                cache.clear();
            } catch (IOException e) {
                throw new MusicException(MusicException.STORAGE, "The saved search results couldn't be deleted.", e);
            }
        }
        try {
            account.signOut();
        } finally {
            // Starting over helps, too, when the encryption key itself is broken.
            secrets.deleteKey();
        }
    }

    /**
     * Takes the app's access back at Google, and forgets the account.
     *
     * @throws MusicException when Google couldn't be told. The account is forgotten here all the same.
     */
    public void signOut() throws MusicException {
        account.signOut();
    }

    /** The user's own playlists, 50 at a time. Their IDs work with {@link #playlist}. */
    public Page playlists(String pageToken) throws MusicException {
        JSONObject o = get("playlists?part=snippet,contentDetails&mine=true&maxResults=" + PAGE + page(pageToken), true);
        List<Playlist> out = new ArrayList<>();
        for (JSONObject item : items(o)) {
            JSONObject snippet = part(item, "snippet");
            String id = Json.text(item, "id", 100);
            if (!PLAYLIST_ID.matcher(id).matches()) continue;
            out.add(new Playlist(id, Json.text(snippet, "title", Track.MAX_TEXT),
                    (int) Json.number(part(item, "contentDetails"), "itemCount", 0, 1_000_000, -1), picture(snippet)));
        }
        return new Page(out, Collections.emptyList(), nextPage(o));
    }

    /** The videos the user liked on YouTube, 50 at a time. */
    public Page liked(String pageToken) throws MusicException {
        JSONObject o = get("videos?part=snippet,contentDetails,status&myRating=like&maxResults=" + PAGE + page(pageToken), true);
        List<Track> out = new ArrayList<>();
        for (JSONObject item : items(o)) {
            YouTubeVideo v = video(item, "");
            if (v != null) out.add(v.track);
        }
        return new Page(Collections.emptyList(), out, nextPage(o));
    }

    /**
     * The videos in a playlist, 50 at a time and without those that are private or deleted. A public playlist
     * needs no account.
     */
    public Page playlist(String playlistId, String pageToken) throws MusicException {
        if (playlistId == null || !PLAYLIST_ID.matcher(playlistId).matches()) throw invalid("This isn't one of YouTube's playlists.");
        boolean asUser = account.account() != null;
        JSONObject o = get("playlistItems?part=contentDetails&playlistId=" + playlistId + "&maxResults=" + PAGE + page(pageToken), asUser);
        List<String> ids = new ArrayList<>();
        for (JSONObject item : items(o)) {
            String id = Json.text(part(item, "contentDetails"), "videoId", 20);
            if (Track.isVideoId(id)) ids.add(id);
        }
        List<Track> out = new ArrayList<>();
        for (YouTubeVideo v : details(ids, "", asUser)) out.add(v.track);
        return new Page(Collections.emptyList(), out, nextPage(o));
    }

    /**
     * Music videos for a search, in YouTube's own order. Show them as they are, marked as YouTube's, and not
     * mixed with results from elsewhere. Costs one of the day's searches unless it's cached.
     *
     * @throws MusicException {@link MusicException#SEARCH_LIMIT} when today's searches are used up
     */
    public List<YouTubeVideo> search(String query) throws MusicException {
        String q = query == null ? "" : Json.line(query, MAX_QUERY);
        if (q.isEmpty()) throw invalid("Type something to search for.");
        return find(q);
    }

    /**
     * The official video for a song: one from the artist's own, "Topic", or VEVO channel where there is one, else
     * the best match. The answer is cached, also when there is none.
     *
     * @return a track with the title and artist from here, for {@link PlayQueue#replace}, or null when nothing fits
     */
    public Track findTrack(String title, String artist) throws MusicException {
        String t = title == null ? "" : Json.line(title, Track.MAX_TEXT), a = artist == null ? "" : Json.line(artist, Track.MAX_TEXT);
        if (t.isEmpty()) throw invalid("This song has no title yet.");
        YouTubeVideo best = SongMatch.best(find(Json.line(a + " " + t, MAX_QUERY)), t, a);
        return best == null ? null : Track.wanted(t, a).withVideo(best.track);
    }

    private List<YouTubeVideo> find(String query) throws MusicException {
        configured();
        // One after another, so that a second search for the same thing finds the answer to the first.
        synchronized (searching) {
            JSONObject saved = cache.read(query);
            List<String> ids = new ArrayList<>();
            if (saved != null) {
                JSONArray videos = saved.optJSONArray("videos");
                if (videos != null) return fromCache(videos);
                // The search went through that time, and the details didn't.
                ids = Json.texts(saved.optJSONArray("ids"), RESULTS, 20);
            } else {
                JSONObject o = get("search?part=snippet&type=video&videoCategoryId=10&maxResults=" + RESULTS + "&q=" + encode(query), false);
                for (JSONObject item : items(o)) {
                    String id = Json.text(part(item, "id"), "videoId", 20);
                    if (Track.isVideoId(id) && !ids.contains(id)) ids.add(id);
                }
                save(query, Json.put(new JSONObject(), "ids", new JSONArray(ids)), false);
            }
            List<YouTubeVideo> out = details(ids, query, false);
            JSONArray videos = new JSONArray();
            for (YouTubeVideo v : out) videos.put(v.toCache());
            save(query, Json.put(new JSONObject(), "videos", videos), out.isEmpty());
            return out;
        }
    }

    private static List<YouTubeVideo> fromCache(JSONArray videos) {
        List<YouTubeVideo> out = new ArrayList<>();
        for (int i = 0; i < videos.length(); i++) {
            YouTubeVideo v = YouTubeVideo.fromJson(videos.optJSONObject(i));
            if (v != null) out.add(v);
        }
        return out;
    }

    /** Unless the user removed the settings while the search was running. */
    private synchronized void save(String query, JSONObject entry, boolean empty) {
        if (settings().apiKey != null) cache.write(query, entry, empty);
    }

    /** Titles, lengths, and what may be embedded, in the order of the IDs. Private and deleted videos are left out. */
    private List<YouTubeVideo> details(List<String> ids, String query, boolean asUser) throws MusicException {
        List<YouTubeVideo> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        Map<String, YouTubeVideo> found = new HashMap<>();
        String distinct = String.join(",", new LinkedHashSet<>(ids));
        for (JSONObject item : items(get("videos?part=snippet,contentDetails,status&id=" + distinct, asUser))) {
            YouTubeVideo v = video(item, query);
            if (v != null) found.put(v.track.id, v);
        }
        for (String id : ids) if (found.containsKey(id)) out.add(found.get(id));
        return out;
    }

    private static YouTubeVideo video(JSONObject item, String query) {
        JSONObject snippet = part(item, "snippet"), content = part(item, "contentDetails"), status = part(item, "status");
        String id = Json.text(item, "id", 20), title = Json.text(snippet, "title", Track.MAX_TEXT), channel = Json.text(snippet, "channelTitle", Track.MAX_TEXT);
        if (!Track.isVideoId(id)) return null;
        boolean licensed = Boolean.TRUE.equals(Json.flag(content, "licensedContent"));
        // Age-restricted videos only play on YouTube itself.
        boolean restricted = "ytAgeRestricted".equals(Json.textOrNull(part(content, "contentRating"), "ytRating", 40));
        return new YouTubeVideo(Track.youtube(id, title, SongMatch.artist(channel), milliseconds(Json.textOrNull(content, "duration", 40)), picture(snippet)),
                channel, SongMatch.official(channel, title, query, licensed), !restricted && !Boolean.FALSE.equals(Json.flag(status, "embeddable")),
                Boolean.TRUE.equals(Json.flag(status, "madeForKids")), licensed);
    }

    /** From a duration such as PT3M20S. A live stream has none. */
    private static long milliseconds(String duration) {
        try {
            return duration == null ? 0 : Duration.parse(duration).toMillis();
        } catch (DateTimeException | ArithmeticException e) {
            return 0;
        }
    }

    private static String picture(JSONObject snippet) {
        JSONObject sizes = part(snippet, "thumbnails");
        for (String size : new String[]{"high", "medium", "default"}) {
            String url = Json.textOrNull(part(sizes, size), "url", Track.MAX_URL + 1);
            if (url != null) return url;
        }
        return null;
    }

    private static List<JSONObject> items(JSONObject o) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = o.optJSONArray("items");
        for (int i = 0; a != null && i < a.length() && i < PAGE; i++) if (a.optJSONObject(i) != null) out.add(a.optJSONObject(i));
        return out;
    }

    /** An object in an object. An empty one when it's missing. */
    private static JSONObject part(JSONObject o, String key) {
        JSONObject inner = o.optJSONObject(key);
        return inner == null ? new JSONObject() : inner;
    }

    private static String page(String token) throws MusicException {
        if (token == null || token.isEmpty()) return "";
        if (!PAGE_TOKEN.matcher(token).matches()) throw invalid("This list changed in the meantime. Load it again.");
        return "&pageToken=" + encode(token);
    }

    private static String nextPage(JSONObject o) {
        String token = Json.textOrNull(o, "nextPageToken", 1000);
        return token != null && PAGE_TOKEN.matcher(token).matches() ? token : null;
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static MusicException invalid(String message) {
        return new MusicException(MusicException.INVALID, message);
    }

    /** @param asUser whether it's about the user's own things, which takes a token on top of the key */
    private JSONObject get(String what, boolean asUser) throws MusicException {
        String key = configured().apiKey, token = asUser ? account.token() : null;
        Http.Reply r = send(what, key, token);
        JSONObject body = Json.parse(r.body);
        if (r.status == 401 && asUser && !reasons(body).contains("youtubeSignupRequired")) {
            // A token only lasts for an hour, and the user can take the access back at any time.
            account.drop(token);
            token = account.token();
            r = send(what, key, token);
            body = Json.parse(r.body);
        }
        if (r.status == 200 && body != null) return body;
        MusicException e = problem(r.status, body, asUser, what.startsWith("search?"));
        if (asUser && e.code.equals(MusicException.SIGNED_OUT)) account.drop(token);
        throw e;
    }

    private Http.Reply send(String what, String key, String token) throws MusicException {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        // Not in the address, where a key could end up in logs.
        headers.put("X-Goog-Api-Key", key);
        // A key that's restricted to this app only works with these two.
        headers.put("X-Android-Package", packageName);
        headers.put("X-Android-Cert", sha1.split(",")[0].replace(":", ""));
        if (token != null) headers.put("Authorization", "Bearer " + token);
        boolean search = what.startsWith("search?");
        if (search) {
            if (cache.left() == 0) throw searchLimit();
            cache.count(1);
        }
        try {
            return http.send(API + what, headers, null);
        } catch (MusicException e) {
            if (search && e.code.equals(MusicException.OFFLINE)) cache.count(-1);
            throw e;
        }
    }

    private static MusicException searchLimit() {
        return new MusicException(MusicException.SEARCH_LIMIT, "Today's YouTube searches are used up. They start over at midnight Pacific Time.");
    }

    /** What Google's error means for the user. Google's own text isn't passed on: it's for developers. */
    private MusicException problem(int status, JSONObject body, boolean asUser, boolean search) {
        Set<String> why = reasons(body);
        String text = body == null ? "" : body.toString().toLowerCase(Locale.ROOT);
        boolean tooMany = status == 429 || any(why, "rateLimitExceeded", "userRateLimitExceeded", "userRequestsExceedRateLimit", "RATE_LIMIT_EXCEEDED");
        if (any(why, "quotaExceeded", "dailyLimitExceeded", "dailyLimitExceededUnreg") || tooMany && (text.contains("per day") || text.contains("perday"))) {
            if (!search) return new MusicException(MusicException.QUOTA, "Today's YouTube quota is used up. It starts over at midnight Pacific Time.");
            cache.usedUp();
            return searchLimit();
        }
        if (tooMany) return refused("YouTube got too many requests at once. Try again in a moment.");
        if (any(why, "API_KEY_INVALID", "keyInvalid", "keyExpired") || text.contains("api key not valid") || text.contains("api key expired"))
            return refused("Google doesn't accept the API key. Check it, or create a new one in your Google Cloud project.");
        if (any(why, "SERVICE_DISABLED", "accessNotConfigured"))
            return refused("The YouTube Data API v3 is off in your Google Cloud project. Turn it on, wait a few minutes, and try again.");
        boolean blocked = any(why, "ipRefererBlocked");
        for (String w : why) blocked |= w.startsWith("API_KEY_") && w.endsWith("_BLOCKED");
        if (blocked) return refused("The API key's restrictions shut this app out. Allow the YouTube Data API v3 and the Android app " + packageName
                + " with the SHA-1 " + sha1 + ".");
        if (text.contains("different project")) return refused("The API key and the OAuth client are from two Google Cloud projects. Create both in the same one.");
        if (any(why, "youtubeSignupRequired")) return refused("This Google account has no YouTube channel, so there are no playlists or likes to read.");
        if (any(why, "authenticatedUserAccountClosed", "authenticatedUserAccountSuspended", "unsupportedSupervisedAccount"))
            return refused("YouTube doesn't let this Google account use it here. Sign in with another one.");
        if (asUser && (status == 401 || any(why, "insufficientPermissions", "ACCESS_TOKEN_SCOPE_INSUFFICIENT")))
            return new MusicException(MusicException.SIGNED_OUT, "Google doesn't accept the sign-in any more. Sign in again.");
        if (status == 404 || any(why, "playlistNotFound", "playlistItemsNotAccessible", "playlistForbidden"))
            return invalid("This playlist is gone, or it's private.");
        if (any(why, "invalidPageToken")) return invalid("This list changed in the meantime. Load it again.");
        if (status >= 500) return new MusicException(MusicException.OFFLINE, "YouTube doesn't answer right now. Try again later.");
        if (status == 200) return new MusicException(MusicException.BAD_RESPONSE, "YouTube's answer couldn't be read. Try again later.");
        String reason = why.isEmpty() ? "" : why.iterator().next();
        return refused("YouTube refused this" + (reason.matches("[A-Za-z_]{3,60}") ? " with the reason " + reason : "") + ". Check the setup, or try again later.");
    }

    private static MusicException refused(String message) {
        return new MusicException(MusicException.REFUSED, message);
    }

    private static boolean any(Set<String> reasons, String... these) {
        for (String s : these) if (reasons.contains(s)) return true;
        return false;
    }

    /** The short reasons in an error, which Google's interfaces give in two places. */
    private static Set<String> reasons(JSONObject body) {
        Set<String> out = new LinkedHashSet<>();
        JSONObject error = body == null ? new JSONObject() : part(body, "error");
        for (String list : new String[]{"errors", "details"}) {
            JSONArray a = error.optJSONArray(list);
            for (int i = 0; a != null && i < a.length() && i < 20; i++) {
                String reason = a.optJSONObject(i) == null ? null : Json.textOrNull(a.optJSONObject(i), "reason", 100);
                if (reason != null) out.add(reason);
            }
        }
        return out;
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
