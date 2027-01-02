package dev.thorfiles.view;

import android.content.Context;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.fs.Spot;

import java.util.List;
import java.util.Locale;

/** The music that plays: its cover and words on top, its controls and what comes next below. The music goes on without it. */
final class MusicViewer extends Viewer {
    private final Host host;
    private final Music music;
    private final Runnable watcher = this::show;
    private TextView text;
    private ImageView cover;

    MusicViewer(Host host, Context c, List<Spot> songs, int at) {
        this.host = host;
        music = Music.get(c);
        music.watch(watcher);
        music.open(songs, at);
    }

    private static String clock(long ms) {
        long s = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private final Runnable ticks = new Runnable() {
        @Override
        public void run() {
            show();
        }
    };

    private void show() {
        Keep.MAIN.removeCallbacks(ticks);
        if (text == null) return;
        Song s = music.song();
        StringBuilder b = new StringBuilder();
        if (s != null) {
            b.append(s.name()).append('\n').append(s.from()).append('\n').append(clock(music.at())).append(" / ").append(clock(music.length())).append(music.playing() ? " plays" : " stands");
            if (music.problem() != null) b.append('\n').append(music.problem());
            if (s.lyrics != null) b.append('\n').append(s.lyrics.at(music.at()).isEmpty() ? "-" : s.lyrics.at(music.at()).get(0).text);
            cover.setImageBitmap(s.cover);
        }
        for (Song i : music.queue.items()) b.append("\n  ").append(i.name());
        text.setText(b);
        if (music.playing()) Keep.MAIN.postDelayed(ticks, 250);
    }

    @Override
    void show(ViewGroup top, ViewGroup bottom) {
        top.removeAllViews();
        cover = new ImageView(host.top());
        top.addView(cover);
        ViewGroup to = bottom == null ? top : bottom;
        if (bottom != null) bottom.removeAllViews();
        LinearLayout desk = new LinearLayout(to.getContext());
        desk.setOrientation(LinearLayout.VERTICAL);
        text = new TextView(to.getContext());
        text.setTextColor(-1);
        LinearLayout row = new LinearLayout(to.getContext());
        button(row, "Previous", music::previous);
        button(row, "Play", music::toggle);
        button(row, "Next", music::next);
        button(row, "Shuffle", () -> music.setShuffle(!music.queue.shuffle()));
        button(row, "Stop", music::stop);
        desk.addView(row);
        desk.addView(text);
        to.addView(desk);
        show();
    }

    private static void button(LinearLayout row, String text, Runnable run) {
        Button b = new Button(row.getContext());
        b.setText(text);
        b.setOnClickListener(v -> run.run());
        row.addView(b);
    }

    @Override
    void close() {
        music.forget(watcher);
        Keep.MAIN.removeCallbacks(ticks);
        text = null;
    }
}
