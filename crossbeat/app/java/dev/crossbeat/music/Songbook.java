package dev.crossbeat.music;

import dev.crossbeat.core.Language;
import dev.crossbeat.core.LanguageModel;
import dev.crossbeat.core.LineExtra;
import dev.crossbeat.core.LyricsFinder;
import dev.crossbeat.core.LyricsMatch;
import dev.crossbeat.core.LyricsTranslator;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.SongLyrics;
import dev.crossbeat.core.Track;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The lyrics of the song that plays, for every screen that shows them, with their translation and what the user
 * changes about them. It looks for them online only while a screen shows them. Main thread only: whatever takes time
 * happens in the background, and the screens hear about it.
 */
final class Songbook implements Playback.Listener {
    interface Listener {
        /** The lyrics, what is under them, or what is known about either changed. */
        void onLyrics();
    }

    /** A view of the lyrics that is on the screen. */
    interface Reader extends Listener {
        /** The line it marks as the current one, for the dump. Never its text. */
        String where();
    }

    /** What it asks the core for. All of it may block. The tests answer in the core's place. */
    static class Core {
        private final LyricsFinder finder;
        private final LyricsTranslator translator;

        Core(LyricsFinder finder, LyricsTranslator translator) {
            this.finder = finder;
            this.translator = translator;
        }

        SongLyrics kept(Track t) {
            return finder.kept(t);
        }

        SongLyrics find(Track t, boolean again, Consumer<SongLyrics> soFar) throws MusicException {
            return finder.find(t, again, soFar);
        }

        Track songOf(Track t) {
            return finder.songOf(t);
        }

        List<LyricsMatch> search(String title, String artist) throws MusicException {
            return finder.search(title, artist);
        }

        SongLyrics pick(Track t, LyricsMatch m) throws MusicException {
            return finder.pick(t, m);
        }

        SongLyrics none(Track t) throws MusicException {
            return finder.none(t);
        }

        SongLyrics undo(Track t) throws MusicException {
            return finder.undo(t);
        }

        SongLyrics shift(Track t, long ms) throws MusicException {
            return finder.shift(t, ms);
        }

        boolean online() {
            return finder.online();
        }

        void online(boolean on) throws MusicException {
            finder.setOnline(on);
        }

        List<Language> languages() {
            return translator.languages();
        }

        String target() {
            return translator.target();
        }

        void target(String code) throws MusicException {
            translator.setTarget(code);
        }

        boolean useful(SongLyrics l) {
            return translator.useful(l);
        }

        List<LanguageModel> missing(SongLyrics l) {
            return translator.missing(l);
        }

        List<LineExtra> translate(SongLyrics l) throws MusicException {
            return translator.translate(l);
        }

        List<LanguageModel> models() {
            return translator.models();
        }

        void download(LanguageModel m) {
            translator.download(m);
        }

        void cancel(LanguageModel m) {
            translator.cancel(m);
        }

        void delete(LanguageModel m) {
            translator.delete(m);
        }

        /** This and the next one don't block. */
        String credit() {
            return translator.credit();
        }

        String notice() {
            return translator.notice();
        }
    }

    /** Steps on the timing come quickly one after another. Only where they end is saved. */
    private static final int SETTLE = 400;
    /** How often it asks how far the downloads are. */
    private static final int LOOK_AGAIN = 1000;

    /** What the user changes and what is read after that, in this order. */
    final ExecutorService inOrder = Executors.newSingleThreadExecutor();

    private final App app;
    private final Core core;
    private final List<Listener> listeners = new ArrayList<>();
    private final Set<Reader> readers = new LinkedHashSet<>();

    private Track track;
    /** Counts the songs, so what was meant for an earlier one is told apart. */
    private int turn;
    private SongLyrics lyrics;
    private Verses verses = Verses.NONE;
    /** Reads what the device already knows, and looks everywhere else. */
    private App.Job opening, search;
    private int searches;
    /** The search came to its end for this song, or the user chose. */
    private boolean searched;
    private MusicException failed;

    /** Where the user moved the lines, which can be ahead of what is saved. */
    private long shift;
    private boolean unsaved;
    private int saving;

    private boolean useful;
    private List<LanguageModel> missing = Collections.emptyList();
    private List<LineExtra> extras;
    private MusicException untranslated;
    private App.Job translation;

    private List<Language> languages = Collections.emptyList();
    private String target = "en";
    private boolean online = true;

    /** Null until something needed them. */
    private List<LanguageModel> models;
    private final Set<Object> shelves = new LinkedHashSet<>();
    private App.Job looking;

    Songbook(App app, Core core) {
        this.app = app;
        this.core = core;
    }

    /** Follows playback from now on. */
    void start() {
        app.playback.add(this);
        app.load(() -> {
            List<Language> l = core.languages();
            String t = core.target();
            boolean on = core.online();
            return (Runnable) () -> {
                languages = l;
                target = t;
                online = on;
            };
        }, (known, e) -> {
            if (known != null) known.run();
            tell();
        });
    }

    void add(Listener l) {
        listeners.add(l);
    }

    void remove(Listener l) {
        listeners.remove(l);
    }

    /** The view came on the screen or left it. */
    void reading(Reader r, boolean on) {
        if (!on) {
            readers.remove(r);
            return;
        }
        if (!readers.add(r)) return;
        if (!searched && search == null) find(false);
        if (!missing.isEmpty() || downloading()) look();
    }

    private void tell() {
        for (Listener l : new ArrayList<>(listeners)) l.onLyrics();
        for (Reader r : new ArrayList<>(readers)) r.onLyrics();
    }

    // ---- what the screens show

    /** Whether Now Playing shows them beside the song. */
    boolean shown() {
        return app.prefs.lyrics();
    }

    void shown(boolean on) {
        app.prefs.lyrics(on);
        tell();
    }

    /** The song that the lyrics belong to, or null. */
    Track track() {
        return track;
    }

    /** Null while nothing is known yet. */
    SongLyrics lyrics() {
        return lyrics;
    }

    Verses verses() {
        return verses;
    }

    /** Whether better lyrics than these may still come. */
    boolean searching() {
        return opening != null || search != null;
    }

    /** Why the search itself broke off, or null. */
    MusicException failed() {
        return failed;
    }

    /** Where the song is, in the lyrics' own time. */
    long position() {
        return app.playback.position() - shift;
    }

    /** What the lines are moved by. Above 0, they come later. */
    long shift() {
        return shift;
    }

    /** The song goes on from this line. */
    void jump(Verses.Verse v) {
        app.playback.seek(Math.max(0, v.start + shift));
    }

    // ---- finding them

    @Override
    public void onPlayback() {
        Track now = app.playback.current();
        if (same(now, track)) track = now;
        else begin(now);
    }

    private static boolean same(Track a, Track b) {
        return a == b || a != null && b != null && a.key().equals(b.key());
    }

    private void begin(Track now) {
        save();
        if (opening != null) opening.drop();
        opening = null;
        stopSearch();
        turn++;
        saving = 0;
        track = now;
        searched = false;
        failed = null;
        show(null);
        if (now != null) {
            opening = app.load(inOrder, () -> core.kept(now), (l, e) -> {
                opening = null;
                if (l != null) show(l);
                if (!readers.isEmpty()) find(false);
                tell();
            });
        }
        tell();
    }

    /** Asks every source once more, also after it found none. */
    void again() {
        find(true);
    }

    private void find(boolean again) {
        if (track == null || opening != null) return;
        stopSearch();
        Track t = track;
        int mine = searches;
        search = app.load(() -> core.find(t, again, l -> app.main.post(() -> {
            if (mine != searches) return;
            show(l);
            tell();
        })), this::found);
        tell();
    }

    private void found(SongLyrics l, MusicException e) {
        stopSearch();
        searched = true;
        failed = e;
        if (l != null) show(l);
        tell();
    }

    private void stopSearch() {
        searches++;
        if (search != null) search.stop();
        search = null;
    }

    private void show(SongLyrics l) {
        boolean same = sameLines(l, lyrics);
        lyrics = l;
        if (!unsaved && saving == 0) shift = l == null ? 0 : l.shiftMs;
        if (same) return;
        verses = l == null ? Verses.NONE : new Verses(l);
        extras = null;
        translate();
    }

    /** Only the shift or the source is different, so what is under the lines stays right. */
    private static boolean sameLines(SongLyrics a, SongLyrics b) {
        if (a == null || b == null) return a == b;
        if (a.state != b.state || a.lines.size() != b.lines.size()) return false;
        for (int i = 0; i < a.lines.size(); i++) {
            if (a.lines.get(i).startMs != b.lines.get(i).startMs || !a.lines.get(i).text.equals(b.lines.get(i).text)) return false;
        }
        return true;
    }

    /** What a search by hand starts with: a video's title taken apart, for example. */
    App.Job names(Track t, App.Done<Track> done) {
        return app.load(() -> core.songOf(t), done);
    }

    App.Job search(String title, String artist, App.Done<List<LyricsMatch>> done) {
        return app.load(() -> core.search(title, artist), done);
    }

    // ---- what the user changes. It counts for the song it was meant for, also when another one plays by now

    void pick(Track t, LyricsMatch m) {
        change(t, () -> core.pick(t, m));
    }

    void none(Track t) {
        change(t, () -> core.none(t));
    }

    private void change(Track t, App.Task<SongLyrics> task) {
        if (same(t, track)) dropShift();
        app.load(inOrder, task, (l, e) -> {
            if (e != null) app.notice(e.getMessage());
            else if (same(t, track)) found(l, null);
        });
    }

    /** Forgets what the user picked and shifted for this song. */
    void undo() {
        if (track == null) return;
        Track t = track;
        dropShift();
        stopSearch();
        show(null);
        search = app.load(inOrder, () -> core.undo(t), this::found);
        tell();
    }

    void shift(long ms) {
        if (!verses.synced) return;
        shift = Math.max(-LyricsFinder.MAX_SHIFT_MS, Math.min(LyricsFinder.MAX_SHIFT_MS, ms));
        unsaved = true;
        app.main.removeCallbacks(save);
        app.main.postDelayed(save, SETTLE);
        tell();
    }

    /** What is sung at this moment is this line. */
    void now(Verses.Verse v) {
        shift(app.playback.position() - v.start);
    }

    private final Runnable save = this::save;

    private void save() {
        app.main.removeCallbacks(save);
        if (!unsaved) return;
        unsaved = false;
        saving++;
        // It would come back with the timing from before.
        boolean stopped = search != null;
        stopSearch();
        Track t = track;
        long ms = shift;
        int mine = turn;
        app.load(inOrder, () -> core.shift(t, ms), (l, e) -> {
            if (e != null) app.notice(e.getMessage());
            if (mine != turn) return;
            saving--;
            show(l != null ? l : lyrics);
            if (stopped) find(false);
            tell();
        });
    }

    private void dropShift() {
        app.main.removeCallbacks(save);
        unsaved = false;
    }

    // ---- what is under the lines

    /** Whether there is something to show under these lines. */
    boolean useful() {
        return useful;
    }

    boolean translates() {
        return useful && app.prefs.translate();
    }

    void translates(boolean on) {
        app.prefs.translate(on);
        if (!on) extras = null;
        translate();
        tell();
    }

    /** One for each of the song's lines, or null while there are none. */
    List<LineExtra> extras() {
        return extras;
    }

    /** Whether any of the lines has its translation, and not just how it sounds. */
    boolean translated() {
        if (extras != null) for (LineExtra x : extras) if (x.translation != null) return true;
        return false;
    }

    boolean translating() {
        return translation != null && translates();
    }

    /** Why there is no translation, or null. */
    MusicException untranslated() {
        return untranslated;
    }

    /** The languages that these lines need and the device doesn't have, as they are at the moment. */
    List<LanguageModel> missing() {
        List<LanguageModel> out = new ArrayList<>();
        for (LanguageModel m : missing) out.add(model(m.code, m));
        return out;
    }

    private LanguageModel model(String code, LanguageModel otherwise) {
        if (models != null) for (LanguageModel m : models) if (m.code.equals(code)) return m;
        return otherwise;
    }

    /** What to say right at translated lines, or null. */
    String credit() {
        return core.credit();
    }

    /** Who translates, and what they learn from it. */
    String notice() {
        return core.notice();
    }

    /**
     * Finds out, one after another, whether there's something to translate, what that needs, and the translation. Until
     * that is there, the lines keep what is under them, so they don't jump twice.
     */
    private void translate() {
        if (translation != null) translation.stop();
        translation = null;
        untranslated = null;
        missing = Collections.emptyList();
        SongLyrics l = lyrics;
        if (l == null || l.lines.isEmpty()) {
            useful = false;
            return;
        }
        translation = app.load(() -> core.useful(l), (yes, e) -> {
            translation = null;
            useful = Boolean.TRUE.equals(yes);
            if (translates()) need(l);
            else extras = null;
            tell();
        });
    }

    private void need(SongLyrics l) {
        translation = app.load(() -> core.missing(l), (m, e) -> {
            if (m != null) missing = m;
            if (!missing.isEmpty()) look();
            translation = app.load(() -> core.translate(l), (x, error) -> {
                translation = null;
                extras = x;
                untranslated = error;
                tell();
            });
            tell();
        });
    }

    // ---- languages

    List<Language> languages() {
        return languages;
    }

    /** The language that lyrics are translated into. */
    String target() {
        return target;
    }

    String targetName() {
        for (Language l : languages) if (l.code.equals(target)) return l.name;
        return new Locale(target).getDisplayLanguage(Locale.ENGLISH);
    }

    void target(String code) {
        String was = target;
        if (code.equals(was)) return;
        target = code;
        app.load(inOrder, () -> {
            core.target(code);
            return true;
        }, (ok, e) -> {
            if (e != null) app.notice(e.getMessage());
            target = e != null ? was : code;
            translate();
            tell();
        });
        tell();
    }

    /** Whether songs are looked up at LRCLIB. */
    boolean online() {
        return online;
    }

    void online(boolean on) {
        online(on, null);
    }

    /** @param then once it's saved, so what comes next can count on it. Or null */
    void online(boolean on, Runnable then) {
        online = on;
        app.load(inOrder, () -> {
            core.online(on);
            return true;
        }, (ok, e) -> {
            if (e != null) {
                app.notice(e.getMessage());
                online = !on;
            } else if (on && lyrics != null && lyrics.state != SongLyrics.State.SYNCED && !lyrics.chosen) {
                // It may be there, and nobody has asked yet.
                searched = false;
                if (!readers.isEmpty()) again();
            }
            tell();
            if (e == null && then != null) then.run();
        });
        tell();
    }

    // ---- what the translation needs on the device

    /** Everything that can be downloaded, or null while that isn't known yet. */
    List<LanguageModel> models() {
        return models;
    }

    /** A page with all of them is open, so they are kept up to date. */
    void shelf(Object page, boolean on) {
        if (!on) shelves.remove(page);
        else if (shelves.add(page)) look();
    }

    void download(LanguageModel m) {
        ask(() -> core.download(m));
    }

    void cancel(LanguageModel m) {
        ask(() -> core.cancel(m));
    }

    void delete(LanguageModel m) {
        ask(() -> core.delete(m));
    }

    private void ask(Runnable r) {
        app.load(() -> {
            r.run();
            return true;
        }, (ok, e) -> {
            if (e != null) app.notice(e.getMessage());
            if (looking != null) looking.drop();
            looking = null;
            look();
        });
    }

    private final Runnable look = this::look;

    /** Asks how far the downloads are, and keeps asking while that matters to anyone. */
    void look() {
        app.main.removeCallbacks(look);
        if (looking != null) return;
        looking = app.load(core::models, (now, e) -> {
            looking = null;
            if (now != null) take(now);
            if (!shelves.isEmpty() || !readers.isEmpty() && downloading()) app.main.postDelayed(look, LOOK_AGAIN);
        });
    }

    private boolean downloading() {
        if (models != null) for (LanguageModel m : models) if (m.state == LanguageModel.State.DOWNLOADING) return true;
        return false;
    }

    private void take(List<LanguageModel> now) {
        // The first time, what these lines miss is all that is known from before.
        List<LanguageModel> before = models != null ? models : missing;
        boolean news = models == null || before.size() != now.size(), came = false;
        models = now;
        for (LanguageModel a : before) {
            LanguageModel b = model(a.code, a);
            news |= a.state != b.state || a.doneBytes != b.doneBytes || !says(a.problem).equals(says(b.problem));
            came |= (a.state == LanguageModel.State.READY) != (b.state == LanguageModel.State.READY);
        }
        if (came && translates()) translate();
        if (news) tell();
    }

    private static String says(MusicException e) {
        return e == null ? "" : e.getMessage();
    }

    // ----

    /** What is on the screens, as text. Lyrics are copyrighted, so there's none of theirs in it. */
    void dump(PrintWriter out) {
        if (track == null) return;
        out.println("lyrics " + (lyrics == null ? searching() ? "being looked for" : "not looked for" : lyrics.state.name().toLowerCase(Locale.ROOT)
                + (lyrics.sourceName == null ? "" : " from " + lyrics.source.name().toLowerCase(Locale.ROOT) + ", " + Texts.count(lyrics.lines.size(), "line", "lines"))
                + (shift == 0 ? "" : ", moved by " + shift + " ms") + (translated() ? ", translated into " + target : extras != null ? ", in Latin letters" : "")));
        for (Reader r : readers) out.println("  " + r.where());
    }
}
