package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class TrackTest extends Test {
    private static final String VIDEO = "abcDEF_-123";

    private static Track again(Track t) throws Exception {
        return Track.fromJson(new JSONObject(t.toJson().toString()));
    }

    void everyFieldSurvivesJson() throws Exception {
        Track t = new Track("x/1 é", "Tïtle \"quoted\" \\ 歌 \uD83C\uDFB5", "Artist", "Album", 215_000, "USABC2400001",
                "https://img.example/a.jpg?size=2", Track.SOUNDCLOUD, "https://audio.example/1.mp3", VIDEO);
        JSONObject o = t.toJson();
        eq(10, o.length());
        for (String key : Arrays.asList("id", "title", "artist", "album", "durationMs", "isrc", "artworkUrl", "source", "uri", "youtubeVideoId")) no(o.isNull(key));
        eq(t, again(t));
        eq(215_000L, again(t).durationMs);
        eq("Tïtle \"quoted\" \\ 歌 \uD83C\uDFB5", again(t).title);
    }

    void unknownFieldsAreJsonNulls() throws Exception {
        JSONObject o = Track.local(42, "A", "B", null, 1).toJson();
        for (String key : Arrays.asList("isrc", "artworkUrl", "youtubeVideoId")) yes(o.has(key) && o.isNull(key));
        eq("", o.getString("album"));
        eq("local", o.getString("source"));
        eq("content://media/external/audio/media/42", o.getString("uri"));
    }

    void optionalFieldsMayBeAbsentOrNull() throws Exception {
        Track absent = Track.fromJson(new JSONObject("{\"id\":\"1\",\"source\":\"youtube\"}"));
        Track nulls = Track.fromJson(new JSONObject("{\"id\":\"1\",\"source\":\"youtube\",\"title\":null,\"artist\":null,\"album\":null,"
                + "\"durationMs\":null,\"isrc\":null,\"artworkUrl\":null,\"uri\":null,\"youtubeVideoId\":null}"));
        eq(absent, nulls);
        eq("", nulls.title);
        eq(0L, nulls.durationMs);
        eq(null, nulls.isrc);
    }

    void wrongTypesCountAsAbsent() throws Exception {
        Track t = Track.fromJson(new JSONObject("{\"id\":7,\"source\":\"local\",\"title\":[1],\"artist\":{\"a\":1},\"album\":5,"
                + "\"durationMs\":\"long\",\"isrc\":true,\"artworkUrl\":3,\"uri\":false,\"youtubeVideoId\":12345678901}"));
        eq("7", t.id);
        eq("", t.title + t.artist + t.album);
        eq(0L, t.durationMs);
        eq(null, t.isrc);
        eq(null, t.uri);
        eq(null, t.youtubeVideoId);
    }

    void unusableTracksAreLeftOut() throws Exception {
        JSONArray a = new JSONArray("[null,5,\"x\",{},{\"id\":\"\",\"source\":\"local\"},{\"id\":\"1\"},{\"id\":\"1\",\"source\":\"elsewhere\"},"
                + "{\"id\":\"1\",\"source\":null},{\"id\":\"ok\",\"source\":\"soundcloud\"},{\"id\":\"ok2\",\"source\":\"local\"}]");
        List<Track> tracks = Track.listFromJson(a, 100);
        eq(2, tracks.size());
        eq("ok", tracks.get(0).id);
        eq(1, Track.listFromJson(a, 1).size());
        eq(Collections.emptyList(), Track.listFromJson(null, 5));
        eq(null, Track.fromJson(null));
        eq(null, Track.fromJson(new JSONObject().put("id", String.join("", Collections.nCopies(600, "x"))).put("source", "local")));
    }

    void valuesAreBounded() throws Exception {
        String longText = String.join("", Collections.nCopies(1000, "ab"));
        Track t = Track.fromJson(new JSONObject().put("id", "1").put("source", "youtube").put("title", longText)
                .put("artist", " a\n\tb\u0000c \u202Ed ").put("durationMs", 1e30).put("artworkUrl", "https://a.example/" + longText + longText));
        eq(500, t.title.length());
        eq("a b c d", t.artist);
        yes(t.durationMs > 0 && t.durationMs <= 7L * 24 * 3600 * 1000);
        eq(null, t.artworkUrl);
        eq(0L, Track.fromJson(new JSONObject("{\"id\":\"1\",\"source\":\"local\",\"durationMs\":-5}")).durationMs);
        // A cut never leaves half of an emoji.
        String emoji = String.join("", Collections.nCopies(400, "\uD83C\uDFB5"));
        eq(500, new Track("1", "x" + emoji, "", "", 0, null, null, Track.LOCAL, null, null).title.length() + 1);
    }

    void onlyHttpsAndContentAddresses() {
        for (String bad : new String[]{"http://a.example/x", "file:///data/data/app/files/secret", "javascript:alert(1)", "data:text/html,x",
                "intent://x#Intent;end", "android.resource://a/b", "https://", "content://", " https://a.example", "https://a.example/a b", "//a.example", ""}) {
            Track t = new Track("1", "", "", "", 0, null, bad, Track.LOCAL, bad, null);
            eq(null, t.uri);
            eq(null, t.artworkUrl);
        }
        eq("HTTPS://A.example/x", new Track("1", "", "", "", 0, null, null, Track.SOUNDCLOUD, "HTTPS://A.example/x", null).uri);
        eq("content://a.b/c", new Track("1", "", "", "", 0, null, null, Track.LOCAL, "content://a.b/c", null).playableUri());
    }

    void keysTellTracksApart() {
        eq("local:42", Track.local(42, "A", "B", "C", 1).key());
        eq("local:42", new Track("42", "", "", "", 0, null, null, Track.LOCAL, "content://media/external_primary/audio/media/42", null).key());
        eq(42L, new Track("42", "", "", "", 0, null, null, Track.LOCAL, null, null).mediaStoreId());
        Track other = new Track("42", "", "", "", 0, null, null, Track.LOCAL, "content://files.example/42", null);
        eq(-1L, other.mediaStoreId());
        eq("local:content://files.example/42", other.key());
        eq("youtube:" + VIDEO, Track.youtube(VIDEO, "A", "B", 0, null).key());
        eq("youtube:" + VIDEO, new Track("list-item-9", "", "", "", 0, null, null, Track.YOUTUBE, null, VIDEO).key());
    }

    void youTubeNeverHasAnAddressToPlay() {
        Track t = new Track("1", "", "", "", 0, null, null, Track.YOUTUBE, "https://audio.example/ripped.mp3", VIDEO);
        eq(null, t.playableUri());
        yes(t.isYouTube());
        eq(null, Track.wanted("A", "B").playableUri());
    }

    void wantedTracksGetTheirVideoLater() throws Exception {
        Track wanted = Track.wanted("Made Up Song", "Nobody");
        eq(null, wanted.youtubeVideoId);
        eq(wanted.key(), Track.wanted("made up song (Official Video)", "NOBODY").key());
        eq(wanted, again(wanted));
        Track found = wanted.withVideo(Track.youtube(VIDEO, "Nobody - Made Up Song [HD]", "NobodyVEVO", 200_000, "https://i.example/1.jpg"));
        eq("Made Up Song", found.title);
        eq("Nobody", found.artist);
        eq(VIDEO, found.youtubeVideoId);
        eq(200_000L, found.durationMs);
        eq("youtube:" + VIDEO, found.key());
    }

    void badTracksThrow() {
        for (Object[] bad : new Object[][]{{null, "local"}, {"", "local"}, {"1", null}, {"1", "other"}}) {
            try {
                new Track((String) bad[0], "", "", "", 0, null, null, (String) bad[1], null, null);
            } catch (IllegalArgumentException e) {
                continue;
            }
            throw new AssertionError(Arrays.toString(bad));
        }
    }

    void playlistsSurviveJson() throws Exception {
        Playlist p = new Playlist("PL_1", "Mix", 12, "https://i.example/p.jpg");
        eq(p, Playlist.fromJson(new JSONObject(p.toJson().toString())));
        Playlist unknown = Playlist.fromJson(new JSONObject("{\"id\":5,\"title\":null}"));
        eq("5", unknown.id);
        eq(-1, unknown.trackCount);
        yes(unknown.toJson().isNull("trackCount"));
        eq(null, Playlist.fromJson(new JSONObject("{\"title\":\"no id\"}")));
        eq(1, Playlist.listFromJson(new JSONArray("[{},{\"id\":\"a\"},{\"id\":\"b\"}]"), 1).size());
    }

    void pagesLoadOneAfterAnother() throws Exception {
        List<String> asked = new ArrayList<>();
        Page.Loader three = token -> {
            asked.add(token);
            int n = token == null ? 0 : Integer.parseInt(token);
            return new Page(Collections.emptyList(), Collections.singletonList(Track.local(n, "", "", "", 0)), n < 2 ? "" + (n + 1) : "");
        };
        Page all = Page.all(three, 100);
        eq(Arrays.asList(null, "1", "2"), asked);
        eq(3, all.tracks.size());
        eq(null, all.nextPageToken);
        Page two = Page.all(three, 2);
        eq(2, two.tracks.size());
        eq("2", two.nextPageToken);
        // A source that repeats a token would otherwise never end.
        eq(2, Page.all(token -> new Page(Collections.emptyList(), Collections.singletonList(Track.local(1, "", "", "", 0)), "same"), 1000).tracks.size());
        eq(3, new JSONObject(all.toJson().toString()).getJSONArray("tracks").length());
    }

    void errorsHaveTheContractsShape() throws Exception {
        JSONObject o = new JSONObject(new MusicException(MusicException.OFFLINE, "No connection.").toJson().toString());
        eq("offline", o.getJSONObject("error").getString("code"));
        eq("No connection.", o.getJSONObject("error").getString("message"));
    }
}
