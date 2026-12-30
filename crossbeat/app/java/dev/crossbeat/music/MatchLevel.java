package dev.crossbeat.music;

import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.crossbeat.core.LyricsMatch;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.SongLyrics;
import dev.crossbeat.core.Track;

import java.util.Collections;
import java.util.List;

/** Finds other lyrics for a song: the user says what it's called, and picks one of the results. */
final class MatchLevel extends Level implements Grid.Source {
    private final Songbook book = app.songbook;
    /** It counts for this song, also when another one plays by now. */
    private final Track song;
    private final Field title, artist;
    private final Btn search;
    private final FrameLayout body;
    private final Grid grid;
    private Blank blank;
    private List<LyricsMatch> found = Collections.emptyList();
    private App.Job job;

    MatchLevel(Tab tab, Track song) {
        super(tab, "Find lyrics", Texts.join(song.title, song.artist, song.durationMs > 0 ? Texts.time(song.durationMs) : ""));
        this.song = song;
        artist = new Field(getContext(), "Artist", "Who is it by?").action(EditorInfo.IME_ACTION_SEARCH).done(this::search);
        title = new Field(getContext(), "Title", "What is it called?").next(artist);
        search = Btn.icon(getContext(), Btn.FILLED, R.drawable.ic_search, "Search", 46, this::search);
        LinearLayout names = Ui.row(getContext());
        names.addView(title, Ui.stretch(LayoutParams.WRAP_CONTENT));
        LayoutParams p = Ui.stretch(LayoutParams.WRAP_CONTENT);
        p.setMargins(16, 0, 16, 0);
        names.addView(artist, p);
        names.addView(search, new LayoutParams(100, 100));
        LinearLayout all = Ui.column(getContext());
        all.addView(names, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 16));
        body = new FrameLayout(getContext());
        grid = new Grid(getContext(), 1, Songs.HEIGHT, 0, this);
        body.addView(grid);
        all.addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        content(all);
        button(Btn.CARD, R.drawable.ic_close, "It has no lyrics", () -> {
            book.none(song);
            tab.back();
        });
        blank("Looking", null);
        job = book.names(song, (t, e) -> {
            title.text(t == null ? song.title : t.title);
            artist.text(t == null ? song.artist : t.artist);
            search();
        });
    }

    @Override
    Nav.Item first() {
        return found.isEmpty() ? title : grid;
    }

    private void search() {
        if (job != null) job.stop();
        found = Collections.emptyList();
        grid.refresh();
        blank("Looking", null);
        // The results get the highlight when they come, unless the user has moved it by then.
        Nav nav = tab.deck.nav();
        if (nav.current() == title || nav.current() == artist || nav.current() == search) nav.lend(nav.current());
        job = book.search(title.text(), artist.text(), (l, e) -> {
            job = null;
            if (l != null) found = l;
            grid.refresh();
            if (e != null) failed(e);
            else if (found.isEmpty()) blank("Nothing found", "Try it with fewer words, or without the artist.");
            else blank = Blank.swap(body, blank, null);
            Ui.show(grid, blank == null);
            if (blank == null) grid.post(() -> {
                if (tab.top() == this && tab.visible() && !nav.modal()) nav.offer(grid);
            });
        });
    }

    private void blank(String head, String text) {
        blank = Blank.swap(body, blank, new Blank(getContext(), R.drawable.ic_search, head, text));
        Ui.show(grid, false);
    }

    private void failed(MusicException e) {
        boolean off = e.code.equals(MusicException.SWITCHED_OFF);
        Blank b = new Blank(getContext(), off ? R.drawable.ic_search : R.drawable.ic_warning, off ? "Looking online is off" : "Couldn't search",
                off ? "When it's on, LRCLIB learns which songs you look for." : e.getMessage());
        if (off) b.button(Btn.FILLED, R.drawable.ic_search, "Look online", () -> book.online(true, this::search));
        else if (!e.code.equals(MusicException.INVALID)) b.button(Btn.FILLED, R.drawable.ic_refresh, "Try again", this::search);
        blank = Blank.swap(body, blank, b);
    }

    @Override
    void closed() {
        if (job != null) job.stop();
    }

    /** Whether the song has these lyrics now. */
    private boolean used(LyricsMatch m) {
        SongLyrics now = book.lyrics();
        return now != null && now.match != null && now.match.id.equals(m.id) && book.track() != null && book.track().key().equals(song.key());
    }

    @Override
    public int count() {
        return found.size();
    }

    @Override
    public View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(getContext(), Songs.HEIGHT);
        LyricsMatch m = found.get(position);
        boolean used = used(m);
        r.text(m.title, Texts.join(used ? "In use" : "", m.artist, m.album), m.durationMs > 0 ? Texts.time(m.durationMs) : "");
        r.art(null, used ? R.drawable.ic_check : R.drawable.ic_lyrics);
        r.tag(m.instrumental ? R.drawable.ic_song : m.synced ? R.drawable.ic_clock : R.drawable.ic_lyrics, m.instrumental ? "Instrumental" : m.synced ? "Synced" : "Plain");
        r.use(() -> click(position));
        return r;
    }

    @Override
    public void light(View cell, boolean on) {
        ((Row) cell).lit(on);
    }

    @Override
    public void click(int position) {
        book.pick(song, found.get(position));
        tab.back();
    }
}
