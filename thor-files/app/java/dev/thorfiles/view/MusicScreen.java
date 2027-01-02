package dev.thorfiles.view;

import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.nav.Order;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** The music that plays: its cover and words on top, its controls and the list below. It goes on without this screen. */
final class MusicScreen extends DeskScreen {
    private static final long TICK = 200, STEP = 10_000, LEFT_ALONE = 6_000;
    /** So much heavier are the letters of the line that is sung. */
    private static final int STRONGER = 150;
    /** Room for the ring beside the words, in dp. */
    private static final int ASIDE = 8;
    private static final String SONGS = "songs", OPTIONS = "options";
    private static final int[] SLEEPS = {0, 15, 30, 45, 60, 90, -1};
    /** The one that is open. One is enough, because there is only one music. */
    private static MusicScreen open;

    private final Music music = Music.get();
    private final Runnable watcher = this::show, ticks = this::tick;
    private StopSwitch looking;
    private long touched;

    private FrameLayout stage;
    private CoverView cover;
    private TextView big, from;
    private LinearLayout words;
    private ScrollView verses;
    private Timeline time;
    private Btn toggle, shuffle, repeat, before, after, more;
    private Lines songs;
    private Subtitles lyrics;
    private Song shown;
    private List<Song> listed = Collections.emptyList();
    private boolean there;
    private int line = -1, now = -1;

    /** what: a song to play, or null for the music that plays or that played last. */
    MusicScreen(Opening what) {
        if (open != null) open.close();
        open = this;
        lists = true;
        music.watch(watcher);
        music.seen(true);
        if (what == null || what.state != null) {
            // After a restart nothing starts to play by itself.
            music.comeBack();
            return;
        }
        List<Spot> all = new ArrayList<>();
        int at = 0;
        for (FileItem f : what.around) {
            boolean it = f.path.equals(what.item.path);
            if (!it && Kind.of(f) != Kind.AUDIO) continue;
            if (it) at = all.size();
            all.add(new Spot(what.file.source, f.path));
        }
        if (all.isEmpty()) all.add(what.file);
        music.open(all, at);
        if (all.size() < 2) around(what);
    }

    /** From other places than a pane, only the song itself is known. The others in its folder follow it. */
    private void around(Opening what) {
        looking = Work.run(stop -> {
            List<FileItem> all = new ArrayList<>();
            what.file.source.list(FilePath.parent(what.item.path), f -> {
                if (!f.folder && Kind.of(f) == Kind.AUDIO) all.add(f);
            }, stop);
            List<Spot> spots = new ArrayList<>();
            for (FileItem f : Order.NORMAL.sort(all)) spots.add(new Spot(what.file.source, f.path));
            return spots;
        }, all -> music.around(what.file, all), e -> { });
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), low = bottom == null ? k : Kit.of(bottom).pane(true);
        shown = null;
        listed = Collections.emptyList();
        there = false;
        stage = new FrameLayout(k.context);
        stage.setBackgroundColor(k.look.ground);
        desk(low, top, bottom, stage, controls(low, bottom == null));
        show();
    }

    private View stage(Kit k) {
        cover = new CoverView(k, Icons.AUDIO, k.look.kind(Kind.AUDIO));
        cover.setOnClickListener(v -> {
            if (alone()) tapped();
            else music.toggle();
        });
        big = k.pad(k.text(one() ? Type.TITLE : Type.HUGE, ""), ASIDE, 0);
        from = k.pad(k.text(Type.BODY, "", k.look.dim), ASIDE, 0);
        words = k.column();
        k.pad(words, 0, 12);
        verses = k.scroll(words);
        LinearLayout texts = k.column(big, k.gap(4), from, k.gap(12), k.growDown(verses));
        texts.setGravity(Gravity.CENTER_VERTICAL);
        int match = ViewGroup.LayoutParams.MATCH_PARENT, wrap = ViewGroup.LayoutParams.WRAP_CONTENT;
        LinearLayout l = new LinearLayout(k.context);
        l.setGravity(Gravity.CENTER_VERTICAL);
        k.pad(l, one() ? 20 : 36, one() ? 16 : 30);
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, wrap, one() ? 1 : 0.9f), right = new LinearLayout.LayoutParams(0, match, 1);
        right.leftMargin = k.dp((one() ? 18 : 36) - ASIDE);
        l.addView(cover, left);
        l.addView(texts, right);
        return l;
    }

    @Override
    protected void arrange() {
        super.arrange();
        if (cover == null) return;
        cover.ring(!alone());
        cover.setContentDescription(alone() ? "Show the controls" : "Play or pause");
    }

    /** On a single display, with the controls put away. */
    private boolean alone() {
        return one() && !bars;
    }

    private View controls(Kit k, boolean one) {
        time = new Timeline(k, music::toggle, (v, done) -> music.seek(v, done));
        toggle = k.mainButton(Icons.PLAY, "Play", music::toggle);
        shuffle = k.iconButton(Icons.SHUFFLE, "Shuffle", () -> music.setShuffle(!music.queue.shuffle()));
        repeat = k.iconButton(Icons.REPEAT, "Repeat", this::repeat);
        before = k.iconButton(Icons.PREVIOUS, "Previous song", music::previous);
        after = k.iconButton(Icons.NEXT, "Next song", music::next);
        more = k.iconButton(Icons.MORE, "Menu", this::menu);
        return bar(k, one, time, keys(k, toggle, Arrays.asList(shuffle, before), Arrays.asList(after, repeat)), null, more);
    }

    private void repeat() {
        PlayQueue.Repeat[] all = PlayQueue.Repeat.values();
        music.setRepeat(all[(music.queue.repeat().ordinal() + 1) % all.length]);
        switch (music.queue.repeat()) {
            case OFF:
                Say.it("It stops after the last song.");
                break;
            case ALL:
                Say.it("After the last song it starts again.");
                break;
            case ONE:
                Say.it("This song plays again and again.");
                break;
            default:
                throw new IllegalStateException();
        }
    }

    /** Brings everything on the displays up to date. */
    private void show() {
        if (!there()) return;
        Kit k = Kit.of(stage);
        Song s = music.song();
        boolean came = s != null && !there;
        if (s == null) {
            if (there) changed();
            there = false;
            shown = null;
            Kit.fill(stage, k.empty(Icons.AUDIO, "No music", "Open a song in any folder. All songs of that folder then play one after the other, also while you do something else.", null));
        } else if (came) {
            there = true;
            Kit.fill(stage, stage(k));
            arrange();
        }
        List<Song> all = music.queue.items();
        if (tabs.now() == null || !same(all)) {
            listed = new ArrayList<>(all);
            tabs.set(Arrays.asList(new Tabs.Tab(SONGS, "Songs", Icons.LIST, this::songs), new Tabs.Tab(OPTIONS, "Options", Icons.SETTINGS, this::options)), tab);
        }
        boolean playing = music.playing();
        toggle.icon(playing ? Icons.PAUSE : Icons.PLAY).label(playing ? "Pause" : "Play").enabled(s != null);
        for (Btn b : Arrays.asList(before, after, more)) b.enabled(s != null);
        shuffle.on(music.queue.shuffle());
        repeat.on(music.queue.repeat() != PlayQueue.Repeat.OFF).badge(music.queue.repeat() == PlayQueue.Repeat.ONE ? "1" : null);
        name.setText(s == null ? "No music" : s.name());
        note.setText(s == null ? "" : music.problem() != null ? music.problem() : note(s));
        note.setTextColor(music.problem() != null ? k.look.bad : k.look.dim);
        note.setVisibility(note.length() == 0 ? View.GONE : View.VISIBLE);
        if (s != null) {
            big.setText(s.name());
            from.setText(music.problem() != null ? music.problem() : s.from());
            from.setVisibility(from.length() == 0 ? View.GONE : View.VISIBLE);
            cover.picture(s.cover);
            if (s != shown || s.lyrics != lyrics) verses(k, s);
            if (s != shown) changed();
            shown = s;
        }
        if (songs != null && music.queue.index() != now) {
            int old = now;
            now = music.queue.index();
            songs.changed(old);
            songs.changed(now);
            if (System.currentTimeMillis() - touched > LEFT_ALONE) songs.row(now);
        } else if (songs != null) {
            songs.changed(now);
        }
        if (came) arrived(toggle);
        keepOn(playing && s != null && s.lyrics != null);
        tick();
    }

    private String note(Song s) {
        String place = (music.queue.index() + 1) + " of " + music.queue.size(), who = s.from();
        int sleeps = music.sleeps();
        String sleep = sleeps == 0 ? "" : sleeps < 0 ? " · pauses after this song" : " · pauses in " + Texts.count(sleeps, "minute", "minutes");
        return (who.isEmpty() ? "Song " + place : who + " · " + place) + sleep;
    }

    private boolean same(List<Song> all) {
        if (all.size() != listed.size()) return false;
        for (int i = 0; i < all.size(); i++) if (all.get(i) != listed.get(i)) return false;
        return true;
    }

    // The words of a song.

    private void verses(Kit k, Song s) {
        lyrics = s.lyrics;
        line = -1;
        words.removeAllViews();
        int n = lyrics == null ? 0 : lyrics.count();
        verses.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
        for (int i = 0; i < n; i++) {
            Subtitles.Cue c = lyrics.get(i);
            words.addView(new Verse(k, one() ? Type.BODY : Type.TITLE, c.text, () -> {
                music.seek(c.from);
                music.play();
            }));
        }
        verses.scrollTo(0, 0);
    }

    /** A line of the words. A press plays from there. */
    private static final class Verse extends TextView implements PadView {
        Verse(Kit k, Type type, String s, Runnable go) {
            super(k.context);
            type.on(this);
            setText(s);
            setTextColor(k.look.dim);
            k.pad(this, ASIDE, 5);
            setOnClickListener(v -> go.run());
            setDefaultFocusHighlightEnabled(false);
        }

        @Override
        public boolean press(Press p) {
            return false;
        }

        @Override
        public String hint() {
            return "Play from here";
        }
    }

    private void tick() {
        Work.never(ticks);
        if (!there()) return;
        long at = music.at();
        time.show(at, music.song() == null || music.problem() != null ? 0 : music.length());
        if (lyrics != null && there) {
            int i = lyrics.last(at);
            if (i != line) {
                Kit k = Kit.of(stage);
                if (line >= 0) say((TextView) words.getChildAt(line), k.look.dim, -STRONGER);
                line = i;
                if (i >= 0) {
                    View v = words.getChildAt(i);
                    say((TextView) v, k.accent, STRONGER);
                    verses.smoothScrollTo(0, Math.max(0, v.getTop() + v.getHeight() / 2 - verses.getHeight() * 2 / 5));
                }
            }
        }
        if (music.playing()) Work.later(TICK, ticks);
    }

    private static void say(TextView v, int color, int heavier) {
        v.setTextColor(color);
        v.setTypeface(Typeface.create(v.getTypeface(), v.getTypeface().getWeight() + heavier, false));
    }

    // The lists.

    private View songs(Kit k) {
        now = music.queue.index();
        songs = new Lines(k, new Songs(k));
        songs.onScroll(() -> touched = System.currentTimeMillis());
        songs.row(Math.max(0, now));
        touched = 0;
        return songs;
    }

    private final class Songs extends Lines.Adapter {
        private final Kit k;

        Songs(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return listed.size();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, false);
        }

        @Override
        public View make(Kit k, int kind) {
            return k.row(Icons.AUDIO, "", null);
        }

        @Override
        public void bind(View v, int i) {
            Song s = listed.get(i);
            music.look(s, () -> {
                if (songs != null) songs.bindAgain();
            });
            boolean it = i == music.queue.index();
            Icon icon = it && music.playing() ? Icons.VOLUME : Icons.AUDIO;
            ((Row) v).onIcon(null).icon(icon, k.look.kind(Kind.AUDIO)).title(s.name()).note(s.from().isEmpty() ? null : s.from()).end(s.length > 0 ? Texts.length(s.length) : null).marked(it);
        }

        @Override
        public Object id(int i) {
            return listed.get(i);
        }

        @Override
        public void click(int i) {
            if (i == music.queue.index() && music.problem() == null) music.toggle();
            else music.jump(i);
        }

        @Override
        public void hold(int i) {
            Song s = listed.get(i);
            int at = music.queue.index();
            Menu m = new Menu(s.name());
            if (i != at) m.add(Icons.NEXT, "Play next", () -> music.move(i, i > at ? at + 1 : at));
            if (i > 0) m.add(Icons.CHEVRON_UP, "Move up", () -> music.move(i, i - 1));
            if (i < listed.size() - 1) m.add(Icons.CHEVRON_DOWN, "Move down", () -> music.move(i, i + 1));
            m.add(Icons.FOLDER, "Show in its folder", () -> Deck.showItem(s.spot));
            m.add(Icons.CLOSE, "Remove from the list", () -> music.remove(i));
            Boxes.show(m, s.spot);
        }

        @Override
        public boolean press(Press p, int i) {
            if (!p.is(Press.Key.Y)) return false;
            hold(i);
            return true;
        }

        @Override
        public String hint(int i) {
            return i == music.queue.index() ? music.playing() ? "Pause" : "Play" : "Play";
        }
    }

    private View options(Kit k) {
        songs = null;
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        String[] names = new String[SLEEPS.length];
        int sleeps = music.sleeps(), chosen = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = SLEEPS[i] == 0 ? "Off" : SLEEPS[i] < 0 ? "After this song" : "In " + SLEEPS[i] + " minutes";
            if (sleeps < 0 ? SLEEPS[i] < 0 : sleeps > 0 && SLEEPS[i] >= sleeps && chosen == 0) chosen = i;
        }
        l.addView(k.choice("Sleep timer", "Pauses the music by itself", names, chosen, i -> music.sleep(SLEEPS[i])));
        l.addView(k.slide("Speed for audiobooks and podcasts", 50, 300, 10, music.speed(), v -> v / 100 + "." + v % 100 / 10 + "×", (v, done) -> {
            if (done) music.setSpeed(v);
        }).note("For everything that is longer than 20 minutes. Songs always play as they are."));
        if (music.song() == null) return k.scroll(l);
        l.addView(k.link(Icons.OPEN_WITH, "Open with another app", null, this::elsewhere));
        if (one()) l.addView(k.link(Icons.MORE, "More for this file", "Details, share, rename, delete", this::menu));
        l.addView(k.link(Icons.STOP, "Stop and clear the list", null, music::stop));
        return k.scroll(l);
    }

    private void elsewhere() {
        Song s = music.song();
        if (s == null || s.item == null) return;
        music.pause();
        Deck.openElsewhere(s.spot, s.item);
    }

    private void menu() {
        Song s = music.song();
        if (s != null && s.item != null) Deck.menu(new Pick(null, s.spot.source, FilePath.parent(s.spot.path), Collections.singletonList(s.item), null));
    }

    private void by(long ms) {
        if (music.length() > 0) music.seek(Math.max(0, Math.min(music.length() - 500, music.at() + ms)));
    }

    // The controller.

    @Override
    protected boolean press(Press p) {
        if (p.is(Press.Key.X) || p.is(Press.Key.A) && alone()) {
            if (!p.again) music.toggle();
        } else if (p.is(Press.Key.L1)) {
            music.previous();
        } else if (p.is(Press.Key.R1)) {
            music.next();
        } else if (p.same(Press.second(Press.Key.L1))) {
            by(-STEP);
        } else if (p.same(Press.second(Press.Key.R1))) {
            by(STEP);
        } else if (p.is(Press.Key.Y)) {
            // A row of the list has a menu of its own.
            if (songs != null && songs.hasFocus()) return false;
            menu();
        } else {
            return super.press(p);
        }
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (music.song() == null) return second ? Collections.emptyList() : hintsWith();
        if (second) return Hints.of("L1/R1", "Back, forward 10 seconds");
        return hintsWith("X", "Play, pause", "L1/R1", "Previous, next song", "Y", "Menu");
    }

    @Override
    protected View first(boolean second) {
        return there() && (second || one()) && music.on() ? toggle : null;
    }

    @Override
    protected void focusMoved() {
        touched = System.currentTimeMillis();
    }

    // Its life.

    @Override
    protected String title() {
        Song s = music.song();
        return s == null ? "Music" : s.name();
    }

    @Override
    protected Spot spot() {
        Song s = music.song();
        return s == null ? null : s.spot;
    }

    /** The list can have private songs while another one plays. */
    @Override
    protected boolean isPrivate() {
        FileSource last = null;
        for (Song s : music.queue.items()) {
            if (s.spot.source == last) continue;
            if (s.isPrivate()) return true;
            last = s.spot.source;
        }
        return false;
    }

    @Override
    protected String save() {
        return "music";
    }

    @Override
    protected void covered(boolean now) {
        music.seen(!now);
    }

    @Override
    protected void detach() {
        Work.never(ticks);
        super.detach();
        stage = null;
        songs = null;
    }

    @Override
    protected void closed() {
        if (looking != null) looking.stop();
        music.forget(watcher);
        if (open != this) return;
        open = null;
        music.seen(false);
    }
}
