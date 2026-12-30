package dev.crossbeat.core;

import org.json.JSONObject;

import java.io.InputStream;

/**
 * Reads TikTok's "Download your data" file: the JSON file itself or the ZIP it comes in, in the current and the
 * older layouts. The file is read as a stream, only the like list, favorite videos, and favorite sounds are
 * kept, and everything else is skipped without being stored anywhere.
 */
public final class TikTokImport {
    private TikTokImport() {
    }

    /** Hears how far a running import is, a few times a second, on the thread that runs it. */
    public interface Progress {
        /**
         * @param bytes read from the file so far
         * @param found videos and sounds so far
         * @return false to stop. Nothing is stored then.
         */
        boolean onProgress(long bytes, int found);
    }

    /** What one import did. */
    public static final class Result {
        /** Liked videos, favorite videos, and favorite sounds in the file, each counted once. */
        public final int liked, favorites, sounds;
        /** Items that are new in the store. */
        public final int added;
        /** Items that were already there. Their songs stay as they are. */
        public final int known;
        /** Entries whose link isn't one to a video or sound, and removed items that stay removed. */
        public final int skipped;

        Result(int liked, int favorites, int sounds, int added, int known, int skipped) {
            this.liked = liked;
            this.favorites = favorites;
            this.sounds = sounds;
            this.added = added;
            this.known = known;
            this.skipped = skipped;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            Json.put(o, "liked", liked);
            Json.put(o, "favorites", favorites);
            Json.put(o, "sounds", sounds);
            Json.put(o, "added", added);
            Json.put(o, "known", known);
            Json.put(o, "skipped", skipped);
            return o;
        }
    }

    /**
     * Imports a file into the store: all of it, or nothing when this throws. Blocks until it's done, so run it on
     * a thread of its own.
     *
     * @param in       from {@code ContentResolver.openInputStream} on the document the user picked. The caller closes it.
     * @param progress or null
     * @throws MusicException {@link MusicException#NOT_AN_EXPORT}, {@link MusicException#DAMAGED},
     *         {@link MusicException#TOO_LARGE}, {@link MusicException#NOTHING_FOUND},
     *         {@link MusicException#CANCELLED}, or {@link MusicException#STORAGE}
     */
    public static Result read(InputStream in, TikTokStore store, Progress progress) throws MusicException {
        throw new MusicException(MusicException.UNSUPPORTED, "Not built yet.");
    }
}
