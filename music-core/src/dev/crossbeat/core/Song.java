package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** A song from the user's likes, with every liked video that uses it. */
public final class Song {
    /** What videos and stores add to a title without making it another song. A remix or a live version is one. */
    private static final String ADDED = "(?:official|video|audio|lyrics?|visuali[sz]er|remaster(?:ed)?|explicit|hd|hq|4k)";
    private static final Pattern IN_BRACKETS = Pattern.compile("(?i)[(\\[](?:\\s*(?:feat|ft|featuring|with|prod)\\b|[^()\\[\\]]*\\b" + ADDED + "\\b)[^()\\[\\]]*[)\\]]");
    private static final Pattern AFTER_DASH = Pattern.compile("(?i)\\s[\\-\u2013|]\\s[^\\-\u2013|]*\\b" + ADDED + "\\b[^\\-\u2013|]*$");
    private static final Pattern FEATURING = Pattern.compile("(?i)\\s(?:feat|ft|featuring)\\b\\.?\\s*\\S.*$");

    /** The same for every spelling of the song that {@link #key(String, String)} treats as one. */
    public final String key;
    /** As the latest like has them. */
    public final String title, artist;
    /** {@link Category#AI_DANCE} or {@link Category#DANCE} when any of its videos is one, else {@link Category#SONG}. */
    public final Category category;
    /** The liked videos with this song. */
    public final int likes;
    /** Or {@link TikTokItem#NO_DATE}. */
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
        return plainArtist(artist) + "|" + plainTitle(title);
    }

    static String plainTitle(String title) {
        return title == null ? "" : orElse(Words.plain(bareTitle(title)), title);
    }

    /** The title as it's written, without the additions. It can be empty. */
    static String bareTitle(String title) {
        String t = IN_BRACKETS.matcher(title).replaceAll(" ");
        t = AFTER_DASH.matcher(t).replaceFirst("");
        return Json.line(FEATURING.matcher(t).replaceFirst(""), Track.MAX_TEXT);
    }

    static String plainArtist(String artist) {
        if (artist == null) return "";
        String a = Words.plain(FEATURING.matcher(IN_BRACKETS.matcher(artist).replaceAll(" ")).replaceFirst(""));
        return orElse(a.startsWith("the ") ? a.substring(4) : a, artist);
    }

    /** Some names have no letters at all, such as "???". */
    private static String orElse(String plain, String s) {
        return plain.isEmpty() ? s.trim().toLowerCase(Locale.ROOT) : plain;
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
