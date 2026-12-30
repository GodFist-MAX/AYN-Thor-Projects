package dev.crossbeat.music;

import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.crossbeat.core.Track;

import java.util.ArrayList;
import java.util.List;

/** Finds songs, albums, and artists on the device while the user types. */
final class SearchLevel extends Level implements Grid.Source {
    private static final int MOST = 200;

    private final LibraryPage library;
    private final Field field;
    private final Grid grid;
    private final FrameLayout body;
    private Blank blank;
    /** A track, or a group with whether it's an album. */
    private final List<Object> found = new ArrayList<>();
    private final List<Track> songs = new ArrayList<>();
    private int artists;

    SearchLevel(LibraryPage tab) {
        super(tab, "Search", null);
        library = tab;
        LinearLayout all = Ui.column(getContext());
        field = new Field(getContext(), "", "Songs, albums, or artists").action(EditorInfo.IME_ACTION_SEARCH).changed(this::find);
        field.done(() -> {
            if (count() > 0) tab.deck.nav().focus(this.grid());
        });
        all.addView(field, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 14));
        body = new FrameLayout(getContext());
        grid = new Grid(getContext(), 1, Songs.HEIGHT, 0, this);
        body.addView(grid);
        all.addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        content(all);
        button(Btn.CARD, R.drawable.ic_video, "On YouTube", () -> tab.deck.youtube().search(field.text()));
        find();
    }

    private Grid grid() {
        return grid;
    }

    /** Opens the keyboard again when the search is open already. */
    void again() {
        field.type();
    }

    @Override
    Nav.Item first() {
        return field;
    }

    private void find() {
        String q = Texts.plain(field.text());
        found.clear();
        songs.clear();
        artists = 0;
        if (!q.isEmpty()) {
            for (Library.Group g : app.library.artists) if (artists < 3 && Texts.words(Texts.plain(g.title), q)) {
                found.add(g);
                artists++;
            }
            int albums = 0;
            for (Library.Group g : app.library.albums) if (albums < 4 && Texts.words(Texts.plain(g.title), q)) {
                found.add(g);
                albums++;
            }
            for (Track t : app.library.songs) {
                if (songs.size() >= MOST) break;
                if (Texts.words(Texts.plain(t.title + " " + t.artist), q)) songs.add(t);
            }
            found.addAll(songs);
        }
        grid.refresh();
        String text = q.isEmpty() ? "Type a few letters. It looks through the music on this device."
                : "Nothing on this device matches. YouTube may have it.";
        if (blank != null) body.removeView(blank);
        blank = found.isEmpty() ? new Blank(getContext(), R.drawable.ic_search, q.isEmpty() ? "Find something to play" : "No match", text) : null;
        if (blank != null) body.addView(blank, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        Ui.show(grid, blank == null);
    }

    @Override
    void refresh() {
        find();
    }

    @Override
    void playback() {
        grid.rebind();
    }

    @Override
    public int count() {
        return found.size();
    }

    @Override
    public View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(getContext(), Songs.HEIGHT);
        Object x = found.get(position);
        r.setTag(x);
        if (x instanceof Track) {
            Track t = (Track) x, now = app.playback.current();
            r.text(t.title, Texts.join(t.artist, t.album), Texts.time(t.durationMs));
            r.art(app.art.small(t, b -> {
                if (r.getTag() == t) r.art(b, 0);
            }), R.drawable.ic_song).state(now != null && now.key().equals(t.key()), !app.playback.playing(), false);
        } else {
            Library.Group g = (Library.Group) x;
            boolean artist = position < artists;
            r.text(g.title, artist ? Texts.join("Artist", g.sub) : Texts.join("Album", g.sub), "").state(false, true, false);
            r.art(artist ? null : app.art.small(g.tracks.get(0), b -> {
                if (r.getTag() == g) r.art(b, 0);
            }), artist ? R.drawable.ic_artist : R.drawable.ic_album);
        }
        r.use(new Row.Use() {
            @Override
            public void click() {
                SearchLevel.this.click(position);
            }

            @Override
            public Runnable more() {
                return x instanceof Track ? () -> options(position) : null;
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
        Object x = found.get(position);
        if (x instanceof Track) app.playback.play(songs, position - (found.size() - songs.size()), "Search");
        else if (position < artists) library.artist((Library.Group) x);
        else library.album((Library.Group) x);
    }

    @Override
    public boolean options(int position) {
        if (!(found.get(position) instanceof Track)) return false;
        SongSheet.open(tab.deck, (Track) found.get(position), null);
        return true;
    }
}
