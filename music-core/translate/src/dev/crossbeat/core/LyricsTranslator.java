package dev.crossbeat.core;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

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
 * <li>Show the badge {@link #CREDIT_IMAGE} right at translated lines, with {@link #credit} for a screen reader, and
 *     {@link #notice} in the settings.
 * </ol>
 *
 * <p>Google's library behind this reports to Google how it's used, but not before it's needed. It starts with the
 * first {@link #download}. Until then none of these methods starts it.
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

    /** Part of what kept results are found by. Another number makes the ones from an earlier version count as none. */
    private static final int VERSION = 2;
    /** Google's terms don't allow permanent copies. */
    private static final long KEEP = 30 * AnswerCache.DAY;
    private static final int MAX_KEPT = 500, MAX_TEXT = 2000;

    private final Models models;
    private final File targetFile;
    private final AnswerCache kept;
    /** One song at a time: each language that is open takes about 80 MB. */
    private final ReentrantLock turn = new ReentrantLock();
    private String target;

    public LyricsTranslator(Context context) {
        this(context, new GoogleEngine(context.getApplicationContext()), System::currentTimeMillis);
    }

    LyricsTranslator(Context context, Engine engine, LongSupplier clock) {
        // Android's backup leaves this folder out, like the models themselves.
        File dir = new File(context.getNoBackupFilesDir(), "translate");
        this.models = new Models(engine, new File(dir, "models.json"));
        this.targetFile = new File(dir, "target");
        this.kept = new AnswerCache(new File(context.getCacheDir(), "translations"), MAX_KEPT, KEEP, clock);
    }

    /** The languages that lyrics can be translated into, by name. */
    public List<Language> languages() {
        return Languages.all();
    }

    /** The {@link Language#code} of the language to translate into. English until the user picks another one. */
    public synchronized String target() {
        if (target != null) return target;
        target = "en";
        try {
            byte[] data = Disk.read(targetFile, 100);
            String saved = data == null ? null : new String(data, StandardCharsets.UTF_8);
            if (saved != null && Languages.scriptOf(saved) != null) target = saved;
        } catch (IOException e) {
            // Then it's English again.
        }
        return target;
    }

    /**
     * @throws MusicException {@link MusicException#INVALID} when it isn't one of {@link #languages}, or
     *         {@link MusicException#STORAGE}
     */
    public synchronized void setTarget(String code) throws MusicException {
        if (code == null || Languages.scriptOf(code) == null) {
            throw new MusicException(MusicException.INVALID, "Lyrics can't be translated into this language.");
        }
        try {
            Disk.write(targetFile, code.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MusicException(MusicException.STORAGE, "The language couldn't be saved. Is there free space on the device?", e);
        }
        target = code;
    }

    /**
     * Whether there's something to show under these lines: a translation, or the sound of letters that not everyone
     * reads. False when they are already in the target language, and when their language isn't recognized.
     */
    public boolean useful(SongLyrics lyrics) {
        String target = target();
        String[] languages = Languages.of(lyrics.lines);
        for (int i = 0; i < languages.length; i++) {
            if (target.equals(languages[i])) continue;
            if (languages[i] != null || Romanization.helps(lyrics.lines.get(i).text, Languages.scriptOf(target))) return true;
        }
        return false;
    }

    /** What has to be downloaded before these lyrics can be translated, or empty when everything is there. */
    public List<LanguageModel> missing(SongLyrics lyrics) {
        return models.list(needed(Languages.of(lyrics.lines), target()));
    }

    private static Set<String> needed(String[] languages, String target) {
        Set<String> needed = new HashSet<>();
        for (String language : languages) {
            if (language != null && !language.equals(target)) needed.addAll(Arrays.asList(language, target));
        }
        return needed;
    }

    /**
     * Everything that can be downloaded, by name, with its size and how far it is. A page that shows downloads asks
     * for this about once a second.
     */
    public List<LanguageModel> models() {
        return models.list(null);
    }

    /**
     * Starts a download, or does nothing when it's there or on its way. It goes on when the page is left, and also
     * after the app was closed. How it ends is in {@link #models}.
     */
    public void download(LanguageModel model) {
        models.download(model.code);
    }

    public void cancel(LanguageModel model) {
        models.cancel(model.code);
    }

    public void delete(LanguageModel model) {
        models.delete(model.code);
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
        String target = target();
        StringBuilder key = new StringBuilder(VERSION + "\n" + target);
        for (LyricsLine l : lyrics.lines) key.append('\n').append(l.text);
        try {
            turn.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw stopped();
        }
        try {
            List<LineExtra> extras = read(key.toString(), lyrics.lines.size());
            if (extras != null) return extras;
            String[] languages = Languages.of(lyrics.lines);
            String other = Languages.serbian(lyrics.lines) ? "sr" : null;
            Set<String> needed = needed(languages, target);
            boolean complete = models.ready(needed);
            extras = new ArrayList<>();
            Map<String, String> translations = translations(lyrics.lines, languages, target);
            for (int i = 0; i < languages.length; i++) {
                if (Thread.currentThread().isInterrupted()) throw stopped();
                String line = lyrics.lines.get(i).text;
                extras.add(target.equals(languages[i]) ? new LineExtra(null, null) : new LineExtra(translations.get(line),
                        Romanization.of(line, languages[i] == null ? other : languages[i], Languages.scriptOf(target))));
            }
            // A model may have come or gone in the meantime.
            if (complete && models.ready(needed)) kept.write(key.toString(), Json.put(new JSONObject(), "lines", LineExtra.toJson(extras)), KEEP);
            return extras;
        } finally {
            turn.unlock();
        }
    }

    /** The translation of each different line that has one. */
    private Map<String, String> translations(List<LyricsLine> lines, String[] languages, String target) throws MusicException {
        Map<String, String> out = new HashMap<>();
        for (String language : new LinkedHashSet<>(Arrays.asList(languages))) {
            if (language == null || language.equals(target) || !models.ready(Arrays.asList(language, target))) continue;
            try (Engine.Session session = models.open(language, target)) {
                for (int i = 0; i < languages.length; i++) {
                    String line = lines.get(i).text;
                    if (!language.equals(languages[i]) || out.containsKey(line)) continue;
                    if (Thread.currentThread().isInterrupted()) throw stopped();
                    String translation = Json.line(session.translate(line), MAX_TEXT);
                    out.put(line, plain(translation).equals(plain(line)) ? null : translation);
                }
            } catch (MusicException e) {
                if (e.code.equals(MusicException.CANCELLED) || !models.lost(language, target)) throw e;
            }
        }
        return out;
    }

    /** Only letters and digits, to see whether a translation says anything else than the line. */
    private static String plain(String line) {
        return line.replaceAll("[^\\p{L}\\p{M}\\p{N}]", "").toLowerCase(Locale.ROOT);
    }

    private static MusicException stopped() {
        return new MusicException(MusicException.CANCELLED, "The translation was stopped.");
    }

    private List<LineExtra> read(String key, int size) {
        JSONObject saved = kept.read(key);
        JSONArray lines = saved == null ? null : saved.optJSONArray("lines");
        if (lines == null || lines.length() != size) return null;
        List<LineExtra> out = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            JSONObject o = lines.optJSONObject(i);
            if (o == null) return null;
            out.add(new LineExtra(Json.textOrNull(o, "translation", MAX_TEXT), Json.textOrNull(o, "romanization", MAX_TEXT)));
        }
        return out;
    }

    /** What the badge {@link #CREDIT_IMAGE} says, in words. */
    public String credit() {
        return "Translated by Google";
    }

    /** For the settings: who translates, what the terms ask to show, and what the translator sends to its maker. */
    public String notice() {
        return "Google ML Kit translates the lyrics on the device, and they never leave it. Nothing goes to Google until "
                + "you download a language. From then on, Google's library reports how it's used: an ID for this "
                + "installation, the app with its version and signature, the device's maker and model, the Android version "
                + "and build, the country, language and time zone, the type of network and any mobile operator, the languages "
                + "you download, and for each line when it was translated, the two languages, the number of characters, how "
                + "long it took, and any errors. The lyrics aren't part of it."
                + "\n\nTranslations are powered by Google Translate: https://cloud.google.com/translate"
                + "\n\nTHIS SERVICE MAY CONTAIN TRANSLATIONS POWERED BY GOOGLE. GOOGLE DISCLAIMS ALL WARRANTIES RELATED TO THE TRANSLATIONS,"
                + " EXPRESS OR IMPLIED, INCLUDING ANY WARRANTIES OF ACCURACY, RELIABILITY, AND ANY IMPLIED WARRANTIES OF MERCHANTABILITY,"
                + " FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.";
    }
}
