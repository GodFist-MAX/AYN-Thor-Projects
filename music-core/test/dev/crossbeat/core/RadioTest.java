package dev.crossbeat.core;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;

final class RadioTest extends Test {
    private static final long DAY = 24L * 60 * 60 * 1000, NOW = 20_000 * DAY;
    private static int ids;

    /** A liked video with this song. */
    private static TikTokItem like(String title, String artist, int daysAgo) {
        return new TikTokItem(TikTokLink.parse("https://www.tiktok.com/@a/video/" + (7_400_000_000L + ids++)))
                .withSong(title, artist, TikTokItem.BY_USER).withDates(NOW - daysAgo * DAY, 0, 0);
    }

    private static TikTokItem dance(String title, String artist, int daysAgo, boolean ai) {
        return like(title, artist, daysAgo).withText("dance", Collections.emptyList(), ai);
    }

    private static Map<String, Song> byTitle(TikTokItem... items) {
        Map<String, Song> m = new HashMap<>();
        for (Song s : Radio.songs(Arrays.asList(items), NOW)) m.put(s.title, s);
        return m;
    }

    private static String titles(List<Song> songs) {
        StringBuilder b = new StringBuilder();
        for (Song s : songs) b.append(b.length() == 0 ? "" : " ").append(s.title);
        return b.toString();
    }

    void spellingsOfASongAreOne() {
        String key = Song.key("Made Up Song", "The Nobodies");
        for (String[] s : new String[][]{{"made up song", "the nobodies"}, {"Made Up Song (Official Video)", "Nobodies"}, {"Made Up Song [Official Music Video] [4K]", "THE NOBODIES"},
                {"Made Up Song (feat. Someone)", "The Nobodies"}, {"Made Up Song", "The Nobodies feat. Someone"}, {"Made Up Song ft. Someone", "The Nobodies"}, {"  Made-Up  Song! ", "The Nobodies"},
                {"Made Up Song - Official Audio", "The Nobodies"}, {"Made Up Song - 2011 Remaster", "The Nobodies"}, {"Made Up Song (Lyric Video)", "The Nobodies"}, {"Mádé Ùp Söng", "The Nobodies"},
                {"Made Up Song | Visualizer", "The Nobodies"}, {"Made Up Song (with Someone)", "The Nobodies"}}) eq(key, Song.key(s[0], s[1]));
        for (String[] s : new String[][]{{"Made Up Song (Remix)", "The Nobodies"}, {"Made Up Song (Live)", "The Nobodies"}, {"Made Up Song - Sped Up", "The Nobodies"}, {"Made Up Song (Acoustic)", "The Nobodies"},
                {"Made Up Song 2", "The Nobodies"}, {"Made Up Song", "Somebody Else"}, {"Made Up", "The Nobodies"}, {"Made Up Song (Part One)", "The Nobodies"}}) no(key.equals(Song.key(s[0], s[1])));
    }

    void songsWithoutLatinLettersStayApart() {
        no(Song.key("が", "x").equals(Song.key("か", "x")));
        no(Song.key("Й", "x").equals(Song.key("И", "x")));
        no(Song.key("노래", "x").equals(Song.key("사랑", "x")));
        no(Song.key("???", "x").equals(Song.key("!!!", "x")));
        eq(Song.key("ｆｕｌｌ ｗｉｄｔｈ", "x"), Song.key("Full Width", "x"));
        eq(Song.key("노래", "x"), Song.key("노래", "x"));
        eq("|", Song.key(null, null));
        eq("little feat|song", Song.key("Song", "Little Feat"));
    }

    void onlyIdentifiedVideosPlay() {
        TikTokItem unknown = new TikTokItem(TikTokLink.parse("https://www.tiktok.com/@a/video/7499999999999")).withDates(NOW, 0, 0);
        eq("Known", titles(Radio.songs(Arrays.asList(unknown, like("Known", "A", 1)), NOW)));
        eq(0, Radio.songs(Collections.singletonList(unknown), NOW).size());
        eq(0, Radio.queue(Collections.singletonList(unknown), Collections.emptyList(), Collections.emptyList(), 10, new Random(1)).size());
    }

    void repeatedAndRecentLikesWeighMore() {
        Map<String, Song> s = byTitle(like("Once", "A", 10), like("Twice", "B", 10), like("twice", "b", 12), like("Old", "C", 900), like("New", "D", 0));
        eq(2, s.get("Twice").likes);
        eq(2, s.get("Twice").items.size());
        yes(s.get("Twice").weight > 1.5 * s.get("Once").weight);
        yes(s.get("New").weight > s.get("Once").weight && s.get("Once").weight > s.get("Old").weight);
        between(0.24, 0.27, s.get("Old").weight);
        between(0.99, 1.01, s.get("New").weight);
        eq(NOW - 10 * DAY, s.get("Twice").lastLikedAt);
        TikTokItem both = like("Both", "E", 0);
        between(1.49, 1.51, byTitle(both.withDates(both.likedAt, both.likedAt, 0)).get("Both").weight);
        // Without a date it still counts a little.
        between(0.24, 0.27, byTitle(like("No Date", "F", 0).withDates(TikTokItem.NO_DATE, 0, 0)).get("No Date").weight);
    }

    void dancingIsBoosted() {
        Map<String, Song> s = byTitle(like("Plain", "A", 0), dance("Dance", "B", 0, false), dance("Ai", "C", 0, true));
        between(Radio.DANCE_BOOST - 0.01, Radio.DANCE_BOOST + 0.01, s.get("Dance").weight / s.get("Plain").weight);
        between(Radio.AI_DANCE_BOOST - 0.01, Radio.AI_DANCE_BOOST + 0.01, s.get("Ai").weight / s.get("Plain").weight);
        eq(Category.DANCE, s.get("Dance").category);
        eq(Category.AI_DANCE, s.get("Ai").category);
        // One dance video among others is enough for the song.
        eq(Category.DANCE, byTitle(like("Mixed", "A", 0), dance("Mixed", "A", 5, false)).get("Mixed").category);
        eq("Ai Dance Plain", titles(Radio.songs(Arrays.asList(like("Plain", "A", 0), dance("Dance", "B", 0, false), dance("Ai", "C", 0, true)), NOW)));
    }

    void oneSongCantCrowdOutTheRest() {
        List<TikTokItem> items = new ArrayList<>();
        for (int i = 0; i < 500; i++) items.add(like("Loved", "A", 0));
        yes(Radio.songs(items, NOW).get(0).weight < 10);
    }

    void heavierSongsComeFirstMoreOften() {
        List<Song> songs = Radio.songs(Arrays.asList(like("Plain", "A", 0), dance("Dance", "B", 0, false), dance("Ai", "C", 0, true), like("Old", "D", 2000)), NOW);
        Map<String, Integer> first = new HashMap<>();
        Random random = new Random(42);
        int runs = 20_000;
        for (int i = 0; i < runs; i++) first.merge(Radio.order(songs, Collections.emptyList(), 4, random).get(0).title, 1, Integer::sum);
        // Each comes first as often as its share of all weight: 1, 1.5, 2, and 0.25 of 4.75.
        between(0.40, 0.44, first.get("Ai") / (double) runs);
        between(0.30, 0.33, first.get("Dance") / (double) runs);
        between(0.19, 0.23, first.get("Plain") / (double) runs);
        between(0.04, 0.07, first.get("Old") / (double) runs);
    }

    void nothingRepeats() {
        List<TikTokItem> items = new ArrayList<>();
        for (int i = 0; i < 100; i++) items.add(like("Song " + i % 40, "Artist " + i % 40, i));
        List<Song> songs = Radio.songs(items, NOW);
        eq(40, songs.size());
        List<Song> order = Radio.order(songs, Collections.emptyList(), 1000, new Random(3));
        eq(40, order.size());
        eq(40, new HashSet<>(order).size());
        List<Song> doubled = new ArrayList<>(songs);
        doubled.addAll(songs);
        eq(40, Radio.order(doubled, Collections.emptyList(), 1000, new Random(3)).size());
        eq(10, Radio.order(songs, Collections.emptyList(), 10, new Random(3)).size());
        eq(0, Radio.order(songs, Collections.emptyList(), 0, new Random(3)).size());
    }

    void theSameSeedGivesTheSameOrder() {
        List<TikTokItem> items = new ArrayList<>();
        for (int i = 0; i < 50; i++) items.add(like("Song " + i, "Artist " + i, i));
        List<Song> songs = Radio.songs(items, NOW);
        eq(titles(Radio.order(songs, Collections.emptyList(), 50, new Random(9))), titles(Radio.order(songs, Collections.emptyList(), 50, new Random(9))));
        no(titles(Radio.order(songs, Collections.emptyList(), 50, new Random(9))).equals(titles(Radio.order(songs, Collections.emptyList(), 50, new Random(10)))));
    }

    void songsThatJustPlayedComeLast() {
        List<Song> songs = Radio.songs(Arrays.asList(dance("Latest", "A", 0, true), dance("Before", "B", 0, true), dance("Earlier", "C", 0, true), like("Old", "D", 3000), like("Older", "E", 4000)), NOW);
        List<String> recent = Arrays.asList(Song.key("latest", "a"), Song.key("Before", "B"), Song.key("Gone", "Z"), Song.key("Earlier", "C"));
        for (int seed = 0; seed < 50; seed++) {
            String order = titles(Radio.order(songs, recent, 5, new Random(seed)));
            yes(order.endsWith(" Earlier Before Latest"));
        }
        // With nothing else to play they still come.
        eq("Before Latest", titles(Radio.order(songs.subList(0, 0).isEmpty() ? Radio.songs(Arrays.asList(like("Latest", "A", 0), like("Before", "B", 0)), NOW) : songs, recent, 5, new Random(1))));
    }

    void artistsAreSpread() {
        List<TikTokItem> items = new ArrayList<>();
        for (int i = 0; i < 10; i++) items.add(like("A" + i, "Same Artist feat. Guest " + i, 0));
        for (int i = 0; i < 12; i++) items.add(like("B" + i, "Artist " + i, 0));
        List<Song> songs = Radio.songs(items, NOW);
        for (int seed = 0; seed < 50; seed++) {
            List<Song> order = Radio.order(songs, Collections.emptyList(), 100, new Random(seed));
            eq(22, order.size());
            int doubles = 0;
            for (int i = 1; i < order.size(); i++) if (order.get(i).title.charAt(0) == 'A' && order.get(i - 1).title.charAt(0) == 'A') doubles++;
            between(0, 3, doubles);
        }
        // Unknown artists aren't one and the same.
        eq(3, Radio.order(Radio.songs(Arrays.asList(like("X", "", 0), like("Y", "", 0), like("Z", "", 0)), NOW), Collections.emptyList(), 3, new Random(1)).size());
    }

    void songsOnTheDevicePlayFromThere() {
        List<Track> library = Arrays.asList(Track.local(1, "Made Up Song", "The Nobodies", "", 1), Track.local(2, "Made Up Song", "Another", "", 1),
                Track.local(3, "Duet (Official Audio)", "First & Second", "", 1), Track.local(4, "Alone", "Whoever", "", 1));
        List<Song> songs = Radio.songs(Arrays.asList(like("made up song", "nobodies", 1), like("Duet", "Second", 2), like("Alone", "", 3), like("Made Up Song", "", 4),
                like("Alone", "Not Whoever Else", 5), like("Missing", "Nobody", 6)), NOW);
        songs.sort((a, b) -> Long.compare(b.lastLikedAt, a.lastLikedAt));
        List<Track> tracks = Radio.tracks(songs, library);
        eq("1 3 4", tracks.get(0).id + " " + tracks.get(1).id + " " + tracks.get(2).id);
        // Two files have this title, and nobody said which artist is meant.
        yes(tracks.get(3).isYouTube());
        eq(4L, tracks.get(4).mediaStoreId());
        eq(Track.wanted("Missing", "Nobody"), tracks.get(5));
    }

    void theQueueIsReadyToPlay() {
        List<Track> q = Radio.queue(Arrays.asList(like("One", "A", 1), like("Two", "B", 2)), Collections.singletonList(Track.local(7, "One", "A", "", 1)),
                Collections.singletonList(Song.key("One", "A")), 10, new Random(1));
        eq(2, q.size());
        eq("Two", q.get(0).title);
        eq("local:7", q.get(1).key());
    }

    void playedSongsAreRemembered() throws Exception {
        File f = new File(dir, "played.json");
        PlayHistory h = new PlayHistory(f);
        eq(Collections.emptyList(), h.songs());
        h.add(Track.local(1, "One", "A", "", 1));
        h.add(Track.wanted("Two", "B"));
        h.add(Track.local(1, "One (Official Video)", "A", "", 1));
        eq(Arrays.asList(Song.key("One", "A"), Song.key("Two", "B")), h.songs());
        eq(h.songs(), new PlayHistory(f).songs());
        for (int i = 0; i < PlayHistory.MAX + 50; i++) h.add(Track.wanted("Song " + i, "A"));
        eq(PlayHistory.MAX, new PlayHistory(f).songs().size());
        eq(Song.key("Song " + (PlayHistory.MAX + 49), "A"), h.songs().get(0));
        h.clear();
        eq(0, new PlayHistory(f).songs().size());
        Files.write(f.toPath(), utf8("[1,null,\"a|b\",{"));
        eq(0, new PlayHistory(f).songs().size());
        Files.write(f.toPath(), utf8("[1,null,\"a|b\"]"));
        eq(Collections.singletonList("a|b"), new PlayHistory(f).songs());
    }
}
