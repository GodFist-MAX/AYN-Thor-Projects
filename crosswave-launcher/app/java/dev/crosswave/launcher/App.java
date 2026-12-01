package dev.crosswave.launcher;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class App extends Application {
    static final String TAG = "Crosswave";
    static App I;

    final ExecutorService io = Executors.newFixedThreadPool(4);
    final Handler main = new Handler(Looper.getMainLooper());
    Store store;
    AppsRepo apps;
    GameScanner games;
    GameInfo gameInfo;
    Themes themes;
    ThemeMusic music;
    Quick quick;
    LocalServer server;
    Lights lights;

    volatile MainActivity top;
    volatile BottomActivity bottom;
    /** Whether the top-screen home is visible, as opposed to covered by a game or app. */
    volatile boolean topVisible;
    /** Whether the bottom display may hold the system-wide input focus (it started, or was touched). */
    volatile boolean bottomFocus;
    /** The latest view model the top screen sent, for a bottom screen that starts later. */
    volatile String bottomState = "";
    /** What Crosswave last opened on the top screen while the home is still covered: a game or emulator, or another app. */
    volatile boolean gameTop, appTop;
    /** A game or emulator Crosswave opened on the bottom screen, while the companion is still covered. */
    volatile boolean gameBottom;
    /** The top-screen home is paused with the screen on: something covers it. */
    volatile boolean topAway;
    /** The package Crosswave last opened, for the bottom screen's Now Playing card. */
    volatile String lastOpened = "";

    /** Call just before opening a game or emulator, or another app, on the top or the bottom screen. */
    void opening(boolean onTop, boolean game, String pkg) {
        if (onTop) {
            gameTop = game;
            appTop = !game;
            if (pkg != null) lastOpened = pkg;
        } else if (game) {
            gameBottom = true;
        }
        music.homeVisible(false);
        lights.refresh();
    }

    /** The home on that screen is back in front, or what it was opening failed to start. */
    void back(boolean onTop) {
        if (onTop) {
            gameTop = appTop = topAway = false;
        } else {
            gameBottom = false;
        }
        lights.refresh();
    }

    void topPaused() {
        if (!getSystemService(PowerManager.class).isInteractive()) return;
        topAway = true;
        lights.refresh();
    }

    void settingsChanged() {
        lights.themeChanged();
        music.settingsChanged();
        main.post(() -> {
            MainActivity m = top;
            if (m != null) m.applyPerf();
            BottomActivity b = bottom;
            if (b != null) b.applyPerf();
        });
    }

    /** Frame rate of both home screens, from Settings › Performance (smooth60, battery60, smooth30, battery30). */
    int menuFps() {
        return store.str("perfPreset").endsWith("30") ? 30 : 60;
    }

    void toBottom(String json) {
        bottomState = json;
        BottomActivity b = bottom;
        if (b != null) b.push(json);
    }

    void bottomEvent(String json) {
        BottomActivity b = bottom;
        if (b != null) b.js("window.Bottom&&Bottom.event(" + json + ")");
    }

    void toTop(String json) {
        MainActivity m = top;
        if (m != null) m.js("window.CW&&CW.fromBottom(" + json + ")");
    }

    /** Both pages: a new notification (for banners and badges), or the list changed. */
    void notifsChanged(String postedJson) {
        String arg = postedJson == null ? "null" : postedJson;
        MainActivity m = top;
        if (m != null) m.js("window.CW&&CW.onNotif(" + arg + ")");
        BottomActivity b = bottom;
        if (b != null) b.js("window.Bottom&&Bottom.onNotif(" + arg + ")");
    }

    @Override
    public void onCreate() {
        super.onCreate();
        I = this;
        store = new Store(this);
        apps = new AppsRepo(this);
        games = new GameScanner(this);
        gameInfo = new GameInfo(this);
        themes = new Themes(this);
        music = new ThemeMusic(this);
        quick = new Quick(this);
        lights = new Lights(this);
        server = new LocalServer(this);
        try {
            server.start();
        } catch (Exception e) {
            Log.e(TAG, "local server failed to start", e);
        }
        io.execute(() -> games.scan(false));
    }
}
