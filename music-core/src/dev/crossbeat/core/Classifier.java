package dev.crossbeat.core;

import java.util.List;

/** Tells songs, dancing, and AI dancing apart by the words in a caption and its hashtags. */
public final class Classifier {
    private Classifier() {
    }

    /**
     * AI dancing goes before dancing, and dancing before songs.
     *
     * @param caption  or null
     * @param hashtags with or without the #, or null
     * @param isAi     what an extension says about it, or null when nobody said
     */
    public static Category classify(String caption, List<String> hashtags, Boolean isAi) {
        return Category.UNKNOWN;
    }
}
