package dev.crossbeat.core;

import android.os.Bundle;

import com.example.extension.Approvals;
import com.example.extension.SampleProvider;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

/** Both sides of the extension contract: the client in the apps, and the sample extension from EXTENSIONS.md. */
final class ExtensionsTest extends Test {
    private static final String APP = "dev.example.player", EXT = "com.example.extension", AUTHORITY = "com.example.extension.music";
    private static final String APP_KEY = "the app's certificate", EXT_KEY = "the extension's certificate";

    /** The sample with answers that a test can set. Its checks of the caller stay as they are. */
    private static final class Scripted extends SampleProvider {
        final Map<String, String> answers = new HashMap<>();
        final List<String> requests = Collections.synchronizedList(new ArrayList<>());

        @Override
        protected JSONObject answer(String method, JSONObject request) throws JSONException {
            requests.add(method + " " + request);
            String json = answers.get(method);
            return json == null ? super.answer(method, request) : new JSONObject(json);
        }
    }

    /** An extension that is approved everywhere and answers with anything at all. */
    private static final class Broken extends SampleProvider {
        Supplier<Bundle> answer;

        @Override
        public Bundle call(String method, String arg, Bundle extras) {
            return method.equals("requestPairing") ? json("{\"status\":\"approved\"}") : answer.get();
        }

        static Bundle json(String text) {
            Bundle b = new Bundle();
            b.putString("json", text);
            return b;
        }
    }

    private Device device;
    private Device.App app, ext;
    private Scripted provider;
    private Extensions extensions;

    private void installed() {
        device = new Device(dir);
        app = device.install(APP, "Player", APP_KEY);
        provider = new Scripted();
        ext = device.install(EXT, "Sample music", EXT_KEY).extension(AUTHORITY, provider);
        extensions = new Extensions(app);
    }

    private void paired() throws Exception {
        installed();
        extensions.pair(EXT, only().fingerprint);
        userApprovesInTheExtension();
        eq(Extension.State.PAIRED, extensions.check(EXT).state);
        ext.calls = 0;
    }

    private void userApprovesInTheExtension() {
        Approvals approvals = new Approvals(ext);
        approvals.approve(APP, (String) approvals.waiting().get(APP));
    }

    private Extension only() {
        List<Extension> all = extensions.list();
        eq(1, all.size());
        return all.get(0);
    }

    private Broken broken() throws Exception {
        installed();
        Broken b = new Broken();
        ext.extension(AUTHORITY, b);
        extensions = new Extensions(app, 200);
        eq(Extension.State.PAIRED, extensions.pair(EXT, only().fingerprint).state);
        return b;
    }

    // Finding and pairing

    void extensionsAreFoundByTheirService() {
        installed();
        Extension e = only();
        eq("Sample music", e.label);
        eq(EXT, e.packageName);
        eq(AUTHORITY, e.authority);
        eq(Extension.State.AVAILABLE, e.state);
        yes(e.fingerprint.matches("([0-9A-F]{2}:){31}[0-9A-F]{2}"));
        eq(0, ext.calls);
        eq("available", e.toJson().optString("state"));
        eq(EXT, extensions.openIntent(EXT).getPackage());
        ext.hasScreen = false;
        eq(null, extensions.openIntent(EXT));
        eq(null, extensions.openIntent("com.example.unknown"));
    }

    void appsThatOnlyLookLikeExtensionsAreLeftOut() throws Exception {
        installed();
        device.install("com.example.nothing", "No meta-data", "a").declared = "";
        device.install("com.example.thief", "Another one's authority", "b").declared = AUTHORITY;
        device.install("com.example.missing", "No provider", "c").declared = "com.example.missing.music";
        device.install("com.example.odd", "Odd authority", "d").extension("odd@" + AUTHORITY, new Scripted());
        device.install("com.example.closed", "Closed service", "e").extension("com.example.closed.music", new Scripted()).serviceExported = false;
        device.install("com.example.private", "Closed provider", "f").extension("com.example.private.music", new Scripted()).providerExported = false;
        app.extension(APP + ".music", new Scripted());
        eq(EXT, only().packageName);
        fails(MusicException.NOT_INSTALLED, () -> extensions.pair("com.example.thief", "whatever"));
        eq(null, extensions.openIntent("com.example.thief"));
    }

    void listsAreSortedByName() {
        installed();
        device.install("com.example.b", "alpha", "b").extension("com.example.b.music", new Scripted());
        device.install("com.example.a", "\u202eAlpha\n", "a").extension("com.example.a.music", new Scripted());
        device.install("com.example.c", "", "c").extension("com.example.c.music", new Scripted());
        List<String> names = new ArrayList<>();
        for (Extension e : extensions.list()) names.add(e.label + " " + e.packageName);
        eq(Arrays.asList("Alpha com.example.a", "alpha com.example.b", "com.example.c com.example.c", "Sample music " + EXT), names);
    }

    void nothingIsAskedBeforeTheUserPairs() throws Exception {
        installed();
        everyMethodFails(MusicException.NOT_PAIRED);
        fails(MusicException.NOT_PAIRED, () -> extensions.check(EXT));
        eq(0, ext.calls);
    }

    private void everyMethodFails(String code) throws Exception {
        Track t = Track.wanted("First Light", "The Samples");
        fails(code, () -> extensions.info(EXT));
        fails(code, () -> extensions.library(EXT, Extensions.Section.LIKED, null));
        fails(code, () -> extensions.playlist(EXT, "mix", null));
        fails(code, () -> extensions.identify(EXT, "https://www.tiktok.com/@someone/video/7300000000000000001"));
        fails(code, () -> extensions.related(EXT, t));
        fails(code, () -> extensions.lyrics(EXT, t));
    }

    void pairingTakesBothApprovals() throws Exception {
        installed();
        Extension e = only();
        fails(MusicException.CHANGED, () -> extensions.pair(EXT, "00:11"));
        eq(Extension.State.AVAILABLE, only().state);

        eq(Extension.State.WAITING, extensions.pair(EXT, e.fingerprint).state);
        eq(Extension.State.WAITING, extensions.check(EXT).state);
        eq(2, ext.calls);
        everyMethodFails(MusicException.NOT_PAIRED);
        eq(2, ext.calls);

        userApprovesInTheExtension();
        eq(Extension.State.WAITING, only().state);
        eq(Extension.State.PAIRED, extensions.check(EXT).state);
        eq("Sample", extensions.info(EXT).name);
        eq(Extension.State.PAIRED, new Extensions(app).list().get(0).state);
        eq(Extension.State.PAIRED, extensions.pair(EXT, e.fingerprint).state);
    }

    void anExtensionThatIsGoneStaysListed() throws Exception {
        paired();
        String fingerprint = only().fingerprint;
        device.remove(EXT);
        Extension e = only();
        eq(Extension.State.MISSING, e.state);
        eq("Sample music", e.label);
        eq(fingerprint, e.fingerprint);
        eq(null, e.authority);
        everyMethodFails(MusicException.NOT_INSTALLED);
        extensions.revoke(EXT);
        eq(0, extensions.list().size());
    }

    // The app checks the extension

    void anExtensionWithAnotherCertificateIsNotAsked() throws Exception {
        paired();
        String before = only().fingerprint;
        device.install(EXT, "Sample music", "someone else's certificate").extension(AUTHORITY, provider);
        ext = null;
        Extension e = only();
        eq(Extension.State.CHANGED, e.state);
        no(e.fingerprint.equals(before));
        int asked = provider.requests.size();
        everyMethodFails(MusicException.CHANGED);
        fails(MusicException.CHANGED, () -> extensions.check(EXT));
        // Approving the new one takes a decision of its own.
        fails(MusicException.CHANGED, () -> extensions.pair(EXT, e.fingerprint));
        fails(MusicException.CHANGED, () -> extensions.pair(EXT, before));
        eq(asked, provider.requests.size());
        extensions.revoke(EXT);
        eq(Extension.State.PAIRED, extensions.pair(EXT, e.fingerprint).state);
    }

    void allCertificatesOfAnExtensionCount() throws Exception {
        paired();
        device.install(EXT, "Sample music", EXT_KEY, "another certificate").extension(AUTHORITY, provider);
        eq(Extension.State.CHANGED, only().state);
        eq(2, only().fingerprint.split(",").length);
        String both = only().fingerprint;
        device.install(EXT, "Sample music", "another certificate", EXT_KEY).extension(AUTHORITY, provider);
        eq(both, only().fingerprint);
        device.install(EXT, "Sample music").extension(AUTHORITY, provider);
        eq(Extension.State.MISSING, only().state);
    }

    void anAnswerFromAnExchangedExtensionIsDropped() throws Exception {
        paired();
        ext.onAnswer = () -> device.install(EXT, "Sample music", "someone else's certificate").extension(AUTHORITY, provider);
        fails(MusicException.CHANGED, () -> extensions.info(EXT));
    }

    void revokedExtensionsArentAsked() throws Exception {
        paired();
        extensions.revoke(EXT);
        eq(Extension.State.AVAILABLE, only().state);
        everyMethodFails(MusicException.NOT_PAIRED);
        fails(MusicException.NOT_PAIRED, () -> new Extensions(app).info(EXT));
        eq(0, ext.calls);
        no(text(new File(dir, APP + "/extensions.json")).contains(EXT));
        extensions.revoke(EXT);

        // The extension's own approval is separate, so pairing again is up to this side only.
        eq(Extension.State.PAIRED, extensions.pair(EXT, only().fingerprint).state);
        ext.onAnswer = () -> {
            try {
                extensions.revoke(EXT);
            } catch (MusicException e) {
                throw new IllegalStateException(e);
            }
        };
        fails(MusicException.NOT_PAIRED, () -> extensions.info(EXT));
        eq(Extension.State.AVAILABLE, only().state);
    }

    // The extension checks the app

    void anUnpairedCallerIsDenied() throws Exception {
        paired();
        Device.App stranger = device.install("com.example.stranger", "Stranger", "the stranger's certificate");
        Map<String, String> requests = new HashMap<>();
        requests.put("info", null);
        requests.put("library", "{\"section\":\"liked\"}");
        requests.put("playlist", "{\"id\":\"mix\"}");
        requests.put("identify", "{\"videoUrl\":\"https://example.com/1\"}");
        requests.put("related", "{\"track\":{}}");
        requests.put("lyrics", "{\"track\":{}}");
        requests.put("anything", "{");
        for (Map.Entry<String, String> r : requests.entrySet()) {
            JSONObject o = Json.parse(stranger.call(AUTHORITY, r.getKey(), r.getValue()).getString("json"));
            eq("not_paired", o.getJSONObject("error").getString("code"));
        }
        eq(0, provider.requests.size());
        // Asking to pair changes nothing until the user approves it there.
        for (int i = 0; i < 2; i++) eq("{\"status\":\"pending\"}", stranger.call(AUTHORITY, "requestPairing", null).getString("json"));
        Approvals approvals = new Approvals(ext);
        eq(Collections.singleton("com.example.stranger"), approvals.waiting().keySet());
        no(approvals.allows("com.example.stranger"));
        yes(approvals.allows(APP));
        no(approvals.allows(null));
    }

    void filesAreOnlyForApprovedApps() throws Exception {
        paired();
        Disk.write(new File(ext.getFilesDir(), "songs/1.mp3"), utf8("a song"));
        Disk.write(new File(ext.getFilesDir(), "secret.mp3"), utf8("a secret"));
        String song = extensions.playlist(EXT, "mix", null).tracks.get(1).playableUri();
        eq("a song", text(app.open(song).file));
        for (String other : new String[]{"/songs/7", "/songs/", "", "/songs/..%2fsecret", "/songs/../secret", "/songs/secret"})
            unopened(FileNotFoundException.class, app, "content://" + AUTHORITY + other);
        unopened(SecurityException.class, device.install("com.example.stranger", "Stranger", "s"), song);
        unopened(SecurityException.class, device.install(APP, "Player", "someone else's certificate"), song);
        app = device.install(APP, "Player", APP_KEY);
        app.open(song).close();
        new Approvals(ext).remove(APP);
        unopened(SecurityException.class, app, song);
    }

    private static void unopened(Class<? extends Exception> why, Device.App from, String address) {
        try {
            from.open(address);
        } catch (FileNotFoundException | SecurityException e) {
            eq(why, e.getClass());
            return;
        }
        throw new AssertionError("opened " + address);
    }

    void anApprovalIsForTheCertificateOnTheScreen() throws Exception {
        installed();
        extensions.pair(EXT, only().fingerprint);
        Approvals approvals = new Approvals(ext);
        String shown = (String) approvals.waiting().get(APP);
        device.install(APP, "Player", "someone else's certificate");
        approvals.approve(APP, shown);
        fails(MusicException.NOT_PAIRED, () -> extensions.info(EXT));
        eq(Extension.State.WAITING, extensions.check(EXT).state);
        no(shown.equals(approvals.waiting().get(APP)));
        eq(shown, approvals.approved().get(APP));
        device.install(APP, "Player", APP_KEY);
        eq(Extension.State.PAIRED, extensions.check(EXT).state);
    }

    void aCallerWithAnotherCertificateIsDenied() throws Exception {
        paired();
        eq("Sample", extensions.info(EXT).name);
        // Someone replaced the app with one of the same name, signed by themselves.
        app = device.install(APP, "Player", "someone else's certificate");
        extensions = new Extensions(app);
        eq(Extension.State.PAIRED, only().state);
        int answered = provider.requests.size();
        fails(MusicException.NOT_PAIRED, () -> extensions.info(EXT));
        eq(answered, provider.requests.size());
        eq(Extension.State.WAITING, only().state);
        eq(Extension.State.WAITING, extensions.check(EXT).state);
    }

    void aCallerRevokedInTheExtensionIsDenied() throws Exception {
        paired();
        new Approvals(ext).remove(APP);
        fails(MusicException.NOT_PAIRED, () -> extensions.library(EXT, Extensions.Section.PLAYLISTS, null));
        eq(0, provider.requests.size());
        eq(Extension.State.WAITING, only().state);
        eq(Extension.State.WAITING, extensions.check(EXT).state);
        userApprovesInTheExtension();
        eq(Extension.State.PAIRED, extensions.check(EXT).state);
        eq(1, extensions.library(EXT, Extensions.Section.PLAYLISTS, null).playlists.size());
    }

    // The methods

    void everyMethodOfTheContractWorks() throws Exception {
        paired();
        String track = "{\"id\":\"t1\",\"title\":\"First Light\",\"artist\":\"The Samples\",\"album\":\"Dawn\",\"durationMs\":181000,\"isrc\":\"XX1234500001\","
                + "\"artworkUrl\":\"https://example.com/1.jpg\",\"source\":\"soundcloud\",\"uri\":\"content://" + AUTHORITY + "/songs/1\",\"youtubeVideoId\":null}";
        provider.answers.put("info", "{\"v\":1,\"name\":\"Everything\",\"capabilities\":[\"library\",\"lyrics\",7]}");
        provider.answers.put("library", "{\"playlists\":[{\"id\":\"p1\",\"title\":\"Morning\",\"trackCount\":12,\"artworkUrl\":\"https://example.com/p.jpg\"},{\"id\":\"p2\"}],\"tracks\":["
                + track + "],\"nextPageToken\":\" a+b/c=\\n\"}");
        provider.answers.put("playlist", "{\"tracks\":[" + track + ",{\"id\":\"\"},null,3],\"nextPageToken\":null}");
        provider.answers.put("identify", "{\"title\":\"First Light\",\"artist\":\"The Samples\",\"caption\":\"made up\",\"hashtags\":[\"dance\"],\"isAi\":true}");
        provider.answers.put("related", "{\"tracks\":[" + track + "]}");
        provider.answers.put("lyrics", "{\"syncedLyrics\":\"[00:01.00]La\\n[00:02.00]La\",\"plainLyrics\":null}");

        Extension.Info info = extensions.info(EXT);
        eq(1, info.version);
        eq("Everything", info.name);
        eq(Arrays.asList("library", "lyrics"), info.capabilities);
        yes(info.supports(Extensions.LYRICS));
        no(info.supports(Extensions.RELATED));

        Page page = extensions.library(EXT, Extensions.Section.SAVED, null);
        eq(Arrays.asList(new Playlist("p1", "Morning", 12, "https://example.com/p.jpg"), new Playlist("p2", "", -1, null)), page.playlists);
        Track t = page.tracks.get(0);
        eq(new Track("t1", "First Light", "The Samples", "Dawn", 181_000, "XX1234500001", "https://example.com/1.jpg", Track.SOUNDCLOUD,
                "content://" + AUTHORITY + "/songs/1", null), t);
        eq("content://" + AUTHORITY + "/songs/1", t.playableUri());
        // Only the extension knows what its token means, so it goes back as it came.
        eq(" a+b/c=\n", page.nextPageToken);
        extensions.library(EXT, Extensions.Section.UPLOADS, page.nextPageToken);

        Page list = extensions.playlist(EXT, "p1", null);
        eq(Collections.singletonList(t), list.tracks);
        eq(null, list.nextPageToken);

        Identification id = extensions.identify(EXT, "https://www.tiktok.com/@someone/video/7300000000000000001");
        eq("First Light", id.title);
        eq("The Samples", id.artist);
        eq("made up", id.caption);
        eq(Collections.singletonList("dance"), id.hashtags);
        eq(true, id.isAi);

        eq(Collections.singletonList(t), extensions.related(EXT, t));
        Lyrics lyrics = extensions.lyrics(EXT, t);
        eq("[00:01.00]La\n[00:02.00]La", lyrics.syncedLyrics);
        eq(null, lyrics.plainLyrics);

        List<String> want = Arrays.asList("info {}", "library {\"section\":\"saved\"}",
                "library " + new JSONObject().put("section", "uploads").put("pageToken", " a+b/c=\n"), "playlist {\"id\":\"p1\"}",
                "identify " + new JSONObject().put("videoUrl", "https://www.tiktok.com/@someone/video/7300000000000000001"),
                "related " + new JSONObject().put("track", t.toJson()), "lyrics " + new JSONObject().put("track", t.toJson()));
        eq(want, provider.requests);
    }

    void pagesAreLoadedOneAfterAnother() throws Exception {
        paired();
        Page first = extensions.playlist(EXT, "mix", null);
        eq(2, first.tracks.size());
        eq("2", first.nextPageToken);
        Page all = Page.all(token -> extensions.playlist(EXT, "mix", token), 100);
        eq(5, all.tracks.size());
        eq("Fifth Season", all.tracks.get(4).title);
        eq(null, all.nextPageToken);

        // One that always has the same next page doesn't keep the app loading.
        provider.answers.put("playlist", "{\"tracks\":[{\"id\":\"1\",\"source\":\"youtube\"}],\"nextPageToken\":\"again\"}");
        eq(2, Page.all(token -> extensions.playlist(EXT, "mix", token), 100).tracks.size());
        provider.answers.put("playlist", "{\"tracks\":[],\"nextPageToken\":\"" + "x".repeat(Extensions.MAX_TOKEN + 1) + "\"}");
        eq(null, extensions.playlist(EXT, "mix", null).nextPageToken);
    }

    void oversizedPagesAreCut() throws Exception {
        paired();
        JSONArray tracks = new JSONArray(), playlists = new JSONArray();
        for (int i = 0; i < Extensions.MAX_ITEMS + 5; i++) {
            tracks.put(new JSONObject().put("id", "t" + i).put("source", "youtube"));
            playlists.put(new JSONObject().put("id", "p" + i));
        }
        provider.answers.put("library", new JSONObject().put("tracks", tracks).put("playlists", playlists).toString());
        Page page = extensions.library(EXT, Extensions.Section.LIKED, null);
        eq(Extensions.MAX_ITEMS, page.tracks.size());
        eq(Extensions.MAX_ITEMS, page.playlists.size());
    }

    // Addresses

    void onlyItsOwnContentIsOpened() throws Exception {
        paired();
        String own = "content://" + AUTHORITY + "/songs/1", web = "https://example.com/1.mp3";
        for (String good : new String[]{own, web, own + "?size=2#x"}) {
            Page page = with(good);
            eq(3, page.tracks.size());
            for (Track t : page.tracks) {
                eq(good, t.uri);
                eq(good, t.artworkUrl);
            }
            eq(good, page.playlists.get(0).artworkUrl);
        }
        String[] refused = {
                // The user's files, and what the app keeps for itself.
                "content://media/external/audio/media/7", "content://com.android.externalstorage.documents/document/primary%3Asecret",
                "content://" + APP + ".files/private/settings", "content://" + APP + "/private",
                // Close to the extension's own.
                "content://" + AUTHORITY, "content://" + AUTHORITY + ".other/songs/1", "content://" + AUTHORITY + "@media/external/audio/media/7",
                "content://10@" + AUTHORITY + "/songs/1", "content://media@" + AUTHORITY + "/songs/1", "content://" + AUTHORITY + "\\@media/7",
                "content://" + AUTHORITY + "%2f@media/7", "content://" + AUTHORITY.toUpperCase() + "/songs/1", "CONTENT://" + AUTHORITY + "/songs/1",
                "content:/" + AUTHORITY + "/songs/1", "content:" + AUTHORITY + "/songs/1", "content:///" + AUTHORITY + "/songs/1", "content://" + AUTHORITY + "/so ngs/1", "content://" + AUTHORITY + "\u0000/songs/1",
                // Everything else.
                "http://example.com/1.mp3", "file:///data/data/" + APP + "/files/private", "/data/data/" + APP + "/files/private",
                "android.resource://" + APP + "/raw/1", "asset:///1.mp3", "rtsp://example.com/1", "data:audio/mpeg;base64,AAAA", "javascript:alert(1)",
                "intent://1#Intent;end", "blob:https://example.com/1", "https:/example.com/1", "https://", "//example.com/1", "example.com/1", ""};
        for (String bad : refused) {
            Page page = with(bad);
            // Nothing is left to play a local track from, and its ID must not be taken for one of the device's songs.
            eq(2, page.tracks.size());
            for (Track t : page.tracks) {
                eq(null, t.uri);
                eq(null, t.artworkUrl);
                eq(null, t.playableUri());
                eq(-1L, t.mediaStoreId());
            }
            eq(null, page.playlists.get(0).artworkUrl);
        }
    }

    /** What arrives when an extension gives this address everywhere it can. */
    private Page with(String address) throws Exception {
        JSONArray tracks = new JSONArray();
        for (String source : new String[]{Track.LOCAL, Track.YOUTUBE, Track.SOUNDCLOUD})
            tracks.put(new JSONObject().put("id", "7").put("source", source).put("uri", address).put("artworkUrl", address));
        JSONArray playlists = new JSONArray().put(new JSONObject().put("id", "p").put("artworkUrl", address));
        String json = new JSONObject().put("tracks", tracks).put("playlists", playlists).toString();
        provider.answers.put("related", json);
        provider.answers.put("playlist", json);
        provider.answers.put("library", json);
        Page page = extensions.library(EXT, Extensions.Section.LIKED, null);
        eq(page.tracks, extensions.playlist(EXT, "p", null).tracks);
        eq(page.tracks, extensions.related(EXT, Track.wanted("First Light", "The Samples")));
        return page;
    }

    void itDoesntLearnWhereTheUsersFilesAre() throws Exception {
        paired();
        Track song = Track.local(42, "First Light", "The Samples", "Dawn", 181_000);
        provider.answers.put("related", "{\"tracks\":[]}");
        provider.answers.put("lyrics", "{}");
        eq(0, extensions.related(EXT, song).size());
        yes(extensions.lyrics(EXT, song).isEmpty());
        for (String r : provider.requests) {
            yes(r.contains("First Light"));
            no(r.contains("content:"));
        }
        fails(MusicException.INVALID, () -> extensions.identify(EXT, "file:///sdcard/video.mp4"));
        fails(MusicException.INVALID, () -> extensions.identify(EXT, "content://media/external/video/media/3"));
        fails(MusicException.INVALID, () -> extensions.identify(EXT, null));
        eq(2, provider.requests.size());
    }

    // Errors

    void errorsKeepTheContractsCodes() throws Exception {
        paired();
        fails("not_found", () -> extensions.playlist(EXT, "gone", null));
        fails("invalid_request", () -> extensions.playlist(EXT, "mix", "not a number"));
        fails(MusicException.UNSUPPORTED, () -> extensions.lyrics(EXT, Track.wanted("First Light", "")));
        for (String code : new String[]{"rate_limited", "internal", MusicException.UNSUPPORTED}) {
            provider.answers.put("info", "{\"error\":{\"code\":\"" + code + "\",\"message\":\"Told by the extension.\"}}");
            eq("Told by the extension.", fails(code, () -> extensions.info(EXT)).getMessage());
        }
        // Codes that mean something else in the app, unknown ones, and none at all.
        for (String error : new String[]{"{\"code\":\"changed\"}", "{\"code\":\"signed_out\"}", "{\"code\":\"storage\",\"message\":7}", "{\"code\":\"quite new\"}", "{}", "\"no\"", "[]"}) {
            provider.answers.put("info", "{\"error\":" + error + ",\"name\":\"ignored\"}");
            eq("The extension couldn't do this.", fails("internal", () -> extensions.info(EXT)).getMessage());
        }
        provider.answers.put("info", "{\"error\":{\"code\":\"internal\",\"message\":\"\\u202eLong\\n" + "x".repeat(5000) + "\"}}");
        MusicException e = null;
        try {
            extensions.info(EXT);
        } catch (MusicException caught) {
            e = caught;
        }
        yes(e.getMessage().startsWith("Long x") && e.getMessage().length() <= 300);
        provider.answers.put("info", "{\"error\":null,\"name\":\"Fine\"}");
        eq("Fine", extensions.info(EXT).name);
    }

    void unreadableAnswersAreRefused() throws Exception {
        Broken b = broken();
        String deep = "[".repeat(5000) + "]".repeat(5000);
        for (String text : new String[]{"", "no JSON", "[]", "7", "null", "{\"v\":1", "{'v':1}", "{\"v\":1} {}", "{\"tracks\":" + deep + "}",
                "{\"name\":\"" + "x".repeat(Extensions.MAX_REPLY) + "\"}"}) {
            b.answer = () -> Broken.json(text);
            fails(MusicException.BAD_RESPONSE, () -> extensions.info(EXT));
        }
        b.answer = () -> {
            Bundle other = new Bundle();
            other.putInt("json", 1);
            return other;
        };
        fails(MusicException.BAD_RESPONSE, () -> extensions.info(EXT));
        b.answer = Bundle::new;
        fails(MusicException.BAD_RESPONSE, () -> extensions.info(EXT));
        b.answer = () -> null;
        fails(MusicException.UNSUPPORTED, () -> extensions.info(EXT));

        ext.extension(AUTHORITY, new SampleProvider() {
            @Override
            public Bundle call(String method, String arg, Bundle extras) {
                return Broken.json("{\"status\":\"maybe\"}");
            }
        });
        fails(MusicException.BAD_RESPONSE, () -> extensions.check(EXT));
        eq(Extension.State.PAIRED, only().state);
    }

    void aCrashOfTheExtensionIsOnlyAnError() throws Exception {
        Broken b = broken();
        b.answer = () -> {
            throw new IllegalStateException("inside of the extension");
        };
        no(fails(MusicException.BAD_RESPONSE, () -> extensions.info(EXT)).getMessage().contains("inside"));
        b.answer = () -> {
            throw new SecurityException();
        };
        fails(MusicException.NOT_PAIRED, () -> extensions.info(EXT));
        b.answer = () -> {
            throw new UnsupportedOperationException();
        };
        fails(MusicException.UNSUPPORTED, () -> extensions.info(EXT));
        b.answer = () -> Broken.json("{\"name\":\"Back\"}");
        eq("Back", extensions.info(EXT).name);
    }

    void slowExtensionsDontHoldUpTheApp() throws Exception {
        Broken b = broken();
        CountDownLatch open = new CountDownLatch(1);
        b.answer = () -> late(open);
        long start = System.nanoTime();
        fails(MusicException.TIMEOUT, () -> extensions.info(EXT));
        between(0.15, 5, (System.nanoTime() - start) / 1e9);

        // Calls that hang aren't piled up without end, and other extensions still work.
        Extensions quick = new Extensions(app, 1);
        int calls = ext.calls + Extensions.MAX_CALLS;
        for (int i = 0; i < Extensions.MAX_CALLS; i++) fails(MusicException.TIMEOUT, () -> quick.info(EXT));
        for (int i = 0; i < 200 && ext.calls < calls; i++) Thread.sleep(10);
        fails(MusicException.BUSY, () -> quick.info(EXT));
        Thread.sleep(50);
        eq(calls, ext.calls);
        device.install("com.example.other", "Other", "o").extension("com.example.other.music", new Scripted());
        Extension other = extensions.list().get(0);
        eq(Extension.State.WAITING, extensions.pair(other.packageName, other.fingerprint).state);

        open.countDown();
        for (int i = 0; ; i++) {
            try {
                eq("Late", extensions.info(EXT).name);
                break;
            } catch (MusicException e) {
                if (i == 100) throw e;
                Thread.sleep(20);
            }
        }

        CountDownLatch never = new CountDownLatch(1);
        b.answer = () -> late(never);
        Thread.currentThread().interrupt();
        fails(MusicException.CANCELLED, () -> extensions.info(EXT));
        yes(Thread.interrupted());
        never.countDown();
    }

    private static Bundle late(CountDownLatch open) {
        try {
            open.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        return Broken.json("{\"name\":\"Late\"}");
    }

    void damagedPinsMeanNotPaired() throws Exception {
        paired();
        Disk.write(new File(dir, APP + "/extensions.json"), utf8("{\"paired\":[{\"package\":\"" + EXT));
        extensions = new Extensions(app);
        eq(Extension.State.AVAILABLE, only().state);
        fails(MusicException.NOT_PAIRED, () -> extensions.info(EXT));
        eq(Extension.State.PAIRED, extensions.pair(EXT, only().fingerprint).state);
    }

    void aFullDiskPairsNothing() throws Exception {
        installed();
        String fingerprint = only().fingerprint;
        yes(new File(dir, APP).createNewFile());
        fails(MusicException.STORAGE, () -> extensions.pair(EXT, fingerprint));
        eq(Extension.State.AVAILABLE, only().state);
        eq(0, ext.calls);
    }

    /** Whoever builds an extension from the document gets the code that these tests run. */
    void theDocumentShowsTheTestedSample() throws Exception {
        String document = text(new File(core, "EXTENSIONS.md"));
        for (String name : new String[]{"MarkerService", "SampleProvider", "Approvals"})
            yes(document.contains("```java\n" + text(new File(core, "test/sample/com/example/extension/" + name + ".java")) + "```"));
    }
}
