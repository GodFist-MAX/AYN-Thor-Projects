package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * One liked or favorite video, favorite sound, or shared link in the {@link TikTokStore}. It never changes: every
 * edit goes through the store, which returns the new item.
 */
public final class TikTokItem {
    /** The user typed the song in. Nothing else overwrites it. */
    public static final String BY_USER = "user";
    /** An extension named the song. */
    public static final String BY_EXTENSION = "extension";

    /** Instead of a date that the export doesn't have or that can't be read. */
    public static final long NO_DATE = 1;

    /** The same video always has the same key, however its link was written. */
    public final String key;
    public final TikTokLink link;
    /**
     * When it was liked, added to favorites, or shared to the app, in milliseconds since 1970. 0 when it wasn't,
     * {@link #NO_DATE} when it was, but not when.
     */
    public final long likedAt, favoritedAt, sharedAt;
    /** The song. Never null; empty until the user or an extension names it. */
    public final String title, artist;
    /** {@link #BY_USER}, {@link #BY_EXTENSION}, or null while the song isn't known. */
    public final String identifiedBy;
    /** From shared text or an extension. Never null; exports have none. */
    public final String caption;
    /** Without the #. Never null. */
    public final List<String> hashtags;
    /** What an extension said about AI, or null. */
    public final Boolean isAi;
    /** What the user chose, or null while the category comes from the caption and hashtags. */
    public final Category chosenCategory;

    private Category category;

    private TikTokItem(TikTokLink link, long likedAt, long favoritedAt, long sharedAt, String title, String artist,
                       String identifiedBy, String caption, List<String> hashtags, Boolean isAi, Category chosenCategory) {
        this.key = link.key();
        this.link = link;
        this.likedAt = likedAt;
        this.favoritedAt = favoritedAt;
        this.sharedAt = sharedAt;
        this.title = title;
        this.artist = artist;
        this.identifiedBy = identifiedBy;
        this.caption = caption;
        this.hashtags = hashtags.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(hashtags);
        this.isAi = isAi;
        this.chosenCategory = chosenCategory;
    }

    /** An item that nothing is known about yet. */
    TikTokItem(TikTokLink link) {
        this(link, 0, 0, 0, "", "", null, "", Collections.emptyList(), null, null);
    }

    TikTokItem withLink(TikTokLink l) {
        return new TikTokItem(l, likedAt, favoritedAt, sharedAt, title, artist, identifiedBy, caption, hashtags, isAi, chosenCategory);
    }

    TikTokItem withDates(long liked, long favorited, long shared) {
        return new TikTokItem(link, liked, favorited, shared, title, artist, identifiedBy, caption, hashtags, isAi, chosenCategory);
    }

    TikTokItem withSong(String title, String artist, String by) {
        return new TikTokItem(link, likedAt, favoritedAt, sharedAt, title, artist, by, caption, hashtags, isAi, chosenCategory);
    }

    TikTokItem withText(String caption, List<String> hashtags, Boolean isAi) {
        return new TikTokItem(link, likedAt, favoritedAt, sharedAt, title, artist, identifiedBy, caption, hashtags, isAi, chosenCategory);
    }

    TikTokItem withCategory(Category chosen) {
        return new TikTokItem(link, likedAt, favoritedAt, sharedAt, title, artist, identifiedBy, caption, hashtags, isAi, chosen);
    }

    /** Whether the song is known, so the radio can play it. */
    public boolean isIdentified() {
        return !title.isEmpty();
    }

    /** The user's choice, or what the caption and hashtags say. */
    public Category category() {
        if (chosenCategory != null) return chosenCategory;
        Category c = category;
        if (c == null) category = c = Classifier.classify(caption, hashtags, isAi);
        return c;
    }

    /** When the user last liked, saved, or shared it. */
    public long lastDate() {
        return Math.max(likedAt, Math.max(favoritedAt, sharedAt));
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "key", key);
        Json.put(o, "kind", link.kind.name().toLowerCase(Locale.ROOT));
        Json.put(o, "url", link.url());
        Json.put(o, "author", link.author);
        Json.put(o, "likedAt", likedAt);
        Json.put(o, "favoritedAt", favoritedAt);
        Json.put(o, "sharedAt", sharedAt);
        Json.put(o, "title", title);
        Json.put(o, "artist", artist);
        Json.put(o, "identifiedBy", identifiedBy);
        Json.put(o, "caption", caption);
        Json.put(o, "hashtags", new JSONArray(hashtags));
        Json.put(o, "isAi", isAi);
        Json.put(o, "category", category().json());
        Json.put(o, "categoryChosen", chosenCategory != null);
        return o;
    }

    public static JSONArray toJson(List<TikTokItem> items) {
        JSONArray a = new JSONArray();
        for (TikTokItem i : items) a.put(i.toJson());
        return a;
    }
}
