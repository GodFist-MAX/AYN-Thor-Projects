package dev.crossbeat.music;

import android.view.View;
import android.widget.FrameLayout;

import dev.crossbeat.core.Page;
import dev.crossbeat.core.Playlist;
import dev.crossbeat.core.Track;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** A list that comes page by page from YouTube or an extension: playlists, songs, or both. */
final class Remote extends FrameLayout implements Grid.Source {
    /** So many songs of a list go into the queue. */
    private static final int MOST = 500;
    /** So many pages without anything in them can come before the first entry. */
    private static final int EMPTY = 20;

    private final App app = App.get;
    private final Deck deck;
    private final String from, none;
    private final Page.Loader loader;
    private final Consumer<Playlist> open;
    final Grid grid;
    private final List<Playlist> playlists = new ArrayList<>();
    private final List<Track> tracks = new ArrayList<>();
    private String next;
    private boolean loading, loaded;
    private int empty;
    private Blank blank;
    /** The level around it, or null. */
    private Level level;

    /**
     * @param from what the queue is called when it starts from here
     * @param none what to say when the list is empty
     * @param open shows a playlist of the list
     */
    Remote(Deck deck, String from, String none, Page.Loader loader, Consumer<Playlist> open) {
        super(deck.getContext());
        this.deck = deck;
        this.from = from;
        this.none = none;
        this.loader = loader;
        this.open = open;
        grid = new Grid(getContext(), 1, Songs.HEIGHT, 0, this);
        addView(grid);
    }

    /** Loads the first page unless it's here already. */
    Remote load() {
        if (!loaded && !loading) fetch(null);
        return this;
    }

    void again() {
        playlists.clear();
        tracks.clear();
        empty = 0;
        loaded = false;
        grid.refresh();
        load();
    }

    private void fetch(String token) {
        loading = true;
        if (count() == 0) say(new Blank(getContext(), R.drawable.ic_refresh, "Loading", null));
        app.load(() -> loader.load(token), (p, e) -> {
            loading = false;
            if (e != null) {
                if (count() > 0) app.notice(e.getMessage());
                else say(new Blank(getContext(), R.drawable.ic_warning, "That didn't work", e.getMessage())
                        .button(Btn.FILLED, R.drawable.ic_refresh, "Try again", this::again));
                if (blank != null) offer(blank.first());
                return;
            }
            boolean first = count() == 0;
            loaded = true;
            playlists.addAll(p.playlists);
            tracks.addAll(p.tracks);
            // A faulty source that repeats its token would load forever.
            next = p.nextPageToken == null || p.nextPageToken.equals(token) ? null : p.nextPageToken;
            if (count() == 0 && next != null && ++empty < EMPTY) {
                // Such as a page of deleted videos. Only a row on the screen would ask for the next one.
                end();
                return;
            }
            grid.refresh();
            if (level != null) level.buttons(!tracks.isEmpty());
            say(count() == 0 ? new Blank(getContext(), R.drawable.ic_song, "Nothing here", none) : null);
            if (first && count() > 0) offer(grid);
        });
    }

    private void offer(Nav.Item item) {
        if (isShown() && !deck.nav().modal()) deck.nav().offer(item);
    }

    private void say(Blank b) {
        blank = Blank.swap(this, blank, b);
        Ui.show(grid, b == null);
    }

    /** Plays all of it, from pages that aren't on screen yet too. */
    void play(boolean shuffle) {
        if (next == null) {
            start(tracks, shuffle);
            return;
        }
        app.notice("Loading all songs");
        app.load(() -> Page.all(loader, MOST), (p, e) -> {
            if (e != null) app.notice(e.getMessage());
            else start(p.tracks, shuffle);
        });
    }

    /** Plays from this song on. What hasn't loaded yet joins the queue when it's here. */
    private void play(int i) {
        app.playback.play(tracks, i, from);
        String token = next;
        int list = app.playback.list(), most = MOST - tracks.size();
        if (token == null || most <= 0) return;
        app.load(() -> Page.all(t -> loader.load(t == null ? token : t), most), (p, e) -> {
            if (p != null) app.playback.rest(p.tracks, list);
        });
    }

    private void start(List<Track> all, boolean shuffle) {
        if (all.isEmpty()) app.notice("There are no songs in it");
        else if (shuffle) app.playback.shuffle(all, from);
        else app.playback.play(all, 0, from);
    }

    @Override
    public int count() {
        return playlists.size() + tracks.size();
    }

    @Override
    public View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(getContext(), Songs.HEIGHT);
        if (position < playlists.size()) playlist(r, playlists.get(position));
        else song(r, position - playlists.size());
        return r;
    }

    private void playlist(Row r, Playlist p) {
        r.setTag(p);
        r.text(p.title.isEmpty() ? "Untitled playlist" : p.title, p.trackCount < 0 ? "Playlist" : Texts.count(p.trackCount, "song", "songs"), "");
        r.art(app.art.picture(p.artworkUrl, p.id + p.title, b -> {
            if (r.getTag() == p) r.art(b, 0);
        }), R.drawable.ic_queue).state(false, true, false);
        r.use(() -> open.accept(p));
    }

    private void song(Row r, int i) {
        Track t = tracks.get(i), now = app.playback.current();
        r.setTag(t);
        r.text(t.title, Texts.join(t.artist, t.album), t.durationMs > 0 ? Texts.time(t.durationMs) : "");
        r.art(app.art.small(t, b -> {
            if (r.getTag() == t) r.art(b, 0);
        }), R.drawable.ic_song).state(now != null && now.key().equals(t.key()), !app.playback.playing(), !app.playback.here(t));
        r.use(new Row.Use() {
            @Override
            public void click() {
                play(i);
            }

            @Override
            public Runnable more() {
                return () -> SongSheet.open(deck, t, null);
            }
        });
    }

    @Override
    public void light(View cell, boolean on) {
        ((Row) cell).lit(on);
    }

    @Override
    public void click(int position) {
        if (position < playlists.size()) open.accept(playlists.get(position));
        else play(position - playlists.size());
    }

    @Override
    public boolean options(int position) {
        if (position < playlists.size()) return false;
        SongSheet.open(deck, tracks.get(position - playlists.size()), null);
        return true;
    }

    @Override
    public void end() {
        if (next == null || loading) return;
        String token = next;
        next = null;
        fetch(token);
    }

    /** A list in a level of its own. One of songs gets buttons that play it, once it has any. */
    static Level level(Tab tab, String title, String sub, Remote list, boolean songs) {
        Level l = new Level(tab, title, sub) {
            @Override
            void playback() {
                list.grid.rebind();
            }

            @Override
            void refresh() {
                list.grid.rebind();
            }

            @Override
            Nav.Item first() {
                return list.grid.isEnabled() && list.grid.getVisibility() == VISIBLE ? list.grid : super.first();
            }
        };
        if (songs) {
            l.icon(Btn.CARD, R.drawable.ic_shuffle, "Shuffle", () -> list.play(true));
            l.button(Btn.FILLED, R.drawable.ic_play, "Play", () -> list.play(false));
            l.buttons(false);
        }
        list.level = l;
        l.content(list.load());
        return l;
    }
}
