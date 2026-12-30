package dev.crossbeat.music;

import android.Manifest;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/** The bottom screen: the tabs with their pages, the queue, and the controls. On one display it's the app. */
final class Deck extends FrameLayout implements Pad.Target, Host, Playback.Listener, App.Listener, Library.Listener, Look.Listener,
        Songbook.Listener {
    static final int LIBRARY = 0, LYRICS = 1, RADIO = 2, TIKTOK = 3, YOUTUBE = 4, SETTINGS = 5;

    private static final int HEADER = 104, EDGE = 28, GAP = 24, QUEUE = 456;

    /** Shows Now Playing in full where it isn't on a screen of its own. */
    interface Now {
        void open();

        /** False when it wasn't open. */
        boolean close();

        /** Closes what is open in it. False when there was nothing. */
        boolean back();

        /** Whether it stands next to the deck all the time. */
        boolean beside();
    }

    private final App app = App.get;
    private final Screen screen;
    private final Nav nav = new Nav(this);
    private final Tabs tabs;
    private final Tab[] pages = new Tab[6];
    private final FrameLayout area;
    private final QueuePanel queue;
    private final Controls controls;
    private final FrameLayout layer;
    private final Notices notices;
    private final Now now;
    private int tab = -1;
    /** The tab that was open before the lyrics. */
    private int before = LIBRARY;
    /** No room for a panel: the queue covers the page while it's open. */
    private final boolean narrow;
    final int pageWidth;

    /** @param now null when Now Playing is on the other display */
    Deck(Screen screen, int w, int h, Now now) {
        super(screen);
        this.screen = screen;
        this.now = now;
        narrow = w < 1160;
        int bar = narrow ? Controls.TALL : Controls.HEIGHT, bottom = h - EDGE - bar;
        pageWidth = narrow ? w - 2 * EDGE : w - 2 * EDGE - GAP - QUEUE;
        setBackgroundColor(app.look.tone.bg);

        tabs = new Tabs(screen, narrow, this::open, this::search, this::first);
        addView(tabs, Ui.at(0, 0, w, HEADER));
        area = new FrameLayout(screen);
        addView(area, Ui.at(EDGE, HEADER + 8, pageWidth, bottom - HEADER - 8 - GAP));
        queue = new QueuePanel(this);
        if (narrow) queue.setVisibility(GONE);
        addView(queue, narrow ? Ui.at(EDGE, HEADER + 8, w - 2 * EDGE, bottom - HEADER - 8 - GAP)
                : Ui.at(w - EDGE - QUEUE, HEADER + 8, QUEUE, bottom - HEADER - 8 - GAP));
        controls = new Controls(screen, this::showNow, this::showLyrics, narrow ? this::toggleQueue : null);
        addView(controls, Ui.at(EDGE, bottom, w - 2 * EDGE, bar));
        notices = new Notices(screen);
        FrameLayout.LayoutParams p = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        p.bottomMargin = EDGE + bar + 18;
        layer = new FrameLayout(screen);
        layer.setVisibility(GONE);
        addView(layer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(notices, p);
        open(app.tab);
    }

    // ---- while its window is visible

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            controls.tick();
            postDelayed(this, Ui.beat());
        }
    };

    void start() {
        Pad.target(this);
        app.playback.add(this);
        app.add(this);
        app.library.add(this);
        app.look.add(this);
        app.songbook.add(this);
        app.opened(this);
        onTone();
        onPlayback();
        onData();
        pages[tab].shown(true);
        tick.run();
    }

    void stop() {
        Pad.release(this);
        app.playback.remove(this);
        app.remove(this);
        app.library.remove(this);
        app.look.remove(this);
        app.songbook.remove(this);
        app.closed(this);
        removeCallbacks(tick);
    }

    @Override
    public void onLyrics() {
        controls.lyrics(nowShows() ? app.songbook.shown() : tab == LYRICS);
    }

    @Override
    public void onPlayback() {
        controls.refresh();
        queue.refresh();
        pages[tab].playback();
        // So the player shows up in Android's notifications.
        if (app.playback.playing()) screen.askOnce(Manifest.permission.POST_NOTIFICATIONS);
    }

    @Override
    public void onData() {
        tabs.count(TIKTOK, app.tiktokWaiting);
        pages[tab].data();
        queue.refresh();
    }

    @Override
    public void onLibrary() {
        pages[tab].refresh();
        queue.refresh();
    }

    @Override
    public void onTone() {
        setBackgroundColor(app.look.tone.bg);
        Ui.repaint(this);
    }

    // ---- tabs

    void open(int next) {
        if (next == tab) {
            pages[tab].home();
            pages[tab].refresh();
            return;
        }
        if (next == LYRICS) before = tab < 0 ? LIBRARY : tab;
        // Lines of lyrics are long, and nobody reads the queue meanwhile.
        Ui.show(queue, !narrow && next != LYRICS);
        Ui.show(area, true);
        area.getLayoutParams().width = !narrow && next == LYRICS ? pageWidth + GAP + QUEUE : pageWidth;
        if (tab >= 0) pages[tab].shown(false);
        app.tab = tab = next;
        if (pages[tab] == null) {
            pages[tab] = page(tab);
            area.addView(pages[tab], new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        tabs.open(tab);
        onLyrics();
        pages[tab].shown(true);
        pages[tab].playback();
        if (nav.current() == null || !nav.modal() && !tabHas(nav.current())) nav.focus(tabs.tab(tab));
    }

    private boolean tabHas(Nav.Item i) {
        return ((View) i).getParent() == tabs;
    }

    private Tab page(int i) {
        switch (i) {
            case LYRICS: return new LyricsPage(this);
            case RADIO: return new RadioPage(this);
            case TIKTOK: return new TikTokPage(this);
            case YOUTUBE: return new YouTubePage(this);
            case SETTINGS: return new SettingsPage(this);
            default: return new LibraryPage(this);
        }
    }

    LibraryPage library() {
        open(LIBRARY);
        return (LibraryPage) pages[LIBRARY];
    }

    /** The page with the lyrics, for what is only there. */
    LyricsPage lyrics() {
        if (now != null) now.close();
        if (tab != LYRICS) open(LYRICS);
        return (LyricsPage) pages[LYRICS];
    }

    YouTubePage youtube() {
        if (tab != YOUTUBE) open(YOUTUBE);
        return (YouTubePage) pages[YOUTUBE];
    }

    private void search() {
        library().search();
    }

    private void toggleQueue() {
        boolean on = queue.getVisibility() != VISIBLE;
        Ui.show(queue, on);
        Ui.show(area, !on);
        if (on) queue.post(() -> nav.focus(queue.first()));
    }

    /** The song in the bar was chosen: its full screen, or its options when that's on the other display. */
    private void showNow() {
        if (now != null) now.open();
        else if (app.playback.current() != null) SongSheet.open(this, app.playback.current(), null);
    }

    /** Whether Now Playing is on a screen at the moment, beside the deck or on the other display. */
    private boolean nowShows() {
        return now != null ? now.beside() : app.visible(MainActivity.class);
    }

    /** The lyrics show beside the song where that's on a screen, and else on their page. */
    private void showLyrics() {
        if (nowShows()) {
            app.songbook.shown(!app.songbook.shown());
        } else if (now != null && app.playback.video()) {
            // A video only plays where it can be seen, so they go next to it.
            app.songbook.shown(true);
            now.open();
        } else {
            open(tab == LYRICS ? before : LYRICS);
        }
    }

    /** What is on the other display changed. */
    void others() {
        onLyrics();
    }

    // ---- the controller

    @Override
    public Nav nav() {
        return nav;
    }

    @Override
    public void button(int b) {
        switch (b) {
            case Pad.PLAY: app.playback.toggle(); break;
            case Pad.SONG_BACK: app.playback.previous(); break;
            case Pad.SONG_NEXT: app.playback.next(); break;
            case Pad.TAB_BACK: turn(-1); break;
            case Pad.TAB_NEXT: turn(1); break;
            case Pad.AREA: area(); break;
            case Pad.NOW:
                if (now == null) {
                    if (nav.modal()) break;
                    if (queue.getVisibility() != VISIBLE) open(before);
                    queue.post(() -> focus(queue.first()));
                } else if (!now.close() && !nav.modal()) {
                    now.open();
                }
                break;
            default:
        }
    }

    private void turn(int by) {
        if (nav.modal()) return;
        open((tab + by + pages.length) % pages.length);
        focus(tabs.tab(tab));
    }

    /** What a move into the page lands on. */
    private Nav.Item first() {
        if (area.getVisibility() != VISIBLE) return queue.first();
        View top = pages[tab].top();
        Nav.Item i = top instanceof Level ? ((Level) top).first() : pages[tab].first();
        return i != null && ((View) i).isShown() ? i : nav.nearest(tabs.tab(tab), Nav.DOWN, area);
    }

    /** Another page took the place of the one with the highlight. */
    void land() {
        if (!nav.modal()) nav.lend(first());
    }

    /** From the page to the queue, to the controls, and back. */
    private void area() {
        if (nav.modal()) return;
        Nav.Item at = nav.current();
        if (at != null && controls.has(at)) {
            if (narrow && queue.getVisibility() == VISIBLE) toggleQueue();
            Nav.Item first = first();
            focus(first != null ? first : tabs.tab(tab));
        } else if (at != null && queue.has(at) || queue.getVisibility() != VISIBLE || queue.first() == null) {
            focus(controls.first());
        } else {
            focus(queue.first());
        }
    }

    private void focus(Nav.Item item) {
        nav.reveal();
        nav.focus(item);
    }

    @Override
    public boolean back() {
        if (now != null && (now.back() || now.close()) || Sheet.back(this)) return true;
        if (narrow && queue.getVisibility() == VISIBLE) {
            toggleQueue();
            return true;
        }
        if (pages[tab].back()) return true;
        if (tab == LIBRARY) return false;
        open(LIBRARY);
        focus(tabs.tab(LIBRARY));
        return true;
    }

    // ---- for sheets and messages

    @Override
    public ViewGroup layer() {
        return layer;
    }

    @Override
    public Screen screen() {
        return screen;
    }

    Notices notices() {
        return notices;
    }
}
