package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStoreException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** The user's own YouTube setup: what's saved and how, what's asked of Google, and what every error turns into. */
final class YouTubeTest extends Test {
    private static final String KEY = "made-up-key-for-tests-0001", CLIENT = "1234-abc.apps.googleusercontent.com";
    private static final String NAME = "someone@example.com", TOKEN = "made-up-token";
    private static final String A = "aaaaaaaaaaa", B = "bbbbbbbbbbb", C = "ccccccccccc", D = "ddddddddddd";
    private static final long HOUR = 3_600_000, DAY = 24 * HOUR;

    /** Stands in for the Android Keystore of one device. */
    private static final class Keys implements SecretStore.Keys {
        private SecretKey key;
        /** As when the Keystore is busy, or the key in it broken. */
        private boolean fails;

        @Override
        public SecretKey get(boolean create) throws KeyStoreException {
            if (fails) throw new KeyStoreException("made up");
            if (key == null && create) key = new SecretKeySpec(Signers.digest("SHA-256", utf8("key " + System.nanoTime())), "AES");
            return key;
        }

        @Override
        public void delete() {
            key = null;
            fails = false;
        }
    }

    private final Google google = new Google();
    /** 12:00 in California. */
    private final AtomicLong clock = new AtomicLong(Instant.parse("2026-03-10T19:00:00Z").toEpochMilli());
    private Keys keys = new Keys();
    private Device.App app;
    private GoogleAccount account;
    private YouTube youtube;

    /** As when the app starts. */
    private void start() {
        app = new Device(dir).install("dev.example.player", "Player", "certificate");
        app.accounts = google;
        SecretStore secrets = new SecretStore(YouTube.folder(app), keys);
        account = new GoogleAccount(app, secrets, google);
        youtube = new YouTube(secrets, google, new SearchCache(YouTube.folder(app), clock::get), app.getPackageName(), "AB:CD:01", account);
    }

    private void configured() throws Exception {
        start();
        youtube.configure(KEY, CLIENT);
    }

    private void signedIn() throws Exception {
        configured();
        google.token = google.next = TOKEN;
        MusicException[] error = new MusicException[1];
        account.signIn(app, GoogleAccount.chooser().putExtra("authAccount", NAME), e -> error[0] = e);
        eq(null, error[0]);
        google.tokensAsked.clear();
    }

    private static JSONObject o() {
        return new JSONObject();
    }

    private static String reply(JSONObject... items) {
        return Json.put(o(), "items", new JSONArray(Arrays.asList(items))).toString();
    }

    private static JSONObject result(String videoId) {
        return Json.put(o(), "id", Json.put(o(), "videoId", videoId));
    }

    private static JSONObject video(String id, String title, String channel) {
        JSONObject snippet = Json.put(Json.put(o(), "title", title), "channelTitle", channel);
        Json.put(snippet, "thumbnails", Json.put(o(), "high", Json.put(o(), "url", "https://i.example.com/" + id + ".jpg")));
        JSONObject content = Json.put(Json.put(o(), "duration", "PT3M20S"), "licensedContent", true);
        JSONObject status = Json.put(Json.put(o(), "embeddable", true), "madeForKids", false);
        return Json.put(Json.put(Json.put(Json.put(o(), "id", id), "snippet", snippet), "contentDetails", content), "status", status);
    }

    private static String error(int status, String reason, String message) {
        JSONArray errors = new JSONArray().put(Json.put(Json.put(o(), "message", message), "reason", reason));
        return Json.put(o(), "error", Json.put(Json.put(Json.put(o(), "code", status), "message", message), "errors", errors)).toString();
    }

    /** Google's newer form of the same. */
    private static String detailed(int status, String reason, String message) {
        JSONArray details = new JSONArray().put(Json.put(Json.put(o(), "@type", "type.googleapis.com/google.rpc.ErrorInfo"), "reason", reason));
        return Json.put(o(), "error", Json.put(Json.put(Json.put(o(), "code", status), "message", message), "details", details)).toString();
    }

    // Setup

    void withoutAKeyNothingGoesOverTheNetwork() throws Exception {
        start();
        YouTube.Status s = youtube.status();
        eq(YouTube.State.NOT_CONFIGURED, s.state);
        eq("not_configured", s.toJson().getString("state"));
        eq(null, s.keyHint);
        eq(null, s.clientId);
        eq(null, s.account);
        eq(100, s.searchesLeft);
        eq("dev.example.player", s.packageName);
        eq("AB:CD:01", s.sha1);
        for (Action a : new Action[]{() -> youtube.search("song"), () -> youtube.findTrack("Song", "Artist"), () -> youtube.playlists(null),
                () -> youtube.liked(null), () -> youtube.playlist("PLmadeup", null)}) fails(MusicException.NOT_CONFIGURED, a);
        eq(0, google.requests.size());
        eq(0, google.tokensAsked.size());
        no(YouTube.folder(app).exists());

        // These need no setup.
        Track song = Track.wanted("First & Light", "The Samples");
        eq("https://music.youtube.com/search?q=The+Samples+First+%26+Light", YouTube.musicUrl(song));
        eq("https://www.youtube.com/results?search_query=The+Samples+First+%26+Light", YouTube.watchUrl(song));
        Track video = Track.youtube(A, "First Light", "The Samples", 0, null);
        eq("https://music.youtube.com/watch?v=" + A, YouTube.musicUrl(video));
        eq("https://www.youtube.com/watch?v=" + A, YouTube.watchUrl(video));
    }

    void theSetupIsCheckedAndSaved() throws Exception {
        start();
        for (String bad : new String[]{"short", "has spaces in the middle", CLIENT, "x".repeat(201), "made-up-key-with-\u00fc-in-it"})
            no(fails(MusicException.INVALID, () -> youtube.configure(bad, null)).getMessage().contains(bad));
        fails(MusicException.INVALID, () -> youtube.configure(KEY, "1234-abc"));
        fails(MusicException.INVALID, () -> youtube.configure("", " "));
        fails(MusicException.INVALID, () -> youtube.configure(null, null));
        eq(YouTube.State.NOT_CONFIGURED, youtube.status().state);

        youtube.configure(" " + KEY + "\n", CLIENT + " ");
        for (int i = 0; i < 2; i++) {
            YouTube.Status s = youtube.status();
            eq(YouTube.State.SIGNED_OUT, s.state);
            eq("0001", s.keyHint);
            eq(CLIENT, s.clientId);
            no(s.toJson().toString().contains(KEY));
            start();
        }

        // An empty field keeps the key, because the app can't show it.
        youtube.configure("", null);
        eq("0001", youtube.status().keyHint);
        eq(null, youtube.status().clientId);
        youtube.configure(null, CLIENT);
        eq("0001", youtube.status().keyHint);
        youtube.configure("another-key-for-tests-0002", CLIENT);
        eq("0002", youtube.status().keyHint);
    }

    void aSettingsFileWorksToo() throws Exception {
        start();
        // The example in the repository is empty, and says so.
        try (FileInputStream example = new FileInputStream(new File(core, "youtube-config.example.json"))) {
            yes(fails(MusicException.INVALID, () -> youtube.configure(example)).getMessage().contains("apiKey"));
        }
        for (String bad : new String[]{"", "{", "[]", "{\"apiKey\":7}", "{\"apiKey\":\"short\"}", " ".repeat(70_000) + "{}"})
            fails(MusicException.INVALID, () -> youtube.configure(file(bad)));
        eq(YouTube.State.NOT_CONFIGURED, youtube.status().state);
        youtube.configure(file("{\"apiKey\":\"" + KEY + "\",\"clientId\":\"\"}"));
        eq("0001", youtube.status().keyHint);
        // What Google Cloud offers for download has only the client in it.
        youtube.configure(file("{\"installed\":{\"client_id\":\"" + CLIENT + "\",\"project_id\":\"made-up\"}}"));
        eq("0001", youtube.status().keyHint);
        eq(CLIENT, youtube.status().clientId);
    }

    private static ByteArrayInputStream file(String text) {
        return new ByteArrayInputStream(utf8(text));
    }

    void whatIsSavedIsEncrypted() throws Exception {
        signedIn();
        google.on("search", 200, reply(result(A))).on("videos", 200, reply(video(A, "First Light", "The Samples - Topic")));
        youtube.search("First Light");
        File folder = YouTube.folder(app), settings = new File(folder, "settings.enc"), signIn = new File(folder, "account.enc");
        yes(settings.isFile() && signIn.isFile());
        for (File f : files(dir)) {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
            for (String secret : new String[]{KEY, CLIENT, "0001", NAME, TOKEN, "apiKey"}) no(text.contains(secret));
        }
        byte[] first = Files.readAllBytes(settings.toPath()), other = Files.readAllBytes(signIn.toPath());
        youtube.configure(KEY, CLIENT);
        no(Arrays.equals(first, Files.readAllBytes(settings.toPath())));
        start();
        eq(YouTube.State.READY, youtube.status().state);

        // A changed file, one in the place of another, and one from another device are as good as none.
        byte[] changed = first.clone();
        changed[changed.length - 1] ^= 1;
        for (byte[] bad : new byte[][]{changed, other, Arrays.copyOf(first, 20), new byte[0], utf8("{\"apiKey\":\"" + KEY + "\"}")}) {
            Files.write(settings.toPath(), bad);
            start();
            eq(YouTube.State.NOT_CONFIGURED, youtube.status().state);
        }
        Files.write(settings.toPath(), first);
        start();
        eq(YouTube.State.READY, youtube.status().state);
        keys = new Keys();
        start();
        eq(YouTube.State.NOT_CONFIGURED, youtube.status().state);
        eq(null, youtube.status().account);
        youtube.configure(KEY, CLIENT);
        eq(YouTube.State.SIGNED_OUT, youtube.status().state);
    }

    void aKeystoreThatFailsForAMomentLosesNothing() throws Exception {
        signedIn();
        start();
        keys.fails = true;
        for (int i = 0; i < 2; i++) {
            eq(YouTube.State.NOT_CONFIGURED, youtube.status().state);
            eq(null, youtube.status().account);
            // Without the saved key it can't tell which one to keep.
            fails(MusicException.STORAGE, () -> youtube.configure("", null));
            fails(MusicException.STORAGE, () -> youtube.configure(KEY, null));
        }
        keys.fails = false;
        eq(YouTube.State.READY, youtube.status().state);
        eq(NAME, youtube.status().account);
        eq(CLIENT, youtube.status().clientId);

        // When it's broken for good, removing the setup makes room for a new key.
        start();
        keys.fails = true;
        youtube.clearConfiguration();
        youtube.configure(KEY, CLIENT);
        eq(YouTube.State.SIGNED_OUT, youtube.status().state);
        start();
        eq("0001", youtube.status().keyHint);
    }

    private static List<File> files(File folder) {
        List<File> out = new ArrayList<>();
        for (File f : folder.listFiles()) {
            if (f.isDirectory()) out.addAll(files(f));
            else out.add(f);
        }
        return out;
    }

    void removingTheSetupDeletesEverything() throws Exception {
        signedIn();
        google.on("search", 200, reply(result(A))).on("videos", 200, reply(video(A, "First Light", "The Samples - Topic"))).on(GoogleAccount.REVOKE, 200, "{}");
        youtube.search("First Light");
        youtube.clearConfiguration();
        eq(Collections.emptyList(), files(dir));
        eq(null, keys.key);
        eq(YouTube.State.NOT_CONFIGURED, youtube.status().state);
        eq(null, youtube.status().account);
        eq("token=" + TOKEN, google.form);
        youtube.clearConfiguration();

        // Also when Google can't be told, and while a search is still running.
        signedIn();
        google.forget();
        google.on("search", 200, reply(result(A))).on("videos", 200, reply(video(A, "First Light", "The Samples - Topic"))).fails(GoogleAccount.REVOKE, MusicException.OFFLINE);
        google.meanwhile = () -> {
            google.meanwhile = null;
            try {
                fails(MusicException.OFFLINE, () -> youtube.clearConfiguration());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        fails(MusicException.NOT_CONFIGURED, () -> youtube.search("First Light"));
        eq(YouTube.State.NOT_CONFIGURED, youtube.status().state);
        for (File f : files(dir)) eq("count.json", f.getName());
    }

    // Requests

    void theKeyIsOnlyInAHeader() throws Exception {
        signedIn();
        google.on("search", 200, reply()).on("playlists", 200, reply());
        youtube.search("First Light");
        eq(KEY, google.headers.get("X-Goog-Api-Key"));
        eq("dev.example.player", google.headers.get("X-Android-Package"));
        eq("ABCD01", google.headers.get("X-Android-Cert"));
        // A search isn't about the user, so Google doesn't learn whose it is.
        no(google.headers.containsKey("Authorization"));
        youtube.playlists(null);
        eq(KEY, google.headers.get("X-Goog-Api-Key"));
        eq("Bearer " + TOKEN, google.headers.get("Authorization"));
        eq(null, google.form);
        for (String r : google.requests) no(r.startsWith("http") || r.contains(KEY) || r.contains(TOKEN));
    }

    void playlistsArePaged() throws Exception {
        signedIn();
        JSONObject mine = Json.put(Json.put(Json.put(o(), "id", "PLmadeup-1"), "snippet", Json.put(o(), "title", "Morning")), "contentDetails", Json.put(o(), "itemCount", 7));
        String more = Json.put(Json.parse(reply(mine, Json.put(o(), "id", "PLmadeup_2"), Json.put(o(), "id", "bad id"), o())), "nextPageToken", "CAUQAA").toString();
        google.on("playlists", 200, more).on("playlists", 200, reply());
        Page p = youtube.playlists(null);
        eq(Arrays.asList(new Playlist("PLmadeup-1", "Morning", 7, null), new Playlist("PLmadeup_2", "", -1, null)), p.playlists);
        eq("CAUQAA", p.nextPageToken);
        eq(null, youtube.playlists(p.nextPageToken).nextPageToken);
        eq(Arrays.asList("playlists?part=snippet,contentDetails&mine=true&maxResults=50",
                "playlists?part=snippet,contentDetails&mine=true&maxResults=50&pageToken=CAUQAA"), google.requests);
        fails(MusicException.INVALID, () -> youtube.playlists("CAUQAA&key=other"));
        eq(2, google.requests.size());
        eq(Collections.nCopies(2, "com.google " + NAME + " oauth2:https://www.googleapis.com/auth/youtube.readonly false"), google.tokensAsked);
    }

    void likedVideosAreTracks() throws Exception {
        signedIn();
        JSONObject live = video(B, "On air", "Someone");
        Json.put(live.getJSONObject("contentDetails"), "duration", "P0D");
        google.on("videos", 200, reply(video(A, "First Light", "The Samples - Topic"), live, Json.put(o(), "id", "bad"), Json.put(o(), "id", C)));
        List<Track> liked = youtube.liked("").tracks;
        eq(new Track(A, "First Light", "The Samples", "", 200_000, null, "https://i.example.com/" + A + ".jpg", Track.YOUTUBE, null, A), liked.get(0));
        eq(0L, liked.get(1).durationMs);
        eq(3, liked.size());
        eq(Collections.singletonList("videos?part=snippet,contentDetails,status&myRating=like&maxResults=50"), google.requests);
    }

    void aPlaylistLeavesOutWhatIsGone() throws Exception {
        configured();
        JSONObject[] entries = new JSONObject[5];
        String[] ids = {B, A, C, B, "bad"};
        for (int i = 0; i < ids.length; i++) entries[i] = Json.put(o(), "contentDetails", Json.put(o(), "videoId", ids[i]));
        google.on("playlistItems", 200, Json.put(Json.parse(reply(entries)), "nextPageToken", "EAAa").toString());
        // C is private, so YouTube says nothing about it.
        google.on("videos", 200, reply(video(A, "First", "X"), video(B, "Second", "Y")));
        Page p = youtube.playlist("PLmadeup", null);
        List<String> titles = new ArrayList<>();
        for (Track t : p.tracks) titles.add(t.title);
        eq(Arrays.asList("Second", "First", "Second"), titles);
        eq("EAAa", p.nextPageToken);
        eq(Arrays.asList("playlistItems?part=contentDetails&playlistId=PLmadeup&maxResults=50",
                "videos?part=snippet,contentDetails,status&id=" + B + "," + A + "," + C), google.requests);
        // Nobody is signed in, and a public playlist doesn't need it.
        no(google.headers.containsKey("Authorization"));
        for (String bad : new String[]{null, "", "x", "PL made up", "PL&key=1", "PL/../x"}) fails(MusicException.INVALID, () -> youtube.playlist(bad, null));
        eq(2, google.requests.size());

        google.forget();
        google.on("playlistItems", 200, reply());
        eq(0, youtube.playlist("PLmadeup", null).tracks.size());
        eq(1, google.requests.size());
        fails(MusicException.SIGNED_OUT, () -> youtube.liked(null));
        eq(1, google.requests.size());
    }

    // Searching

    void aSearchFindsSongsWithTheirDetails() throws Exception {
        configured();
        JSONObject kids = video(A, "First Light", "The Samples - Topic"), fan = video(B, "First Light by The Samples (lyrics)", "A fan"), old = video(C, "The Samples - First Light", "The Samples");
        Json.put(kids.getJSONObject("status"), "madeForKids", true);
        Json.put(fan.getJSONObject("status"), "embeddable", false);
        Json.put(old.getJSONObject("contentDetails"), "contentRating", Json.put(o(), "ytRating", "ytAgeRestricted"));
        google.on("search", 200, reply(result(B), result(D), result(A), result(C), result(A), o())).on("videos", 200, reply(kids, fan, old));
        List<YouTubeVideo> found = youtube.search("  The Samples:\nFirst Light & more ");
        eq(Arrays.asList("search?part=snippet&type=video&videoCategoryId=10&maxResults=25&q=The+Samples%3A+First+Light+%26+more",
                "videos?part=snippet,contentDetails,status&id=" + B + "," + D + "," + A + "," + C), google.requests);
        eq(3, found.size());
        eq(B + " false false false", line(found.get(0)));
        eq(A + " true true true", line(found.get(1)));
        eq(C + " true false false", line(found.get(2)));
        eq("The Samples", found.get(1).track.artist);
        eq("The Samples - Topic", found.get(1).channel);

        // The same words again, later and after a restart, cost nothing.
        clock.addAndGet(29 * DAY);
        start();
        List<YouTubeVideo> again = youtube.search("the samples first light MORE");
        eq(YouTubeVideo.toJson(found).toString(), YouTubeVideo.toJson(again).toString());
        eq(2, google.requests.size());
        eq(0, youtube.status().searchesUsed);
        // Google allows 30 days.
        clock.addAndGet(DAY + 1);
        youtube.search("The Samples: First Light & more");
        eq(4, google.requests.size());
        fails(MusicException.INVALID, () -> youtube.search(" \n"));
        fails(MusicException.INVALID, () -> youtube.search(null));
    }

    private static String line(YouTubeVideo v) {
        return v.track.youtubeVideoId + " " + v.official + " " + v.embeddable + " " + v.madeForKids;
    }

    void nothingFoundIsTriedAgainSooner() throws Exception {
        configured();
        google.on("search", 200, reply());
        eq(0, youtube.search("Unknown").size());
        eq(null, youtube.findTrack("Unknown", ""));
        eq(1, google.requests.size());
        clock.addAndGet(3 * DAY);
        eq(0, youtube.search("Unknown").size());
        eq(2, google.requests.size());
    }

    void searchesAreCountedByGooglesDay() throws Exception {
        configured();
        google.on("search", 200, reply());
        for (int i = 0; i < 99; i++) youtube.search("song " + i);
        start();
        YouTube.Status s = youtube.status();
        eq(99, s.searchesUsed);
        eq(1, s.searchesLeft);
        eq(Instant.parse("2026-03-11T07:00:00Z").toEpochMilli(), s.searchesResetAt);
        youtube.search("song 99");
        eq(0, youtube.status().searchesLeft);
        fails(MusicException.SEARCH_LIMIT, () -> youtube.search("song 100"));
        fails(MusicException.SEARCH_LIMIT, () -> youtube.findTrack("song", "100"));
        eq(100, google.requests.size());
        // What was found before still is.
        youtube.search("song 7");
        eq(100, youtube.status().searchesUsed);

        clock.set(Instant.parse("2026-03-11T06:59:59Z").toEpochMilli());
        fails(MusicException.SEARCH_LIMIT, () -> youtube.search("song 100"));
        clock.addAndGet(1000);
        eq(100, youtube.status().searchesLeft);
        youtube.search("song 100");
        eq(1, youtube.status().searchesUsed);
        // Another key has a count of its own.
        youtube.configure(KEY, null);
        eq(1, youtube.status().searchesUsed);
        youtube.configure("another-key-for-tests-0002", null);
        eq(0, youtube.status().searchesUsed);
    }

    void onlySearchesThatReachGoogleCount() throws Exception {
        configured();
        google.fails("search", MusicException.OFFLINE).fails("search", MusicException.TIMEOUT).on("search", 500, "").on("search", 403, error(403, "quotaExceeded", "x"));
        fails(MusicException.OFFLINE, () -> youtube.search("song"));
        eq(0, youtube.status().searchesUsed);
        fails(MusicException.TIMEOUT, () -> youtube.search("song"));
        eq(1, youtube.status().searchesUsed);
        fails(MusicException.OFFLINE, () -> youtube.search("song"));
        eq(2, youtube.status().searchesUsed);
        // Another app with the same key can have used up the rest.
        fails(MusicException.SEARCH_LIMIT, () -> youtube.search("song"));
        start();
        eq(0, youtube.status().searchesLeft);
        fails(MusicException.SEARCH_LIMIT, () -> youtube.search("song"));
        eq(4, google.requests.size());
        clock.addAndGet(DAY);
        eq(100, youtube.status().searchesLeft);
    }

    void aSearchIsNotLostWithItsDetails() throws Exception {
        configured();
        google.on("search", 200, reply(result(A))).fails("videos", MusicException.OFFLINE).on("videos", 200, reply(video(A, "First Light", "The Samples - Topic")));
        fails(MusicException.OFFLINE, () -> youtube.search("First Light"));
        start();
        eq(A, youtube.search("First Light").get(0).track.id);
        eq(3, google.requests.size());
        eq(1, youtube.status().searchesUsed);
    }

    void theOfficialVideoIsFoundForASong() throws Exception {
        configured();
        google.on("search", 200, reply(result(A), result(B), result(C)));
        google.on("videos", 200, reply(video(A, "The Samples - First Light (Cover)", "A fan"), video(B, "First Light", "Lyrics Land"), video(C, "First Light", "The Samples - Topic")));
        Track t = youtube.findTrack("First Light", "The Samples");
        eq(C, t.youtubeVideoId);
        eq("First Light", t.title);
        eq("The Samples", t.artist);
        eq(Track.wanted("First Light", "The Samples").id, t.id);
        eq("search?part=snippet&type=video&videoCategoryId=10&maxResults=25&q=The+Samples+First+Light", google.requests.get(0));
        eq(null, youtube.findTrack("The Samples First Light", ""));
        eq(2, google.requests.size());
        fails(MusicException.INVALID, () -> youtube.findTrack(" ", "The Samples"));
    }

    void aFullDiskDoesntStopASearch() throws Exception {
        configured();
        File searches = new File(YouTube.folder(app), "searches");
        yes(searches.createNewFile());
        google.on("search", 200, reply(result(A))).on("videos", 200, reply(video(A, "First Light", "The Samples - Topic")));
        eq(1, youtube.search("First Light").size());
        eq(1, youtube.search("First Light").size());
        eq(2, youtube.status().searchesUsed);
    }

    void theCacheDoesntGrowForever() throws Exception {
        SearchCache cache = new SearchCache(dir, clock::get);
        for (int i = 0; i < SearchCache.MAX_FILES + 10; i++) {
            cache.write("song " + i, o(), false);
            clock.addAndGet(1000);
        }
        clock.addAndGet(DAY);
        eq(null, cache.read("song 1"));
        no(cache.read("song 20") == null);
        eq(SearchCache.MAX_FILES, new File(dir, "searches").listFiles().length);
        clock.addAndGet(30 * DAY);
        eq(null, cache.read("song 20"));
        eq(0, new File(dir, "searches").listFiles().length);
    }

    // Errors

    void aRejectedTokenIsReplacedOnce() throws Exception {
        signedIn();
        google.on("playlists", 401, error(401, "authError", "Invalid Credentials")).on("playlists", 200, reply());
        google.next = "second-token";
        eq(0, youtube.playlists(null).playlists.size());
        eq("Bearer second-token", google.headers.get("Authorization"));
        eq(Collections.singletonList("com.google " + TOKEN), google.dropped);
        eq(YouTube.State.READY, youtube.status().state);

        google.forget();
        google.on("playlists", 401, error(401, "authError", "Invalid Credentials"));
        fails(MusicException.SIGNED_OUT, () -> youtube.playlists(null));
        eq(2, google.requests.size());
        eq(3, google.dropped.size());

        // The user took the access back, so there's no new token.
        google.next = null;
        fails(MusicException.SIGNED_OUT, () -> youtube.playlists(null));
        eq(YouTube.State.SIGN_IN_AGAIN, youtube.status().state);
        eq(NAME, youtube.status().account);
        google.on("search", 200, reply());
        eq(0, youtube.search("song").size());

        google.forget();
        google.token = TOKEN;
        google.on("playlists", 401, error(401, "youtubeSignupRequired", "x"));
        yes(fails(MusicException.REFUSED, () -> youtube.playlists(null)).getMessage().contains("channel"));
        eq(1, google.requests.size());
        eq(YouTube.State.READY, youtube.status().state);
    }

    void everyErrorSaysWhatToDo() throws Exception {
        signedIn();
        // As Google answers a key that doesn't exist.
        String badKey = "{\"error\":{\"code\":400,\"message\":\"API key not valid. Please pass a valid API key.\",\"errors\":[{\"message\":\"API key not valid.\","
                + "\"domain\":\"global\",\"reason\":\"badRequest\"}],\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.ErrorInfo\","
                + "\"reason\":\"API_KEY_INVALID\",\"domain\":\"googleapis.com\",\"metadata\":{\"service\":\"youtube.googleapis.com\"}}]}}";
        refused(400, badKey, "doesn't accept the API key");
        refused(400, error(400, "keyExpired", "API key expired. Please renew the API key."), "doesn't accept the API key");
        refused(403, error(403, "accessNotConfigured", "YouTube Data API has not been used in project 1 before or it is disabled."), "Turn it on");
        refused(403, detailed(403, "SERVICE_DISABLED", "x"), "Turn it on");
        refused(403, detailed(403, "API_KEY_ANDROID_APP_BLOCKED", "Requests from this Android client application are blocked."), "dev.example.player with the SHA-1 AB:CD:01");
        refused(403, detailed(403, "API_KEY_SERVICE_BLOCKED", "x"), "restrictions");
        refused(400, error(400, "badRequest", "The API Key and the authentication credential are from different projects."), "two Google Cloud projects");
        refused(403, error(403, "rateLimitExceeded", "x"), "too many requests");
        refused(429, "", "too many requests");
        refused(403, error(403, "authenticatedUserAccountSuspended", "x"), "another one");
        refused(403, error(403, "somethingNew", "x"), "with the reason somethingNew");
        refused(403, error(403, "<b>bold</b>", "x"), "YouTube refused this. Check");
        refused(302, "", "YouTube refused this. Check");

        String perDay = detailed(429, "RATE_LIMIT_EXCEEDED", "Quota exceeded for quota metric 'Queries' and limit 'Queries per day' of service");
        for (String body : new String[]{error(403, "quotaExceeded", "x"), perDay}) says(403, body, MusicException.QUOTA, "midnight Pacific Time");
        says(403, error(403, "insufficientPermissions", "x"), MusicException.SIGNED_OUT, "Sign in again");
        says(503, "<html>", MusicException.OFFLINE, "Try again later");
        for (String body : new String[]{"", "<html>", "[]", "{\"items\":", "[".repeat(100_000)}) says(200, body, MusicException.BAD_RESPONSE, "couldn't be read");

        for (int status : new int[]{403, 404}) {
            google.forget();
            google.on("playlistItems", status, error(status, status == 404 ? "playlistNotFound" : "playlistItemsNotAccessible", "x"));
            yes(fails(MusicException.INVALID, () -> youtube.playlist("PLmadeup", null)).getMessage().contains("private"));
        }
        eq(YouTube.State.READY, youtube.status().state);
    }

    private void refused(int status, String body, String part) throws Exception {
        says(status, body, MusicException.REFUSED, part);
    }

    private void says(int status, String body, String code, String part) throws Exception {
        google.forget();
        google.on("playlists", status, body);
        String message = fails(code, () -> youtube.playlists(null)).getMessage();
        if (!message.contains(part)) throw new AssertionError(message);
        no(message.contains(KEY) || message.contains(TOKEN) || message.contains("<"));
    }
}
