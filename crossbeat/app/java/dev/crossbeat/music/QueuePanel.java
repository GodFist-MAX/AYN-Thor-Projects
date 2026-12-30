package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.crossbeat.core.PlayQueue;
import dev.crossbeat.core.Track;

import java.util.Collections;
import java.util.List;

/** What plays now and next, in order. */
final class QueuePanel extends FrameLayout implements Grid.Source {
    private static final int HEIGHT = 92;

    private final App app = App.get;
    private final Deck deck;
    private final TextView place;
    private final Btn clear;
    private final Grid grid;
    private final Blank blank;
    private List<Track> tracks = Collections.emptyList();
    private int revision = -1, current = -1;

    QueuePanel(Deck deck) {
        super(deck.getContext());
        this.deck = deck;
        Context ctx = getContext();
        setWillNotDraw(false);
        LinearLayout all = Ui.column(ctx), bar = Ui.row(ctx), names = Ui.column(ctx);
        names.addView(Ui.text(ctx, "Queue", Type.BOLD, 36, Tone.TEXT));
        place = Ui.text(ctx, "", Type.REGULAR, 26, Tone.SOFT);
        names.addView(place, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 3, 0, 0));
        bar.addView(names, Ui.stretch(LayoutParams.WRAP_CONTENT));
        clear = new Btn(ctx, Btn.CARD, 0, "Clear", this::askClear).text(27);
        bar.addView(clear, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, 66));
        bar.setPadding(14, 0, 4, 0);
        all.addView(bar, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 92));
        FrameLayout body = new FrameLayout(ctx);
        grid = new Grid(ctx, 1, HEIGHT, 0, this);
        body.addView(grid);
        blank = new Blank(ctx, R.drawable.ic_queue, "Nothing in line", "Play a song, an album, or your radio, and it shows up here.");
        body.addView(blank, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        all.addView(body, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        all.setPadding(16, 12, 16, 12);
        addView(all);
        refresh();
    }

    @Override
    protected void onDraw(Canvas c) {
        Ui.round(c, 0, 0, getWidth(), getHeight(), 30, Ui.tone().panel);
    }

    /** Follows playback. It scrolls to a new song unless the user is looking around in the list. */
    void refresh() {
        PlayQueue q = app.playback.queue;
        int now = q.index();
        boolean moved = now != current;
        if (q.revision() != revision) {
            revision = q.revision();
            tracks = q.tracks();
            grid.refresh();
        } else {
            grid.rebind();
        }
        current = now;
        place.setText(tracks.isEmpty() ? "" : String.format("%,d of %,d", now + 1, tracks.size()));
        Ui.show(place, !tracks.isEmpty());
        Ui.show(clear, !tracks.isEmpty());
        Ui.show(grid, !tracks.isEmpty());
        Ui.show(blank, tracks.isEmpty());
        if (moved && now >= 0 && deck.nav().current() != grid) grid.place(now);
    }

    private void askClear() {
        new Sheet(deck, "Clear the queue?", "This stops the music and takes out " + Texts.count(tracks.size(), "song", "songs") + ".")
                .question("Keep it", "Clear", app.playback::clear).open();
    }

    /** What the highlight lands on, at the song that plays. */
    Nav.Item first() {
        if (tracks.isEmpty()) return null;
        grid.place(app.playback.queue.index());
        return grid;
    }

    boolean has(Nav.Item item) {
        return item == grid || item == clear;
    }

    @Override
    public int count() {
        return tracks.size();
    }

    @Override
    public View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(getContext(), HEIGHT);
        Track t = tracks.get(position);
        r.setTag(t);
        r.text(t.title, t.artist, "");
        r.art(app.art.small(t, b -> {
            if (r.getTag() == t) r.art(b, 0);
        }), R.drawable.ic_song);
        r.state(position == app.playback.queue.index(), !app.playback.playing(), !app.playback.here(t));
        r.use(new Row.Use() {
            @Override
            public void click() {
                QueuePanel.this.click(position);
            }

            @Override
            public Runnable more() {
                return () -> options(position);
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
        if (position == app.playback.queue.index()) app.playback.toggle();
        else app.playback.jump(position);
    }

    @Override
    public boolean options(int position) {
        if (position >= tracks.size()) return false;
        Track t = tracks.get(position);
        int now = app.playback.queue.index(), last = tracks.size() - 1;
        SongSheet.open(deck, t, s -> {
            if (position != now && position != now + 1 && now < last) s.choice(R.drawable.ic_queue, "Play next", null,
                    () -> move(t, position, position < now ? now : now + 1));
            if (position > 0) s.choice(R.drawable.ic_up, "Move up", null, () -> move(t, position, position - 1));
            if (position < last) s.choice(R.drawable.ic_down, "Move down", null, () -> move(t, position, position + 1));
            s.choice(R.drawable.ic_trash, "Take out of the queue", null, () -> {
                if (same(t, position)) app.playback.remove(position);
            });
        });
        return true;
    }

    /** The queue may have changed while the sheet was open. */
    private boolean same(Track t, int position) {
        return position < tracks.size() && tracks.get(position) == t;
    }

    private void move(Track t, int from, int to) {
        if (!same(t, from)) return;
        app.playback.move(from, to);
        if (deck.nav().current() == grid) grid.place(to);
    }
}
