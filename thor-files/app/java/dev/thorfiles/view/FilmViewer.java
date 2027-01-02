package dev.thorfiles.view;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A film on the top screen. It goes on where it stopped the last time. */
final class FilmViewer extends Viewer implements Player.Watcher, Session.Orders {
    private static final long KEEP_EVERY = 10_000;

    private final Host host;
    private final Context context;
    private final SharedPreferences settings;
    private final List<Spot> films;
    private final Session session;
    private int at;
    private Player player;
    private FilmView view;
    private long size = -1, resumed, delay;
    private Map<String, String> with = new HashMap<>();
    private List<Subtitles.Match> lines = Collections.emptyList();
    private Subtitles subtitles;
    private String problem;
    private boolean wasPlaying;
    private TextView title, time;
    private Button toggle, again;
    private SeekBar bar;
    private boolean drags;

    FilmViewer(Host host, Context c, List<Spot> films, int at) {
        this.host = host;
        context = c.getApplicationContext();
        settings = Keep.settings(context);
        this.films = films;
        this.at = at;
        session = new Session(context, true, this);
        open();
    }

    private Spot spot() {
        return films.get(at);
    }

    private void open() {
        Spot s = spot();
        size = -1;
        resumed = 0;
        delay = 0;
        problem = null;
        subtitles = null;
        lines = Collections.emptyList();
        Keep.WORK.execute(() -> {
            Places.Place place = null;
            long n = 0;
            String why = null;
            List<Subtitles.Match> found = Collections.emptyList();
            try {
                Spot held = s.hold();
                try {
                    FileItem f = held.source.stat(held.path, Stop.NEVER);
                    n = f == null ? 0 : f.size;
                    place = Keep.places(context).get(s, n);
                    found = subtitles(held);
                } finally {
                    held.release();
                }
            } catch (IOException e) {
                why = e.getMessage();
            }
            Places.Place p = place;
            long bytes = n;
            String wrong = why;
            List<Subtitles.Match> all = found;
            Keep.MAIN.post(() -> {
                if (at < 0 || spot() != s || session == null) return;
                size = bytes;
                problem = wrong;
                lines = all;
                with = p == null ? new HashMap<>() : new HashMap<>(p.with);
                if (wrong == null) start(p == null ? 0 : Places.start(p, p.of));
                String wish = with.get("lines");
                for (Subtitles.Match m : lines) if (wish == null || m.file.path.equals(wish)) {
                    load(m);
                    break;
                }
                show();
            });
        });
    }

    private static List<Subtitles.Match> subtitles(Spot s) {
        List<FileItem> beside = new ArrayList<>(), inside = new ArrayList<>();
        try {
            s.source.list(FilePath.parent(s.path), beside::add, Stop.NEVER);
            for (FileItem f : beside) if (f.folder && Subtitles.isFolder(f.name)) s.source.list(f.path, inside::add, Stop.NEVER);
        } catch (IOException e) {
            // The film plays without them.
        }
        return Subtitles.match(s.name(), beside, inside, Locale.getDefault().getLanguage());
    }

    private void load(Subtitles.Match m) {
        Spot s = spot();
        Keep.WORK.execute(() -> {
            Subtitles read = null;
            try {
                Spot held = s.hold();
                try (SeekableByteChannel in = held.source.open(m.file.path, Stop.NEVER)) {
                    read = Subtitles.parse(Documents.text(Documents.all(in, Subtitles.MOST_BYTES, Stop.NEVER), Keep.GUESS), FilePath.ending(m.file.name));
                } finally {
                    held.release();
                }
            } catch (IOException e) {
                // Then it has none.
            }
            Subtitles got = read;
            Keep.MAIN.post(() -> {
                if (at >= 0 && spot() == s) subtitles = got;
            });
        });
    }

    private void start(long from) {
        resumed = from;
        player = new Player(context, spot(), true, from, session.take(), settings.getFloat("film.speed", 1), this);
        if (view != null) view.setPlayer(player);
    }

    private void stopPlayer() {
        if (player == null) return;
        keep();
        if (view != null) view.setPlayer(null);
        player.close();
        player = null;
    }

    /** Remembers where it stands. */
    private void keep() {
        if (player == null || !player.ready() || size < 0) return;
        long length = player.length();
        if (length <= 0) return;
        Places.Place p = Places.goesOn(length, false) ? Places.film(player.over() ? length : player.at(), length, with, System.currentTimeMillis())
                : with.isEmpty() ? null : new Places.Place(0, length, System.currentTimeMillis(), with);
        Keep.places(context).put(spot(), size, p);
        Keep.write(context);
    }

    private final Runnable keeps = new Runnable() {
        @Override
        public void run() {
            keep();
            Keep.MAIN.postDelayed(this, KEEP_EVERY);
        }
    };

    private final Runnable ticks = new Runnable() {
        @Override
        public void run() {
            Keep.MAIN.removeCallbacks(this);
            if (view == null || player == null) return;
            long now = player.at();
            view.captions.show(subtitles == null ? Collections.emptyList() : subtitles.at(now - delay));
            if (time != null) time.setText(clock(now) + " / " + clock(player.length()));
            if (bar != null && !drags) bar.setProgress((int) now);
            if (player.playing()) Keep.MAIN.postDelayed(this, 50);
        }
    };

    private static String clock(long ms) {
        long s = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }

    @Override
    public void changed(Player p) {
        if (p != player) return;
        view.setSize(p.width(), p.height());
        if (p.playing() != wasPlaying) {
            wasPlaying = p.playing();
            Keep.MAIN.removeCallbacks(keeps);
            if (wasPlaying) {
                Keep.MAIN.postDelayed(keeps, KEEP_EVERY);
            } else {
                keep();
                session.give(true);
            }
            view.setKeepScreenOn(wasPlaying);
        }
        session.state(p.playing(), p.waiting(), p.at(), p.speed());
        show();
    }

    private void show() {
        if (view == null) return;
        if (title != null) {
            title.setText(spot().name() + (problem != null ? "\n" + problem : player != null && player.problem() != null ? "\n" + player.problem() : player != null && player.waiting() ? "\n…" : "")
                    + "\nsubtitles " + lines.size() + " sounds " + (player == null ? 0 : player.sounds().size()));
            toggle.setText(player != null && player.playing() ? "Pause" : "Play");
            again.setVisibility(resumed > 0 ? View.VISIBLE : View.GONE);
            again.setText("Goes on at " + clock(resumed) + ". Start over");
            if (player != null) bar.setMax((int) player.length());
        }
        ticks.run();
    }

    @Override
    public void ended(Player p) {
        keep();
        next();
    }

    @Override
    void show(ViewGroup top, ViewGroup bottom) {
        if (view != null) view.setPlayer(null);
        top.removeAllViews();
        Activity a = host.top();
        view = new FilmView(a);
        view.setPlayer(player);
        LinearLayout desk = new LinearLayout(bottom == null ? a : host.bottom());
        desk.setOrientation(LinearLayout.VERTICAL);
        title = new TextView(desk.getContext());
        title.setTextColor(-1);
        time = new TextView(desk.getContext());
        time.setTextColor(-1);
        LinearLayout row = new LinearLayout(desk.getContext());
        toggle = button(row, "Play", () -> {
            if (player == null) return;
            if (player.playing()) pause();
            else play();
        });
        button(row, "-10", () -> seek(player.at() - 10_000));
        button(row, "+10", () -> seek(player.at() + 10_000));
        button(row, "Previous", this::previous);
        button(row, "Next", this::next);
        button(row, "Fill", () -> view.setFit(FilmView.Fit.FILL));
        button(row, "1.5", () -> player.setSpeed(player.speed() == 1 ? 1.5f : 1));
        again = button(row, "Start over", () -> {
            seek(0);
            resumed = 0;
            show();
        });
        bar = new SeekBar(desk.getContext());
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int v, boolean user) {
                if (user && player != null) player.seek(v, !drags);
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {
                drags = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
                drags = false;
                if (player != null) player.seek(b.getProgress(), true);
            }
        });
        desk.addView(title);
        desk.addView(time);
        desk.addView(bar);
        desk.addView(row);
        if (bottom == null) {
            LinearLayout both = new LinearLayout(a);
            both.setOrientation(LinearLayout.VERTICAL);
            both.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
            both.addView(desk, new LinearLayout.LayoutParams(-1, -2));
            top.addView(both);
        } else {
            top.addView(view, new FrameLayout.LayoutParams(-1, -1));
            bottom.removeAllViews();
            bottom.addView(desk);
        }
        show();
    }

    private static Button button(LinearLayout row, String text, Runnable run) {
        Button b = new Button(row.getContext());
        b.setText(text);
        b.setOnClickListener(v -> run.run());
        row.addView(b);
        return b;
    }

    @Override
    public void play() {
        if (player != null && session.take()) player.play();
    }

    @Override
    public void pause() {
        if (player != null) player.pause();
    }

    @Override
    public void next() {
        go(at + 1);
    }

    @Override
    public void previous() {
        go(at - 1);
    }

    private void go(int to) {
        if (to < 0 || to >= films.size()) return;
        stopPlayer();
        at = to;
        open();
        show();
    }

    @Override
    public void seek(long ms) {
        if (player == null) return;
        player.seek(ms, true);
        keep();
        ticks.run();
    }

    @Override
    boolean key(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_X:
                if (player != null && player.playing()) pause();
                else play();
                return true;
            case KeyEvent.KEYCODE_BUTTON_L2:
                seek(player.at() - 10_000);
                return true;
            case KeyEvent.KEYCODE_BUTTON_R2:
                seek(player.at() + 10_000);
                return true;
            default:
                return false;
        }
    }

    @Override
    String save() {
        keep();
        return spot().save();
    }

    @Override
    void close() {
        stopPlayer();
        session.close();
        Keep.MAIN.removeCallbacks(keeps);
        Keep.MAIN.removeCallbacks(ticks);
        at = -1;
        view = null;
    }
}
