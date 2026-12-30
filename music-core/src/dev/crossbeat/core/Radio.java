package dev.crossbeat.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Makes a radio queue from the songs in the user's likes. Songs that were liked more than once or lately come up
 * more often, dancing and AI dancing get a boost, and nothing repeats while there is something else to play.
 * Items without a known song are left for the user to review.
 */
public final class Radio {
    static final double DANCE_BOOST = 1.5, AI_DANCE_BOOST = 2;
    /** After this long a like counts half as much, but never less than the floor. */
    private static final double HALF_LIFE_MS = 90.0 * 24 * 60 * 60 * 1000, FLOOR = 0.25;
    /** One song with very many likes shouldn't push out all others. */
    private static final double MOST = 8;
    /** How far ahead to look for another artist. */
    private static final int LOOK_AHEAD = 50;

    private Radio() {
    }

    /**
     * A radio queue in one call: {@link #songs}, {@link #order}, and {@link #tracks}.
     *
     * @param library the songs on the device, from {@link Track#local}. A liked song that is there plays from there.
     * @param recent  what played lately, from {@link PlayHistory#songs}
     */
    public static List<Track> queue(List<TikTokItem> items, List<Track> library, List<String> recent, int max, Random random) {
        return tracks(order(songs(items, System.currentTimeMillis()), recent, max, random), library);
    }

    /** The songs in these items, each once with its weight, heaviest first. */
    public static List<Song> songs(List<TikTokItem> items, long now) {
        Map<String, List<TikTokItem>> bySong = new LinkedHashMap<>();
        for (TikTokItem i : items) {
            if (i.isIdentified()) bySong.computeIfAbsent(Song.key(i.title, i.artist), k -> new ArrayList<>()).add(i);
        }
        List<Song> out = new ArrayList<>(bySong.size());
        for (Map.Entry<String, List<TikTokItem>> e : bySong.entrySet()) {
            List<TikTokItem> same = e.getValue();
            same.sort(Comparator.comparingLong(TikTokItem::lastDate).reversed());
            double weight = 0;
            Category category = Category.SONG;
            List<String> keys = new ArrayList<>(same.size());
            for (TikTokItem i : same) {
                double age = Math.max(0, now - i.lastDate());
                double like = FLOOR + (1 - FLOOR) * Math.pow(0.5, age / HALF_LIFE_MS);
                // Liked and saved to favorites as well counts more than either.
                weight += i.likedAt != 0 && i.favoritedAt != 0 ? like * 1.5 : like;
                if (i.category() == Category.AI_DANCE || i.category() == Category.DANCE && category == Category.SONG) category = i.category();
                keys.add(i.key);
            }
            weight = Math.min(weight, MOST) * (category == Category.AI_DANCE ? AI_DANCE_BOOST : category == Category.DANCE ? DANCE_BOOST : 1);
            TikTokItem latest = same.get(0);
            out.add(new Song(e.getKey(), latest.title, latest.artist, category, same.size(), latest.lastDate(), weight, keys));
        }
        out.sort(Comparator.comparingDouble((Song s) -> s.weight).thenComparingLong(s -> s.lastLikedAt).reversed().thenComparing(s -> s.key));
        return out;
    }

    /**
     * Draws up to max songs in random order, by weight. Each comes once, the same artist doesn't come twice in a
     * row when it can be helped, and recent songs come last, the longest ago first.
     *
     * @param recent song keys, latest first
     * @param random with a seed the order is always the same
     */
    public static List<Song> order(List<Song> songs, List<String> recent, int max, Random random) {
        Map<String, Integer> lately = new HashMap<>();
        for (int i = 0; i < recent.size(); i++) lately.putIfAbsent(recent.get(i), i);
        List<Song> fresh = new ArrayList<>(), heard = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        // A song with twice the weight comes first twice as often: the smallest of -ln(random) / weight wins.
        Map<Song, Double> draw = new IdentityHashMap<>();
        for (Song s : songs) {
            if (!seen.add(s.key)) continue;
            draw.put(s, -Math.log(1 - random.nextDouble()) / Math.max(s.weight, 1e-9));
            (lately.containsKey(s.key) ? heard : fresh).add(s);
        }
        fresh.sort(Comparator.comparingDouble(draw::get));
        heard.sort(Comparator.comparingInt((Song s) -> lately.get(s.key)).reversed());
        List<Song> out = new ArrayList<>();
        spread(fresh, out, max);
        spread(heard, out, max);
        return out;
    }

    /** Moves songs over in their order, except that one by another artist goes before a second one by the same. */
    private static void spread(List<Song> from, List<Song> to, int max) {
        List<Song> rest = new ArrayList<>(from.subList(0, (int) Math.min(from.size(), (long) max + LOOK_AHEAD)));
        while (to.size() < max && !rest.isEmpty()) {
            String last = to.isEmpty() ? "" : Song.plainArtist(to.get(to.size() - 1).artist);
            int pick = 0;
            if (!last.isEmpty()) {
                for (int i = 0; i < Math.min(rest.size(), LOOK_AHEAD); i++) {
                    if (last.equals(Song.plainArtist(rest.get(i).artist))) continue;
                    pick = i;
                    break;
                }
            }
            to.add(rest.remove(pick));
        }
    }

    /**
     * The songs as tracks to queue, one for each and in the same order: the file from the library where there is
     * one, else {@link Track#wanted}. Pass all songs at once, because each call goes through the whole library.
     */
    public static List<Track> tracks(List<Song> songs, List<Track> library) {
        Map<String, List<Track>> byTitle = new HashMap<>();
        for (Track t : library) byTitle.computeIfAbsent(Song.plainTitle(t.title), k -> new ArrayList<>()).add(t);
        List<Track> out = new ArrayList<>(songs.size());
        for (Song s : songs) {
            Track t = match(Song.plainArtist(s.artist), byTitle.get(Song.plainTitle(s.title)));
            out.add(t != null ? t : Track.wanted(s.title, s.artist));
        }
        return out;
    }

    /** The track by this artist. One of several artists will do, and without an artist the only track with the title. */
    private static Track match(String artist, List<Track> sameTitle) {
        if (sameTitle == null) return null;
        if (artist.isEmpty()) return sameTitle.size() == 1 ? sameTitle.get(0) : null;
        for (Track t : sameTitle) if (Song.plainArtist(t.artist).equals(artist)) return t;
        for (Track t : sameTitle) {
            String other = Words.plain(t.artist);
            if (Words.contains(other, artist) || Words.contains(artist, other)) return t;
        }
        return null;
    }
}
