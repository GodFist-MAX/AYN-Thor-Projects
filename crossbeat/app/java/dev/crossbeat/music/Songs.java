package dev.crossbeat.music;

import android.content.Context;
import android.view.View;

import dev.crossbeat.core.Track;

import java.util.Collections;
import java.util.List;

/** A list of songs. A tap plays the list from there, and the options button offers the rest. */
class Songs implements Grid.Source {
    static final int HEIGHT = 108;

    final App app = App.get;
    final Deck deck;
    final Grid grid;
    private final Context ctx;
    /** What the queue is called when it starts from here. */
    private String from;
    private List<Track> tracks = Collections.emptyList();
    private Runnable more;

    Songs(Deck deck, String from) {
        this.deck = deck;
        this.from = from;
        ctx = deck.getContext();
        grid = new Grid(ctx, 1, HEIGHT, 0, this);
    }

    final void set(List<Track> tracks) {
        this.tracks = tracks;
        grid.refresh();
    }

    final void from(String from) {
        this.from = from;
    }

    final List<Track> tracks() {
        return tracks;
    }

    /** Called again whenever the end of the list comes into view. */
    final void more(Runnable r) {
        more = r;
    }

    @Override
    public final int count() {
        return tracks.size();
    }

    @Override
    public final View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(ctx, HEIGHT);
        Track t = tracks.get(position), now = app.playback.current();
        r.setTag(t);
        describe(r, position, t);
        r.art(app.art.small(t, b -> {
            if (r.getTag() == t) r.art(b, 0);
        }), R.drawable.ic_song);
        r.state(now != null && now.key().equals(t.key()), !app.playback.playing(), !app.playback.here(t));
        r.use(new Row.Use() {
            @Override
            public void click() {
                Songs.this.click(position);
            }

            @Override
            public Runnable more() {
                return () -> options(position);
            }
        });
        return r;
    }

    void describe(Row r, int position, Track t) {
        r.text(t.title, Texts.join(t.artist, t.album), t.durationMs > 0 ? Texts.time(t.durationMs) : "");
    }

    @Override
    public final void light(View cell, boolean on) {
        ((Row) cell).lit(on);
    }

    @Override
    public void click(int position) {
        if (position < tracks.size()) app.playback.play(tracks, position, from);
    }

    @Override
    public boolean options(int position) {
        if (position < tracks.size()) SongSheet.open(deck, tracks.get(position), null);
        return true;
    }

    @Override
    public final void end() {
        if (more != null) more.run();
    }
}
