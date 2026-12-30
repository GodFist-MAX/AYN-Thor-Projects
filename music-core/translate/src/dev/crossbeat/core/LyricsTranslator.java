package dev.crossbeat.core;

import android.content.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Gives each line of a song's lyrics its translation, and its sound in Latin letters. Both happen on the device. For
 * each language it needs a model, which is downloaded once, and only when the user agrees.
 *
 * <p>The app has one toggle for it:
 * <ol>
 * <li>Show the toggle only when {@link #useful} says so.
 * <li>When it's switched on, call {@link #translate}, and show what each line has under the original.
 * <li>When {@link #missing} isn't empty, ask the user first, with the names and sizes, and then call
 *     {@link #download} for each. {@link #translate} works without them too: then there's only the sound.
 * <li>Show {@link #credit} next to translated lines, and {@link #notice} in the settings.
 * </ol>
 *
 * <p>Make one for the whole app. Every method is safe to call from any thread. Except for {@link #credit} and
 * {@link #notice} they may wait for the disk or for a model: call them off the main thread.
 */
public final class LyricsTranslator {
    /**
     * Google's badge "translated by Google", an asset of the app. Google's terms ask for it right at translated lyrics,
     * unchanged. It's white for a dark background, 366 by 48 pixels.
     */
    public static final String CREDIT_IMAGE = "lyrics/translated-by-google.png";

    public LyricsTranslator(Context context) {
    }

    /** The languages that lyrics can be translated into, by name. */
    public List<Language> languages() {
        return Collections.emptyList();
    }

    /** The {@link Language#code} of the language to translate into. English until the user picks another one. */
    public String target() {
        return "en";
    }

    /** @throws MusicException {@link MusicException#INVALID} when it isn't one of {@link #languages} */
    public void setTarget(String code) throws MusicException {
    }

    /**
     * Whether there's something to show under these lines. False when they are already in the target language, in a
     * language that can't be translated or isn't recognized, and when there are no lines.
     */
    public boolean useful(SongLyrics lyrics) {
        return false;
    }

    /** What has to be downloaded before these lyrics can be translated, or empty when everything is there. */
    public List<LanguageModel> missing(SongLyrics lyrics) {
        return Collections.emptyList();
    }

    /**
     * Everything that can be downloaded, by name, with its size and how far it is. A page that shows downloads asks
     * for this about once a second.
     */
    public List<LanguageModel> models() {
        return Collections.emptyList();
    }

    /**
     * Starts a download, or does nothing when it's there or on its way. It goes on when the page is left. How it ends
     * is in {@link #models}.
     */
    public void download(LanguageModel model) {
    }

    public void cancel(LanguageModel model) {
    }

    public void delete(LanguageModel model) {
    }

    /**
     * What to show under each line, in the order of {@link SongLyrics#lines} and as many. It's kept: the next call
     * for the same lines and the same target language answers without the model. It stops soon after its thread is
     * interrupted, because the song changed.
     *
     * <p>When a model is missing, that isn't an error: the lines have their sound, and no translation.
     *
     * @throws MusicException {@link MusicException#CANCELLED}, or another one when the model fails
     */
    public List<LineExtra> translate(SongLyrics lyrics) throws MusicException {
        List<LineExtra> out = new ArrayList<>();
        for (int i = 0; i < lyrics.lines.size(); i++) out.add(new LineExtra(null, null));
        return out;
    }

    /** The short line to show right at translated lyrics, or null when the translator's terms don't ask for one. */
    public String credit() {
        return null;
    }

    /** For the settings: who translates, what the terms ask to show, and what the translator sends to its maker. */
    public String notice() {
        return "";
    }
}
