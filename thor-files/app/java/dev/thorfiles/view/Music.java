package dev.thorfiles.view;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Sign;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * The music that plays, one for the whole app. Screens come and go while it goes on; {@link MusicService} keeps the app
 * alive for it. Belongs to the main thread.
 */
final class Music implements Player.Watcher, Session.Orders {
    static final String TOOL = "view.music";
    private static final long KEEP_EVERY = 10_000;
    /** Behind this, "previous" goes to the start of the song first. */
    private static final long AGAIN_AFTER = 4_000;
    /** As many songs come back after the app was closed. */
    private static final int KEPT_MOST = 500;
    private static final String SPEED = "music.speed", SHUFFLE = "music.shuffle", REPEAT = "music.repeat", LIST = "music.list", INDEX = "music.index", AT = "music.at";

    private static Music music;

    final PlayQueue<Song> queue = new PlayQueue<>();
    private final Context context = Deck.context();
    private final Prefs prefs = Prefs.of("view");
    private final List<Runnable> watchers = new CopyOnWriteArrayList<>();
    private final Sign sign = new Sign(Icons.AUDIO, () -> Deck.openTool(TOOL)).onStop(this::stop);
    private final ArrayDeque<Song> unnamed = new ArrayDeque<>();
    private boolean naming;
    private final Runnable keeps = this::keepAgain, sleeps = this::fallAsleep;
    private Session session;
    private Player player;
    /** Songs in a row that didn't play, so that a folder full of them doesn't go round forever. */
    private int failed;
    private long sleepAt;
    private boolean sleepAfterSong, wasPlaying, byItself, seen, signed;
    /** Where the current song starts after it came back; -1 for where it stopped the last time, if it is a long one. */
    private long from = -1;

    private Music() {
        queue.setShuffle(prefs.is(SHUFFLE, false));
        queue.setRepeat(PlayQueue.Repeat.valueOf(prefs.text(REPEAT, PlayQueue.Repeat.OFF.name())));
    }

    /** Once when the process starts. Reads nothing yet. */
    static void start() {
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> {
                    if (music != null) music.drop(s -> s.isIn(source));
                });
            }

            @Override
            public void forget(String source, String path) {
                Work.main(() -> {
                    if (music != null && music.on()) music.drop(s -> Places.isAt(s.save(), source, path));
                    else amend(s -> Places.isAt(s, source, path) ? null : s);
                });
            }

            @Override
            public void moved(String source, String from, String toSource, String to) {
                Work.main(() -> {
                    if (music != null && music.on()) {
                        music.follow(source, from, toSource, to);
                        return;
                    }
                    amend(s -> {
                        String now = Spot.moved(s, source, from, toSource, to);
                        return !now.equals(s) && Keep.isPrivate(toSource) ? null : now;
                    });
                });
            }
        });
    }

    static Music get() {
        if (music == null) music = new Music();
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
        sign();
    }

    /** Whether a screen shows the music. Everywhere else a line says that it plays. */
    void seen(boolean now) {
        seen = now;
        sign();
    }

    private void sign() {
        Song s = song();
        boolean show = !seen && s != null && player != null && player.problem() == null;
        if (show) sign.text((playing() ? "" : "Paused: ") + (s.isPrivate() ? "Private music" : s.name()));
        if (show == signed) return;
        signed = show;
        if (show) sign.show();
        else sign.hide();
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
        return player == null ? Math.max(0, from) : player.at();
    }

    long length() {
        Song s = song();
        return player != null && player.length() > 0 ? player.length() : s == null ? 0 : s.length;
    }

    /** In percent. Only for what is long enough to be a book or a show. */
    long speed() {
        return prefs.number(SPEED, 100);
    }

    boolean hasSpeed() {
        return Places.goesOn(length(), true);
    }

    /** Plays these from the one at start on. If that one plays already, it just goes on. */
    void open(List<Spot> songs, int start) {
        Spot want = songs.get(start);
        boolean same = on() && song().spot.equals(want) && player != null && player.problem() == null;
        List<Song> all = new ArrayList<>();
        for (Spot s : songs) all.add(s.equals(want) && same ? song() : new Song(s));
        queue.set(all, start);
        byItself = false;
        from = -1;
        if (!same) begin(true);
        keepList();
        tell();
    }

    /** The other songs of a folder come around the one that was opened, if nothing else happened in the meantime. */
    void around(Spot one, List<Spot> all) {
        int at = all.indexOf(one);
        if (at < 0 || all.size() < 2 || queue.size() != 1 || !song().spot.equals(one)) return;
        List<Song> songs = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) songs.add(i == at ? song() : new Song(all.get(i)));
        queue.set(songs, at);
        keepList();
        tell();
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
        if (session == null) session = new Session(false, this);
        boolean go = play && session.take();
        long first = from;
        from = -1;
        Work.run(stop -> {
            Song r = s.read ? s : Song.read(s.spot);
            Places.Place p = Places.goesOn(r.length, true) ? Keep.places().get(s.spot, r.size) : null;
            return new Object[] {r, first >= 0 ? first : p == null ? 0 : Places.start(p, p.of)};
        }, got -> {
            if (song() != s || player != null) return;
            s.take((Song) got[0]);
            player = new Player(s.spot, false, (long) got[1], go, Places.goesOn(s.length, true) ? speed() / 100f : 1, this);
            title(s);
            changed(player);
        }, e -> { });
        keepList();
        tell();
    }

    private void title(Song s) {
        if (s.isPrivate()) session.title("Private music", null, null, s.length, null);
        else session.title(s.name(), s.artist, s.album, s.length, s.cover);
    }

    private void endSong() {
        if (player == null) return;
        keep();
        player.close();
        player = null;
        wasPlaying = false;
        Work.never(keeps);
        // Only the one that plays needs its picture.
        for (Song s : queue.items()) if (s != song()) s.small();
    }

    /** Remembers where it stands. */
    private void keep() {
        Song s = song();
        if (player == null || !player.ready() || s == null || s.size < 0 || !player.spot.equals(s.spot)) return;
        long length = player.length();
        if (!s.isPrivate()) prefs.put(AT, player.over() ? 0 : player.at());
        if (!Places.goesOn(length, true)) return;
        Keep.places().put(s.spot, s.size, Places.film(player.over() ? length : player.at(), length, null, System.currentTimeMillis()));
        Keep.write();
    }

    private void keepAgain() {
        keep();
        Work.later(KEEP_EVERY, keeps);
    }

    /** The list comes back after the app was closed. Nothing of a private source is in it. */
    private void keepList() {
        StringBuilder b = new StringBuilder();
        List<Song> all = queue.items();
        // The current one and those around it, if there are too many.
        int first = Math.max(0, Math.min(queue.index() - KEPT_MOST / 2, all.size() - KEPT_MOST)), index = 0, n = 0;
        for (int i = first; i < all.size() && n < KEPT_MOST; i++) {
            if (all.get(i).isPrivate()) continue;
            if (i == queue.index()) index = n;
            b.append(Uri.encode(all.get(i).spot.save())).append('\n');
            n++;
        }
        prefs.put(LIST, b.toString()).put(INDEX, index);
        if (song() == null || song().isPrivate()) prefs.put(AT, 0);
    }

    /** Changes the list from before the last restart while nobody has asked for it. to: null for a song that goes. */
    private static void amend(UnaryOperator<String> to) {
        Prefs prefs = Prefs.of("view");
        String list = prefs.text(LIST, "");
        if (list.isEmpty()) return;
        StringBuilder b = new StringBuilder();
        long index = prefs.number(INDEX, 0), at = prefs.number(AT, 0), now = 0;
        int i = 0, n = 0;
        for (String line : list.split("\n")) {
            String s = to.apply(Uri.decode(line));
            if (i++ == index) {
                now = n;
                if (s == null) at = 0;
            }
            if (s == null) continue;
            b.append(Uri.encode(s)).append('\n');
            n++;
        }
        if (!b.toString().equals(list)) prefs.put(LIST, b.toString()).put(INDEX, now).put(AT, at);
    }

    /** Songs have another path now. What plays goes on. */
    private void follow(String source, String from, String toSource, String to) {
        boolean any = false;
        for (Song s : queue.items()) {
            String was = s.spot.save(), now = Spot.moved(was, source, from, toSource, to);
            if (now.equals(was)) continue;
            try {
                Spot there = Spot.parse(now);
                s.spot = there;
                if (s.item != null) s.item = new FileItem(there.path, false, s.item.link, s.item.size, s.item.modified);
            } catch (IOException e) {
                continue; // It went where nobody can reach it.
            }
            any = true;
            if (s != song() || player == null) continue;
            player.spot = s.spot;
            title(s);
        }
        if (!any) return;
        keepList();
        tell();
    }

    /** Brings the last list back without playing it. */
    void comeBack() {
        String list = prefs.text(LIST, "");
        if (on() || list.isEmpty()) return;
        int index = (int) prefs.number(INDEX, 0);
        long at = prefs.number(AT, 0);
        Work.run(stop -> {
            List<Song> all = new ArrayList<>();
            int now = 0, i = 0;
            for (String line : list.split("\n")) {
                try {
                    Spot s = Spot.parse(Uri.decode(line));
                    if (i == index) now = all.size();
                    all.add(new Song(s));
                } catch (IOException e) {
                    // Its source is gone.
                }
                i++;
            }
            return new Object[] {all, now};
        }, got -> {
            @SuppressWarnings("unchecked")
            List<Song> all = (List<Song>) got[0];
            if (on() || all.isEmpty()) return;
            queue.set(all, (int) got[1]);
            from = at;
            begin(false);
        }, e -> { });
    }

    /** Finds the name that a song gives itself, if that is quickly done. The last one that was asked for comes first. */
    void look(Song s, Runnable found) {
        if (s.read || s.named || s.spot.source.can().contains(Can.FAR)) return;
        s.named = true;
        unnamed.push(s);
        if (unnamed.size() > 40) unnamed.removeLast().named = false;
        if (unnamed.size() == 1 && !naming) name(found);
    }

    private void name(Runnable found) {
        Song s = unnamed.poll();
        naming = s != null;
        if (s == null) return;
        Work.run(stop -> Song.named(s.spot), r -> {
            if (!s.read) s.name(r);
            found.run();
            name(found);
        }, e -> name(found));
    }

    private void drop(Predicate<Spot> gone) {
        boolean current = on() && gone.test(song().spot), any = current;
        for (int i = queue.size() - 1; i >= 0; i--) {
            if (!gone.test(queue.items().get(i).spot)) continue;
            any = true;
            queue.remove(i);
        }
        if (!any) return;
        if (current) {
            if (on()) begin(false);
            else stop();
        }
        keepList();
        tell();
    }

    // What the player says.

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
            Work.never(keeps);
            if (wasPlaying) {
                Work.later(KEEP_EVERY, keeps);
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

    // What can be asked of it.

    void toggle() {
        if (playing()) pause();
        else play();
    }

    @Override
    public void play() {
        if (!on()) return;
        if (session == null || player == null || player.problem() != null) begin(true);
        else if (session.take()) player.play();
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
        seek(ms, true);
    }

    void seek(long ms, boolean done) {
        if (player == null) return;
        player.seek(ms, done);
        if (done) keep();
    }

    void setSpeed(long percent) {
        prefs.put(SPEED, percent);
        if (player != null && hasSpeed()) player.setSpeed(percent / 100f);
    }

    void setShuffle(boolean on) {
        queue.setShuffle(on);
        prefs.put(SHUFFLE, on);
        tell();
    }

    void setRepeat(PlayQueue.Repeat r) {
        queue.setRepeat(r);
        prefs.put(REPEAT, r.name());
        tell();
    }

    void remove(int index) {
        if (queue.remove(index)) begin(playing());
        keepList();
        tell();
    }

    void move(int from, int to) {
        queue.move(from, to);
        keepList();
        tell();
    }

    /** Behind the current one, or at the end. */
    void add(List<Spot> songs, boolean next) {
        boolean first = !on();
        for (int i = 0; i < songs.size(); i++) queue.add(new Song(songs.get(next ? songs.size() - 1 - i : i)), next);
        if (first) begin(true);
        keepList();
        tell();
    }

    private void fallAsleep() {
        sleepAt = 0;
        pause();
        tell();
    }

    /** Pauses after so many minutes; 0: never, -1: after this song. */
    void sleep(int minutes) {
        Work.never(sleeps);
        sleepAfterSong = minutes < 0;
        sleepAt = minutes > 0 ? System.currentTimeMillis() + minutes * 60_000L : 0;
        if (minutes > 0) Work.later(minutes * 60_000L, sleeps);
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
        from = -1;
        sleep(0);
        if (session != null) session.close();
        session = null;
        context.stopService(new Intent(context, MusicService.class));
        keepList();
        tell();
    }
}
