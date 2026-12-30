package dev.crossbeat.music;

import android.Manifest;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.crossbeat.core.Track;

import java.util.List;
import java.util.function.Supplier;

/** The music on the device: songs, albums, artists, and what paired extensions add. */
final class LibraryPage extends Tab {
    private static final int SONGS = 0, ALBUMS = 1, ARTISTS = 2, MORE = 3;

    private final LinearLayout root;
    private final Chips chips;
    private final Btn shuffle;
    private final FrameLayout body;
    private final Songs songs;
    private final Grid albums, artists;
    private ExtensionList extensions;
    private Blank blank;
    private String blankFor = "";
    private int part = SONGS;

    LibraryPage(Deck deck) {
        super(deck);
        root = Ui.column(getContext());
        LinearLayout bar = Ui.row(getContext());
        chips = new Chips(getContext(), 30, this::part).add(0, "Songs").add(0, "Albums").add(0, "Artists").add(0, "Extensions");
        bar.addView(chips, Ui.stretch(LayoutParams.WRAP_CONTENT));
        shuffle = Btn.icon(getContext(), Btn.FILLED, R.drawable.ic_shuffle, "Shuffle all songs", 40,
                () -> app.playback.shuffle(app.library.songs, "All songs"));
        bar.addView(shuffle, new LinearLayout.LayoutParams(72, 72));
        root.addView(bar, Ui.line(LayoutParams.MATCH_PARENT, 72, 0, 0, 0, 16));
        body = new FrameLayout(getContext());
        root.addView(body, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));

        songs = new Songs(deck, "All songs");
        albums = covers(() -> app.library.albums);
        artists = new Grid(getContext(), 1, Songs.HEIGHT, 0, new Artists());
        for (View v : new View[]{songs.grid, albums, artists}) body.addView(v);
        root(root);
        part(SONGS);
    }

    private void part(int p) {
        part = p;
        chips.choose(p);
        refresh();
    }

    @Override
    Nav.Item first() {
        return chips.chip(chips.chosen());
    }

    @Override
    void refresh() {
        boolean more = !app.paired().isEmpty();
        Ui.show(chips.chip(MORE), more);
        if (part == MORE && !more) {
            part = SONGS;
            chips.choose(SONGS);
        }
        if (part == MORE && extensions == null) {
            extensions = new ExtensionList(this);
            body.addView(extensions.grid);
        }
        songs.set(app.library.songs);
        albums.refresh();
        artists.refresh();
        if (extensions != null) extensions.refresh();
        boolean empty = part != MORE && app.library.songs.isEmpty();
        if (empty) blank();
        if (blank != null) Ui.show(blank, empty);
        Ui.show(shuffle, !app.library.songs.isEmpty() && part != MORE);
        Ui.show(songs.grid, !empty && part == SONGS);
        Ui.show(albums, !empty && part == ALBUMS);
        Ui.show(artists, !empty && part == ARTISTS);
        if (extensions != null) Ui.show(extensions.grid, part == MORE);
    }

    /** Says why there is no music, and what to do about it. */
    private void blank() {
        String why = app.library.state + "/" + app.library.hidden;
        if (blank != null && why.equals(blankFor)) return;
        blankFor = why;
        if (blank != null) body.removeView(blank);
        switch (app.library.state) {
            case NO_PERMISSION:
                blank = new Blank(getContext(), R.drawable.ic_lock, "CrossBeat can't see your music yet",
                        "Android asks before an app may read the songs on this device. Everything else works without it.")
                        .button(Btn.FILLED, 0, "Allow", () -> deck.screen().ask(Manifest.permission.READ_MEDIA_AUDIO));
                break;
            case LOADING:
                blank = new Blank(getContext(), R.drawable.ic_song, "Looking for your music", null);
                break;
            case FAILED:
                blank = new Blank(getContext(), R.drawable.ic_warning, "Android's media library didn't answer", "Try again in a moment.")
                        .button(Btn.FILLED, R.drawable.ic_refresh, "Try again", app.library::load);
                break;
            default:
                blank = new Blank(getContext(), R.drawable.ic_song, "No songs on this device yet",
                        "Copy music to the Music folder on this device or its SD card. It shows up here by itself.")
                        .button(Btn.FILLED, R.drawable.ic_refresh, "Look again", app.library::load);
                if (app.library.hidden > 0) blank.button(Btn.CARD, 0, "Show " + Texts.count(app.library.hidden, "short clip", "short clips"), () -> {
                    app.prefs.everything(true);
                    app.library.load();
                });
        }
        body.addView(blank, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    @Override
    void playback() {
        super.playback();
        songs.grid.rebind();
    }

    // ---- what opens on top

    void album(Library.Group g) {
        open(new Album(this, g));
    }

    void artist(Library.Group g) {
        open(new Artist(this, g));
    }

    void search() {
        if (!(top() instanceof SearchLevel)) open(new SearchLevel(this));
        SearchLevel l = (SearchLevel) top();
        // The keyboard needs the field in place.
        l.post(l::type);
    }

    /** Albums as covers. */
    private final class Albums implements Grid.Source {
        private final Supplier<List<Library.Group>> list;

        Albums(Supplier<List<Library.Group>> list) {
            this.list = list;
        }

        @Override
        public int count() {
            return list.get().size();
        }

        @Override
        public View cell(View old, int position) {
            Tile tile = old instanceof Tile ? (Tile) old : new Tile(getContext());
            Library.Group g = list.get().get(position);
            Track t = g.tracks.get(0);
            tile.setTag(t);
            tile.text(g.title, g.sub).art(app.art.tile(t, b -> {
                if (tile.getTag() == t) tile.art(b);
            }));
            tile.setOnClickListener(v -> {
                Pad.touched(null);
                click(position);
            });
            tile.setOnLongClickListener(v -> options(position));
            return tile;
        }

        @Override
        public void light(View cell, boolean on) {
            ((Tile) cell).lit(on);
        }

        @Override
        public void click(int position) {
            album(list.get().get(position));
        }

        @Override
        public boolean options(int position) {
            groupSheet(list.get().get(position));
            return true;
        }
    }

    private void groupSheet(Library.Group g) {
        new Sheet(deck, g.title, g.sub)
                .choice(R.drawable.ic_play, "Play", null, () -> app.playback.play(g.tracks, 0, g.title))
                .choice(R.drawable.ic_shuffle, "Shuffle", null, () -> app.playback.shuffle(g.tracks, g.title))
                .choice(R.drawable.ic_plus, "Add to the queue", null, () -> app.playback.append(g.tracks)).open();
    }

    private final class Artists implements Grid.Source {
        @Override
        public int count() {
            return app.library.artists.size();
        }

        @Override
        public View cell(View old, int position) {
            Row r = old instanceof Row ? (Row) old : new Row(getContext(), Songs.HEIGHT);
            Library.Group g = app.library.artists.get(position);
            r.text(g.title, g.sub, "").art(null, R.drawable.ic_artist).use(new Row.Use() {
                @Override
                public void click() {
                    artist(g);
                }

                @Override
                public Runnable more() {
                    return () -> groupSheet(g);
                }
            });
            return r;
        }

        @Override
        public void light(View cell, boolean on) {
            ((Row) cell).lit(on);
        }

        @Override
        public void click(int position) {
            artist(app.library.artists.get(position));
        }

        @Override
        public boolean options(int position) {
            groupSheet(app.library.artists.get(position));
            return true;
        }
    }

    /** An album's songs in their order. */
    private static final class Album extends Level {
        private final Songs songs;

        Album(Tab tab, Library.Group g) {
            super(tab, g.title, Texts.join(g.sub, Texts.count(g.tracks.size(), "song", "songs")));
            icon(Btn.CARD, R.drawable.ic_shuffle, "Shuffle", () -> app.playback.shuffle(g.tracks, g.title));
            button(Btn.FILLED, R.drawable.ic_play, "Play", () -> app.playback.play(g.tracks, 0, g.title));
            songs = new Songs(tab.deck, g.title) {
                @Override
                void describe(Row r, int position, Track t) {
                    r.text(t.title, t.artist, t.durationMs > 0 ? Texts.time(t.durationMs) : "");
                }
            };
            songs.set(g.tracks);
            content(songs.grid);
        }
    }

    /** An artist's songs, newest album first. */
    private static final class Artist extends Level {
        Artist(LibraryPage tab, Library.Group g) {
            super(tab, g.title, g.sub);
            if (g.albums.size() > 1) icon(Btn.CARD, R.drawable.ic_album, "Albums", () -> tab.albums(g));
            icon(Btn.CARD, R.drawable.ic_shuffle, "Shuffle", () -> app.playback.shuffle(g.tracks, g.title));
            button(Btn.FILLED, R.drawable.ic_play, "Play", () -> app.playback.play(g.tracks, 0, g.title));
            Songs songs = new Songs(tab.deck, g.title) {
                @Override
                void describe(Row r, int position, Track t) {
                    r.text(t.title, t.album, t.durationMs > 0 ? Texts.time(t.durationMs) : "");
                }
            };
            songs.set(g.tracks);
            content(songs.grid);
        }
    }

    private void albums(Library.Group artist) {
        Level l = new Level(this, artist.title, Texts.count(artist.albums.size(), "album", "albums"));
        l.content(covers(() -> artist.albums));
        open(l);
    }

    private Grid covers(Supplier<List<Library.Group>> list) {
        int columns = Math.max(2, deck.pageWidth / 220), gap = 16, cell = (deck.pageWidth - gap * (columns - 1)) / columns;
        return new Grid(getContext(), columns, Tile.height(cell), gap, new Albums(list));
    }
}
