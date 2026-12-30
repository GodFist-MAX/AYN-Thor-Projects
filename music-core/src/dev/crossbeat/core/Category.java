package dev.crossbeat.core;

import java.util.Locale;

/** What a liked video is about, as far as its caption, hashtags, or the user say. */
public enum Category {
    /** A song, a cover, or a performance. */
    SONG,
    DANCE,
    /** Dancing that was made with AI. */
    AI_DANCE,
    /** There is a caption or hashtag, and it says none of these. */
    OTHER,
    /** No caption or hashtag to go by, as for everything that comes from an export alone. */
    UNKNOWN;

    /** The name in JSON: song, dance, ai_dance, other, or unknown. */
    public String json() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The category with this JSON name, or null. */
    public static Category of(String json) {
        for (Category c : values()) if (c.json().equals(json)) return c;
        return null;
    }
}
