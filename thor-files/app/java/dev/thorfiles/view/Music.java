package dev.thorfiles.view;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import dev.thorfiles.fs.Spot;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The music that plays, one for the whole app. Screens come and go while it goes on; {@link MusicService} keeps the app
 * alive for it. Belongs to the main thread.
 */
final class Music implements Player.Watcher, Session.Orders {
    private static final long KEEP_EVERY = 10_000;
    /** Behind this, "previous" goes to the start of the song first. */
    private static final long AGAIN_AFTER = 4_000;

    private static Music music;

    final PlayQueue<Song> queue = new PlayQueue<>();
    private final Context context;
    private final SharedPreferences settings;
    private final List<Runnable> watchers = new CopyOnWriteArrayList<>();
    private Session session;
    private Player player;
    /** Songs in a row that didn't play, so that a folder full of them doesn't go round forever. */
    private int failed;
    private long sleepAt;
    private boolean sleepAfterSong, wasPlaying, byItself;

    private Music(Context c) {
        context = c.getApplicationContext();
        settings = Keep.settings(context);
        queue.setShuffle(settings.getBoolean("music.shuffle", false));
        queue.setRepeat(PlayQueue.Repeat.valueOf(settings.getString("music.repeat", "OFF")));
    }

    static Music get(Context c) {
        if (music == null) music = new Music(c);
        return music;
    }

    /** Runs when anything about the music changed. */
    void watch(Runnable changed) {
        watchers.add(changed);
    }

    void forget(Runnable changed) {
        watchers.remove(changed);
    }

    private void tell() {
        for (Runnable r : watchers) r.run();
    }

    /** Whether there is anything to show. */
    boolean on() {
        return queue.current() != null;
    }

    Song song() {
        return queue.current();
    }

    Session session() {
        return session;
    }

    boolean playing() {
        return player != null && player.playing();
    }

    boolean waiting() {
        return player != null && player.waiting();
    }

    String problem() {
        return player == null ? null : player.problem();
    }

    long at() {
        return player == null ? 0 : player.at();
    }

    long length() {
        return player == null ? 0 : player.length() > 0 ? player.length() : song() == null ? 0 : song().length;
    }

    float speed() {
        return player == null ? 1 : player.speed();
    }

    /** Plays these from the one at start on. If that one plays already, it just goes on. */
    void open(List<Spot> songs, int start) {
        Spot want = songs.get(start);
        boolean same = on() && song().spot.equals(want) && player != null && player.problem() == null;
        List<Song> all = new ArrayList<>();
        for (Spot s : songs) all.add(s.equals(want) && same ? song() : new Song(s));
        queue.set(all, start);
        byItself = false;
        if (same) {
            tell();
            return;
        }
        begin(true);
    }

    void jump(int index) {
        queue.jump(index);
        byItself = false;
        begin(true);
    }

    private void begin(boolean play) {
        endSong();
        Song s = song();
        if (s == null) {
            stop();
            return;
        }
        if (session == null) session = new Session(context, false, this);
        boolean go = play && session.take();
        Keep.WORK.execute(() -> {
            Song r = s.read ? s : Song.read(s.spot);
            Places.Place p = Places.goesOn(r.length, true) ? Keep.places(context).get(s.spot, r.size) : null;
            Keep.MAIN.post(() -> {
                if (song() != s || player != null) return;
                take(s, r);
                float speed = Places.goesOn(r.length, true) ? settings.getFloat("music.speed", 1) : 1;
                player = new Player(context, s.spot, false, p == null ? 0 : Places.start(p, p.of), go, speed, this);
                session.title(s.name(), s.artist, s.album, s.length, s.cover);
                changed(player);
            });
        });
        tell();
    }

    private static void take(Song s, Song r) {
        if (s == r) return;
        s.title = r.title;
        s.artist = r.artist;
        s.album = r.album;
        s.length = r.length;
        s.size = r.size;
        s.cover = r.cover;
        s.lyrics = r.lyrics;
        s.read = true;
    }

    private void endSong() {
        if (player == null) return;
        keep();
        player.close();
        player = null;
        // Only the one that plays needs its picture.
        for (Song s : queue.items()) {
            if (s == song() || s.cover == null) continue;
            s.cover = null;
            s.read = false;
        }
    }

    /** Remembers where a long one stands. */
    private void keep() {
        Song s = song();
        if (player == null || !player.ready() || s == null || s.size < 0 || !player.spot.equals(s.spot)) return;
        long length = player.length();
        if (!Places.goesOn(length, true)) return;
        Keep.places(context).put(s.spot, s.size, Places.film(player.over() ? length : player.at(), length, null, System.currentTimeMillis()));
        Keep.write(context);
    }

    private final Runnable keeps = new Runnable() {
        @Override
        public void run() {
            keep();
            Keep.MAIN.postDelayed(this, KEEP_EVERY);
        }
    };

    @Override
    public void changed(Player p) {
        if (p != player) return;
        if (p.ready()) failed = 0;
        // Nobody picked this song, so the next one plays instead.
        if (p.problem() != null && byItself && ++failed < Math.min(20, queue.size()) && queue.next(false) != null) {
            begin(true);
            return;
        }
        if (p.playing() != wasPlaying) {
            wasPlaying = p.playing();
            Keep.MAIN.removeCallbacks(keeps);
            if (wasPlaying) {
                Keep.MAIN.postDelayed(keeps, KEEP_EVERY);
                serve();
            } else {
                keep();
            }
        }
        session.state(p.playing(), p.waiting(), p.at(), p.speed());
        tell();
    }

    private void serve() {
        try {
            context.startForegroundService(new Intent(context, MusicService.class));
        } catch (IllegalStateException e) {
            // Android doesn't allow it at this moment. The music plays, and the next start tries again.
            Log.w("FileDeck", "The music has no service: " + e.getMessage());
        }
    }

    @Override
    public void ended(Player p) {
        if (p != player) return;
        keep();
        if (sleepAfterSong) {
            sleepAfterSong = false;
            pause();
            tell();
            return;
        }
        byItself = true;
        if (queue.next(true) != null) begin(true);
        else tell();
    }

    // ---------- what can be asked of it ----------

    void toggle() {
        if (playing()) pause();
        else play();
    }

    @Override
    public void play() {
        if (!on()) return;
        if (session == null || player == null || player.problem() != null) {
            begin(true);
            return;
        }
        if (session.take()) player.play();
    }

    @Override
    public void pause() {
        if (player != null) player.pause();
    }

    @Override
    public void next() {
        byItself = false;
        if (queue.next(false) != null) begin(true);
    }

    @Override
    public void previous() {
        byItself = false;
        if (at() > AGAIN_AFTER || queue.previous() == null) seek(0);
        else begin(true);
    }

    @Override
    public void seek(long ms) {
        if (player == null) return;
        player.seek(ms, true);
        keep();
    }

    void setSpeed(float s) {
        if (player == null) return;
        settings.edit().putFloat("music.speed", s).apply();
        player.setSpeed(s);
    }

    void setShuffle(boolean on) {
        queue.setShuffle(on);
        settings.edit().putBoolean("music.shuffle", on).apply();
        tell();
    }

    void setRepeat(PlayQueue.Repeat r) {
        queue.setRepeat(r);
        settings.edit().putString("music.repeat", r.name()).apply();
        tell();
    }

    void remove(int index) {
        if (queue.remove(index)) begin(playing());
        tell();
    }

    void move(int from, int to) {
        queue.move(from, to);
        tell();
    }

    /** Behind the current one, or at the end. */
    void add(Spot s, boolean next) {
        queue.add(new Song(s), next);
        if (queue.size() == 1) begin(true);
        tell();
    }

    private final Runnable sleeps = () -> {
        sleepAt = 0;
        pause();
        tell();
    };

    /** Pauses after so many minutes; 0: never, -1: after this song. */
    void sleep(int minutes) {
        Keep.MAIN.removeCallbacks(sleeps);
        sleepAfterSong = minutes < 0;
        sleepAt = minutes > 0 ? System.currentTimeMillis() + minutes * 60_000L : 0;
        if (minutes > 0) Keep.MAIN.postDelayed(sleeps, minutes * 60_000L);
        tell();
    }

    /** Minutes until it pauses; 0: never, -1: after this song. */
    int sleeps() {
        return sleepAfterSong ? -1 : sleepAt == 0 ? 0 : (int) Math.max(1, (sleepAt - System.currentTimeMillis() + 59_999) / 60_000);
    }

    /** Ends the music and empties the list. */
    void stop() {
        endSong();
        queue.set(new ArrayList<>(), 0);
        Keep.MAIN.removeCallbacks(keeps);
        sleep(0);
        wasPlaying = false;
        if (session != null) session.close();
        session = null;
        context.stopService(new Intent(context, MusicService.class));
        tell();
    }
}
