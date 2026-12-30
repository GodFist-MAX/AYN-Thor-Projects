package dev.crossbeat.core;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The user's liked and favorite TikTok videos and favorite sounds, in one folder of the app's private storage.
 * Each video is in it once. Nothing else from an export gets here.
 *
 * <p>Every method is safe to call from any thread. They read and write files, so call them off the main thread.
 */
public final class TikTokStore {
    private final File dir;

    /** @param dir a folder of the app's own, such as {@code new File(context.getFilesDir(), "tiktok")} */
    public TikTokStore(File dir) {
        this.dir = dir;
    }

    public int size() {
        return 0;
    }

    /** The item with this key, or null. */
    public TikTokItem get(String key) {
        return null;
    }

    /**
     * The items the filter keeps, latest like first.
     *
     * @param filter such as {@code i -> !i.isIdentified()}, or null for all
     */
    public List<TikTokItem> items(Predicate<TikTokItem> filter, int offset, int limit) {
        return new ArrayList<>();
    }

    /** How many items the filter keeps. */
    public int count(Predicate<TikTokItem> filter) {
        return 0;
    }

    /**
     * Adds the TikTok link in text from Android's share menu, with the rest of the text as its caption. A video
     * that is already here keeps its song.
     *
     * @param subject the share's subject, or null
     * @return the new or updated item
     * @throws MusicException {@link MusicException#NO_LINK} when there's no link to a video or sound in it
     */
    public TikTokItem addShared(String text, String subject) throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /**
     * Saves the song the user typed in. No import or extension overwrites it.
     *
     * @param title empty to forget the song, so an extension may name it again
     */
    public TikTokItem setSong(String key, String title, String artist) throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /** Saves the category the user chose, or goes back to the caption and hashtags with null. */
    public TikTokItem setCategory(String key, Category category) throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /** Saves what an extension found. A song the user typed in stays. */
    public TikTokItem setIdentification(String key, Identification found) throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /** Removes an item. A later import doesn't bring it back; sharing its link does. */
    public void remove(String key) throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }

    /** Deletes everything in the store, and what it remembers about removed items. */
    public void clear() throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }
}
