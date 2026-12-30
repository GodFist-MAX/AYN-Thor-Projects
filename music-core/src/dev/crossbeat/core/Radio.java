package dev.crossbeat.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Makes a radio queue from the songs in the user's likes. Songs that were liked more than once or lately come up
 * more often, dancing and AI dancing get a boost, and nothing repeats while there is something else to play.
 * Items without a known song are left for the user to review.
 */
public final class Radio {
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
        return new ArrayList<>();
    }

    /**
     * Draws up to max songs in random order, by weight. Each comes once, the same artist doesn't come twice in a
     * row when it can be helped, and recent songs come last, the longest ago first.
     *
     * @param recent song keys, latest first
     * @param random with a seed the order is always the same
     */
    public static List<Song> order(List<Song> songs, List<String> recent, int max, Random random) {
        return new ArrayList<>();
    }

    /** The songs as tracks to queue: the file from the library where there is one, else {@link Track#wanted}. */
    public static List<Track> tracks(List<Song> songs, List<Track> library) {
        return new ArrayList<>();
    }
}
