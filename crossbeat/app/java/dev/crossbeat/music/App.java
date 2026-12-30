package dev.crossbeat.music;

import android.app.Application;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import dev.crossbeat.core.Extension;
import dev.crossbeat.core.Extensions;
import dev.crossbeat.core.GoogleAccount;
import dev.crossbeat.core.LyricsFinder;
import dev.crossbeat.core.LyricsTranslator;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.PlayHistory;
import dev.crossbeat.core.TikTokStore;
import dev.crossbeat.core.YouTube;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** What the whole app shares: the library, playback, the music core, and the threads they work on. */
public final class App extends Application {
    static final String TAG = "CrossBeat";
    static App get;

    /** Work that may take a while and fail with a message to show. */
    interface Task<T> {
        T run() throws MusicException;
    }

    /** Hears the result on the main thread. Exactly one of the two is null, unless the result itself is. */
    interface Done<T> {
        void done(T result, MusicException error);
    }

    /** Work in the background that can be stopped. */
    static final class Job {
        private Future<?> work;
        private boolean stopped;

        /** Interrupts it. Nobody hears its result any more. */
        void stop() {
            stopped = true;
            work.cancel(true);
        }

        /** Lets it finish if it has begun. Nobody hears its result any more. */
        void drop() {
            stopped = true;
            work.cancel(false);
        }
    }

    /** The TikTok songs, YouTube's setup, or the extensions changed. */
    interface Listener {
        void onData();
    }

    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newFixedThreadPool(2), pictures = Executors.newFixedThreadPool(3);
    /** Pictures from the web or an extension, which can take long. The device's own don't wait behind them. */
    final ExecutorService downloads = Executors.newFixedThreadPool(4);
    /** The cover of the song that plays never waits behind a list's pictures. */
    final ExecutorService covers = Executors.newSingleThreadExecutor();
    /** One at a time, so two saves of the same file never overtake each other. */
    final ExecutorService disk = Executors.newSingleThreadExecutor();
    /** Google and extensions can keep a caller waiting for long. */
    ExecutorService slow = Executors.newCachedThreadPool();

    final Look look = new Look();
    Prefs prefs;
    Library library;
    Art art;
    Playback playback;
    TikTokStore tiktok;
    Importer importer;
    Identifier identifier;
    PlayHistory history;
    GoogleAccount account;
    YouTube youtube;
    Extensions extensions;
    ExtensionFiles extensionFiles;
    Songbook songbook;

    /** The last known state of each, so the screens never wait for a file or another app. */
    YouTube.Status youtubeStatus;
    List<Extension> extensionList = Collections.emptyList();
    int tiktokAll, tiktokWaiting;
    /** Counts the changes to the TikTok data, so the radio knows when to draw again. */
    int tiktokEdits;
    /** The deck's open page. It outlives the deck, which moves between the displays. */
    int tab = Deck.LIBRARY;

    private final List<Listener> listeners = new ArrayList<>();
    private final List<Screen> screens = new ArrayList<>();
    /** The deck while it's on a screen, and what to do on it as soon as it is. */
    private Deck deck;
    private Consumer<Deck> onDeck;

    @Override
    public void onCreate() {
        super.onCreate();
        get = this;
        Type.init(getAssets());
        prefs = new Prefs(this);
        library = new Library(this);
        art = new Art(this);
        tiktok = new TikTokStore(new File(getFilesDir(), "tiktok"));
        importer = new Importer(this);
        identifier = new Identifier(this);
        history = new PlayHistory(new File(getFilesDir(), "played.json"));
        account = new GoogleAccount(this);
        youtube = new YouTube(this, account);
        extensions = new Extensions(this);
        extensionFiles = new ExtensionFiles(this);
        playback = new Playback(this);
        songbook = new Songbook(this, new Songbook.Core(new LyricsFinder(this, extensions), new LyricsTranslator(this)));
        songbook.start();
        load(() -> extensions.list(), (l, e) -> {
            if (l != null) extensionList = l;
            // The last queue can have songs of an extension, and those only open while it's paired.
            playback.restore();
            tell();
        });
        library.load();
        youtubeChanged();
        tiktokChanged();
        getSystemService(DisplayManager.class).registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int id) {
                screensChanged();
            }

            @Override
            public void onDisplayRemoved(int id) {
                screensChanged();
            }

            @Override
            public void onDisplayChanged(int id) {}
        }, main);
    }

    // ---- work in the background

    <T> Job load(Task<T> task, Done<T> done) {
        return load(slow, task, done);
    }

    <T> Job load(ExecutorService on, Task<T> task, Done<T> done) {
        Job job = new Job();
        job.work = on.submit(() -> {
            T result = null;
            MusicException error = null;
            try {
                result = task.run();
            } catch (MusicException e) {
                error = e;
            } catch (RuntimeException | Error e) {
                // Only where it happened: a message could quote a key, or what is in a file.
                Throwable where = new Throwable(e.getClass().getName());
                where.setStackTrace(e.getStackTrace());
                Log.e(TAG, "background work failed", where);
                error = new MusicException("failed", "Something went wrong. Try again.");
            }
            T r = result;
            MusicException x = error;
            main.post(() -> {
                if (job.stopped) return;
                done.done(r, x);
                if (x != null) heard(x);
            });
        });
        return job;
    }

    /** An error can be the first to tell that a sign-in ended, or that an extension took its approval back. */
    private void heard(MusicException e) {
        switch (e.code) {
            case MusicException.SIGNED_OUT: case MusicException.SEARCH_LIMIT:
                youtubeChanged();
                break;
            case MusicException.NOT_PAIRED: case MusicException.CHANGED: case MusicException.NOT_INSTALLED:
                extensionsChanged();
                break;
            default:
        }
    }

    // ---- what the screens show about the core

    void add(Listener l) {
        listeners.add(l);
    }

    void remove(Listener l) {
        listeners.remove(l);
    }

    void tell() {
        for (Listener l : new ArrayList<>(listeners)) l.onData();
    }

    void youtubeChanged() {
        load(() -> youtube.status(), (s, e) -> {
            boolean was = youtubeReady();
            if (s != null) youtubeStatus = s;
            if (was != youtubeReady()) playback.recheck();
            tell();
        });
    }

    void tiktokChanged() {
        load(() -> new int[]{tiktok.size(), tiktok.count(i -> !i.isIdentified())}, (n, e) -> {
            if (n != null) {
                tiktokAll = n[0];
                tiktokWaiting = n[1];
            }
            tiktokEdits++;
            tell();
        });
    }

    void extensionsChanged() {
        load(() -> extensions.list(), (l, e) -> {
            if (l != null) extensionList = l;
            playback.extensionsChanged();
            tell();
        });
    }

    /** Whoever opens the app may come right from an extension, where they approved it. */
    private void askWaiting() {
        load(() -> {
            List<String> paired = new ArrayList<>();
            for (Extension e : extensions.list()) {
                if (e.state != Extension.State.WAITING) continue;
                try {
                    if (extensions.check(e.packageName).state == Extension.State.PAIRED) paired.add(e.label);
                } catch (MusicException x) {
                    // It goes on waiting, and its row in the settings says so.
                }
            }
            return paired;
        }, (paired, e) -> {
            if (paired == null || paired.isEmpty()) return;
            notice("Paired with " + String.join(", ", paired));
            extensionsChanged();
        });
    }

    /** Whether there is a key, so songs can be looked up. */
    boolean youtubeReady() {
        return youtubeStatus != null && youtubeStatus.state != YouTube.State.NOT_CONFIGURED;
    }

    List<Extension> paired() {
        List<Extension> out = new ArrayList<>();
        for (Extension e : extensionList) if (e.state == Extension.State.PAIRED) out.add(e);
        return out;
    }

    // ---- the windows that are visible, the latest one first

    void opened(Screen s) {
        screens.remove(s);
        screens.add(0, s);
        for (Screen x : new ArrayList<>(screens)) x.others();
        // Android's settings or an installer may have covered this one, while the other screen stayed open.
        library.recheck();
        playback.recheck();
        extensionsChanged();
        askWaiting();
        if (screens.size() == 1) youtubeChanged();
    }

    void closed(Screen s) {
        screens.remove(s);
        for (Screen x : new ArrayList<>(screens)) x.others();
    }

    void opened(Deck d) {
        deck = d;
        Consumer<Deck> then = onDeck;
        onDeck = null;
        if (then != null) main.post(() -> {
            if (deck == d) then.accept(d);
        });
    }

    void closed(Deck d) {
        if (deck == d) deck = null;
    }

    /** Does something on the deck, and brings that back first when another app is in its place. */
    void deck(Consumer<Deck> then) {
        if (deck != null) {
            then.accept(deck);
            return;
        }
        if (front() == null) return;
        onDeck = then;
        Screens.openDeck(front());
        // It didn't come, so it doesn't do this when the user opens it some other time.
        main.postDelayed(() -> {
            if (onDeck == then) onDeck = null;
        }, 4000);
    }

    boolean visible(Class<? extends Screen> screen) {
        for (Screen s : screens) if (screen.isInstance(s)) return true;
        return false;
    }

    /** A display came or went, or the user turned the second one off or on. */
    void screensChanged() {
        for (Screen s : new ArrayList<>(screens)) s.displays();
        tell();
    }

    /** Puts the whole app behind what was there before. The music goes on. */
    void leave() {
        for (Screen s : new ArrayList<>(screens)) s.moveTaskToBack(true);
    }

    /** A visible window to start other screens from, or null. */
    Screen front() {
        return screens.isEmpty() ? null : screens.get(0);
    }

    /** A short message over the deck, or nothing while the app isn't on screen. */
    void notice(String text) {
        for (Screen s : screens) {
            if (s.notices() == null) continue;
            s.notices().show(text);
            return;
        }
    }
}
