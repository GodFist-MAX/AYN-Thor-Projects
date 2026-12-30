package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** A song from the user's likes, with every liked video that uses it. */
public final class Song {
    /** The same for every spelling of the song that {@link #key(String, String)} treats as one. */
    public final String key;
    /** As the latest like has them. */
    public final String title, artist;
    /** {@link Category#AI_DANCE}, {@link Category#DANCE}, or {@link Category#SONG} when any of its videos is one. */
    public final Category category;
    /** The liked videos with this song. */
    public final int likes;
    public final long lastLikedAt;
    /** How often the radio plays it compared to others: more for repeated and recent likes, and for dancing. */
    public final double weight;
    /** Keys of its items in the {@link TikTokStore}, latest first. */
    public final List<String> items;

    Song(String key, String title, String artist, Category category, int likes, long lastLikedAt, double weight, List<String> items) {
        this.key = key;
        this.title = title;
        this.artist = artist;
        this.category = category;
        this.likes = likes;
        this.lastLikedAt = lastLikedAt;
        this.weight = weight;
        this.items = Collections.unmodifiableList(items);
    }

    /**
     * Tells whether two titles and artists are the same song: case, accents, punctuation, and additions such as
     * "(Official Video)" or "feat. …" don't count.
     */
    public static String key(String title, String artist) {
        return plain(artist) + "|" + plain(title);
    }

    static String plain(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); ) {
            int c = n.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isLetterOrDigit(c)) b.appendCodePoint(c);
            else if (Character.getType(c) != Character.NON_SPACING_MARK && b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
        }
        return b.toString().trim();
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "key", key);
        Json.put(o, "title", title);
        Json.put(o, "artist", artist);
        Json.put(o, "category", category.json());
        Json.put(o, "likes", likes);
        Json.put(o, "lastLikedAt", lastLikedAt);
        Json.put(o, "weight", weight);
        Json.put(o, "items", new JSONArray(items));
        return o;
    }
}
