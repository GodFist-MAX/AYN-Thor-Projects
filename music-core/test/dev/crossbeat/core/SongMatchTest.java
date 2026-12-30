package dev.crossbeat.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Which search result becomes the video for a song. */
final class SongMatchTest extends Test {
    private static final String TITLE = "First Light", ARTIST = "The Samples";

    /** @param text the video's title, and after a slash its channel */
    private static YouTubeVideo video(String text) {
        return video(text, false, true, 200);
    }

    private static YouTubeVideo video(String text, boolean licensed, boolean embeddable, int seconds) {
        String[] parts = text.split(" / ");
        Track t = Track.youtube(Integer.toHexString(text.hashCode() & 0xffff | 0x10000) + "aaaaaa", parts[0], SongMatch.artist(parts[1]), seconds * 1000L, null);
        return new YouTubeVideo(t, parts[1], false, embeddable, false, licensed);
    }

    private static String best(String title, String artist, YouTubeVideo... videos) {
        YouTubeVideo v = SongMatch.best(Arrays.asList(videos), title, artist);
        return v == null ? null : v.track.title + " / " + v.channel;
    }

    private static String best(String title, String artist, String... videos) {
        List<YouTubeVideo> all = new ArrayList<>();
        for (String v : videos) all.add(video(v));
        return best(title, artist, all.toArray(new YouTubeVideo[0]));
    }

    void theArtistsOwnChannelsWin() {
        String fan = "The Samples - First Light (Lyrics) / Lyrics Land";
        for (String own : new String[]{"First Light / The Samples - Topic", "The Samples - First Light (Official Video) / TheSamplesVEVO",
                "First Light / The Samples", "First Light (Official Audio) / Samples Official", "first light / THE SAMPLES Music Channel"})
            eq(own, best(TITLE, ARTIST, fan, "Someone - First Light / Someone - Topic", own));
        eq(fan, best(TITLE, ARTIST, "The Samples - Second Wind / The Samples", fan));
    }

    void withoutTheArtistItsAnotherSong() {
        eq(null, best(TITLE, ARTIST, "First Light / Someone Else", "Someone - First Light / Someone - Topic", "The Samples - Second Wind / The Samples - Topic"));
        eq(null, best(TITLE, ARTIST, new YouTubeVideo[0]));
        // The user may not know who it's by.
        eq("First Light / Someone Else", best(TITLE, "", "Second Wind / Someone", "First Light / Someone Else"));
    }

    void otherPeoplesRecordingsNeverCount() {
        for (String word : new String[]{"Cover", "karaoke version", "Piano Version", "Reaction!", "Drum Cover by Someone", "1 Hour", "teaser", "\u6b4c\u3063\u3066\u307f\u305f"})
            eq(null, best(TITLE, ARTIST, "The Samples - First Light (" + word + ") / Someone"));
        eq(null, best(TITLE, ARTIST, "The Samples - First Light / Karaoke Kingdom"));
        // Unless the song or its artist is called that.
        eq("Karaoke Night / The Covers - Topic", best("Karaoke Night", "The Covers", "Karaoke Night / The Covers - Topic"));
    }

    void otherVersionsAreForWhenThereIsNothingElse() {
        String live = "The Samples - First Light (Live) / The Samples", fan = "The Samples - First Light / A fan";
        eq(live, best(TITLE, ARTIST, live));
        eq(fan, best(TITLE, ARTIST, "The Samples - First Light (sped up) / Someone", fan));
        eq("First Light / The Samples - Topic", best(TITLE, ARTIST, live, "First Light / The Samples - Topic"));
        eq("Live Wire / The Samples - Topic", best("Live Wire", ARTIST, "The Samples - Live Wire (Lyrics) / A fan", "Live Wire / The Samples - Topic"));
        // Someone who wants the remix gets it.
        eq("The Samples - First Light (Night Remix) / The Samples", best("First Light (Night Remix)", ARTIST,
                "First Light / The Samples - Topic", "The Samples - First Light (Night Remix) / The Samples"));
        eq(null, best("First Light (Night Remix)", ARTIST, "First Light / The Samples - Topic"));
    }

    void lengthAndEmbeddingCount() {
        YouTubeVideo hour = video("First Light / The Samples - Topic", true, true, 3600), clip = video("First Light / The Samples", true, true, 20);
        YouTubeVideo fan = video("The Samples - First Light / A fan"), live = video("The Samples - First Light / A second fan", false, true, 0);
        eq("The Samples - First Light / A fan", best(TITLE, ARTIST, clip, fan));
        eq("First Light / The Samples - Topic", best(TITLE, ARTIST, fan, hour));
        eq("The Samples - First Light / A second fan", best(TITLE, ARTIST, live, fan));
        YouTubeVideo elsewhere = video("First Light / The Samples - Topic", true, false, 200), vevo = video("The Samples - First Light / TheSamplesVEVO", true, true, 200);
        eq("The Samples - First Light / TheSamplesVEVO", best(TITLE, ARTIST, elsewhere, vevo));
        eq("First Light / The Samples - Topic", best(TITLE, ARTIST, fan, elsewhere));
    }

    void namesAreComparedLoosely() {
        eq("Beyond\u00e9e & Bob - Hey, You! (Official Video) / BeyondeeVEVO",
                best("Hey You", "Beyondee feat. Bob", "Beyond\u00e9e & Bob - Hey, You! (Official Video) / BeyondeeVEVO"));
        eq("HEY YOU / Ann Example - Topic", best("Hey You (feat. Bob)", "Bob, Ann Example", "HEY YOU / Ann Example - Topic"));
        // Words that are only part of others don't count.
        eq(null, best("Ray", "Bo", "Bob - X-Rays / Bobby"));
        String own = "\u30b5\u30f3\u30d7\u30eb\u30ba\u300c\u898b\u672c\u306e\u6b4c\u300dOfficial Music Video / \u30b5\u30f3\u30d7\u30eb\u30ba";
        eq(own, best("\u898b\u672c\u306e\u6b4c", "\u30b5\u30f3\u30d7\u30eb\u30ba", "\u898b\u672c\u306e\u6b4c \u6b4c\u3063\u3066\u307f\u305f / \u8ab0\u304b", own));
    }

    void officialMeansItComesFromTheArtist() {
        yes(SongMatch.official("The Samples - Topic", "First Light", "", false));
        yes(SongMatch.official("TheSamplesVEVO", "The Samples - First Light", "", false));
        yes(SongMatch.official("The Samples Official", "The Samples - First Light", "", false));
        yes(SongMatch.official("Bob", "Ann & Bob - Hey You", "", false));
        yes(SongMatch.official("The Samples", "First Light", "samples first light", true));
        no(SongMatch.official("The Samples", "First Light", "samples first light", false));
        no(SongMatch.official("A fan", "The Samples - First Light", "samples first light", true));
        no(SongMatch.official("Official Music", "Official - First Light", "", false));
        no(SongMatch.official("Topic", "First Light", "", false));
        no(SongMatch.official("", "", "", true));
        eq("The Samples", SongMatch.artist("The Samples - Topic"));
        eq("Topic", SongMatch.artist("Topic"));
    }
}
