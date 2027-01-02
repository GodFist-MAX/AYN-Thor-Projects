package dev.thorfiles.view;

import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A film: its picture on top, with its timeline, buttons and lists below. It goes on where it stopped the last time. */
final class FilmScreen extends FileScreen implements Player.Watcher, Session.Orders, FilmView.Orders {
    private static final long KEEP_EVERY = 10_000, STEP = 10_000, LEAP = 60_000, TICK = 50, NIGHT = 12_000, LEFT_ALONE = 6_000;
    private static final String LINES = "lines", FILMS = "films", OPTIONS = "options", NONE = "none";
    /** The one that is open, for when the app goes away. */
    private static FilmScreen open;

    private final Prefs prefs = Prefs.of("view");
    private final Session session = new Session(true, this);
    private final Runnable keeps = this::keepAgain, ticks = this::tick, night = () -> dark(true);
    private Player player;
    private StopSwitch reading, readingLines;
    /** -1 until the file was looked at. */
    private long size = -1;
    private long resumed, delay, touched;
    private Map<String, String> with = new HashMap<>();
    private List<Subtitles.Match> found = Collections.emptyList();
    private Subtitles subtitles;
    private String problem;
    private boolean wasPlaying, still, ready, isDark;
    private int line = -1;
    /** The list of subtitles has just come up and goes to the current one, whatever the user did last. */
    private boolean fresh;

    private FilmView view;
    private FrameLayout stage;
    private Timeline time;
    private Btn toggle, before, after, over;
    private Lines list;
    private Shade shade;

    FilmScreen(Opening what) {
        super(what, f -> Kind.of(f) == Kind.VIDEO);
        // After a restart nothing starts to play by itself.
        still = what.state != null;
        open = this;
        opened();
    }

    /** The app shows nowhere any more, or the display went dark. */
    static void away() {
        if (open != null) open.pause();
    }

    // The file.

    @Override
    void opened() {
        stopPlayer();
        size = -1;
        resumed = delay = 0;
        problem = null;
        subtitles = null;
        found = Collections.emptyList();
        with = new HashMap<>();
        line = -1;
        ready = false;
        if (reading != null) reading.stop();
        if (readingLines != null) readingLines.stop();
        Spot s = spot();
        reading = Work.run(stop -> {
            FileItem f = source.stat(s.path, stop);
            long n = f == null ? 0 : f.size;
            return new Object[] {n, Keep.places().get(s, n), lines(source, s, stop)};
        }, r -> {
            size = (long) r[0];
            Places.Place p = (Places.Place) r[1];
            @SuppressWarnings("unchecked")
            List<Subtitles.Match> all = (List<Subtitles.Match>) r[2];
            found = all;
            if (p != null) with = new HashMap<>(p.with);
            delay = Long.parseLong(with.getOrDefault("delay", "0"));
            start(p == null ? 0 : Places.start(p, p.of));
            String wish = with.get("lines");
            for (Subtitles.Match m : found) {
                if (wish != null && !beside(m).equals(wish)) continue;
                load(m);
                break;
            }
            build();
        }, e -> {
            problem = Say.why(e);
            show();
        });
        build();
    }

    private static List<Subtitles.Match> lines(FileSource source, Spot s, Stop stop) {
        List<FileItem> beside = new ArrayList<>(), inside = new ArrayList<>();
        try {
            source.list(FilePath.parent(s.path), beside::add, stop);
            for (FileItem f : beside) if (f.folder && Subtitles.isFolder(f.name)) source.list(f.path, inside::add, stop);
        } catch (IOException e) {
            // The film plays without them.
        }
        return Subtitles.match(s.name(), beside, inside, Locale.getDefault().getLanguage());
    }

    /** Where subtitles lie, seen from the film's folder. So they are found again when that gets another path. */
    private String beside(Subtitles.Match m) {
        return m.file.path.substring(FilePath.parent(item().path).length());
    }

    private void load(Subtitles.Match m) {
        with.put("lines", beside(m));
        if (readingLines != null) readingLines.stop();
        readingLines = Work.run(stop -> {
            try (SeekableByteChannel in = source.open(m.file.path, stop)) {
                return Subtitles.parse(Documents.text(Documents.all(in, Subtitles.MOST_BYTES, stop), Keep.GUESS), FilePath.ending(m.file.name));
            }
        }, s -> {
            subtitles = s.count() == 0 ? null : s;
            line = -1;
            if (subtitles == null) Say.it("No subtitles could be read in " + m.file.name + ".");
            else if (tab == null) tab = LINES;
            build();
        }, e -> Say.it("The subtitles couldn't be read. " + Say.why(e)));
    }

    private void start(long from) {
        resumed = from;
        boolean go = !still && session.take();
        player = new Player(spot(), true, from, go, prefs.number("film.speed", 100) / 100f, this);
        tellName();
        if (view != null) view.setPlayer(player);
        still = false;
    }

    private void stopPlayer() {
        if (player == null) return;
        keep();
        if (view != null) view.setPlayer(null);
        player.close();
        player = null;
        wasPlaying = false;
        Work.never(keeps);
        Work.never(ticks);
    }

    /** Remembers where it stands. */
    private void keep() {
        if (player == null || !player.ready() || size < 0) return;
        long length = player.length();
        if (length <= 0) return;
        if (delay != 0) with.put("delay", Long.toString(delay));
        else with.remove("delay");
        long now = System.currentTimeMillis();
        Places.Place p = Places.goesOn(length, false) ? Places.film(player.over() ? length : player.at(), length, with, now)
                : with.isEmpty() ? null : new Places.Place(0, length, now, with);
        Keep.places().put(player.spot, size, p);
        Keep.write();
    }

    private void keepAgain() {
        keep();
        Work.later(KEEP_EVERY, keeps);
    }

    @Override
    void renamed() {
        if (player != null) {
            player.spot = spot();
            tellName();
        }
        show();
    }

    /** The system shows the name, for instance above its own buttons for playing. */
    private void tellName() {
        if (!spot().isPrivate()) session.title(FilePath.stem(item().name), null, null, 0, null);
    }

    // What the player says.

    @Override
    public void changed(Player p) {
        if (p != player) return;
        if (view != null) view.setSize(p.width(), p.height());
        if (p.playing() != wasPlaying) {
            wasPlaying = p.playing();
            Work.never(keeps);
            if (wasPlaying) {
                Work.later(KEEP_EVERY, keeps);
            } else {
                keep();
                session.give(true);
            }
            keepOn(wasPlaying);
            touch();
        }
        session.state(p.playing(), p.waiting(), p.at(), p.speed());
        if (p.ready() && !ready) {
            ready = true;
            String wish = with.get("sound");
            if (wish != null) for (Player.Sound s : p.sounds()) if (Integer.toString(s.track).equals(wish)) p.setSound(s.track);
            if (there() && tabs.shows(OPTIONS)) tabs.fill();
        }
        show();
    }

    @Override
    public void ended(Player p) {
        keep();
        if (prefs.is("film.next", false) && hasNext()) next();
        else show();
    }

    // What can be done.

    @Override
    public void play() {
        if (player != null && session.take()) player.play();
    }

    @Override
    public void pause() {
        if (player != null) player.pause();
    }

    @Override
    public void toggle() {
        if (player == null) return;
        if (player.playing()) pause();
        else if (player.over()) over();
        else play();
        if (there() && one() && !bars) view.flash(player.playing() ? "Plays" : "Paused at " + Texts.length(player.at()));
    }

    @Override
    public void seek(long ms) {
        if (player == null) return;
        player.seek(ms, true);
        keep();
        tick();
    }

    @Override
    public void by(long ms) {
        if (player == null || player.problem() != null) return;
        long to = Math.max(0, player.at() + ms);
        if (player.length() > 0) to = Math.min(to, Math.max(0, player.length() - 500));
        seek(to);
        if (view != null) view.flash((ms < 0 ? "− " : "+ ") + Math.abs(ms) / 1000 + " s    " + Texts.length(to));
    }

    private void over() {
        resumed = 0;
        seek(0);
        play();
        show();
    }

    @Override
    public void tap() {
        if (!there() || !one()) {
            toggle();
            return;
        }
        bars(!bars);
    }

    @Override
    protected void arrange() {
        super.arrange();
        if (view != null) view.ring(!one() || bars);
        fresh = true;
    }

    @Override
    protected void turned() {
        touched = 0;
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), low = bottom == null ? k : Kit.of(bottom).pane(true);
        view = new FilmView(k, this);
        view.setFit(prefs.is("film.fill", false) ? FilmView.Fit.FILL : FilmView.Fit.ALL);
        view.captions.setScale(prefs.number("film.lines", 100) / 100f);
        view.setPlayer(player);
        stage = new FrameLayout(k.context);
        stage.addView(view);
        desk(low, top, bottom, stage, controls(low, bottom == null));
        if (bottom != null) {
            shade = new Shade(low);
            shade.setVisibility(View.GONE);
            bottom.addView(shade, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        build();
    }

    private View controls(Kit k, boolean one) {
        time = new Timeline(k, this::toggle, (v, done) -> {
            touch();
            if (player == null) return;
            player.seek(v, done);
            if (done) keep();
        });
        before = k.iconButton(Icons.PREVIOUS, "Previous film", this::previous);
        after = k.iconButton(Icons.NEXT, "Next film", this::next);
        toggle = k.mainButton(Icons.PLAY, "Play", this::toggle);
        over = k.button(Icons.REFRESH, "Start over", this::over);
        LinearLayout keys = keys(k, toggle, Arrays.asList(before, k.iconButton(ViewIcons.BACK_10, "Back 10 seconds", () -> by(-STEP))),
                Arrays.asList(k.iconButton(ViewIcons.FORWARD_10, "Forward 10 seconds", () -> by(STEP)), after));
        return bar(k, one, time, keys, over, k.iconButton(Icons.MOON, "Darken this display", () -> dark(true)), k.iconButton(Icons.MORE, "Menu", this::menu));
    }

    /** Shows everything anew that depends on the file. */
    private void build() {
        if (!there()) return;
        List<Tabs.Tab> all = new ArrayList<>();
        if (subtitles != null) all.add(new Tabs.Tab(LINES, "Subtitles", Icons.SUBTITLES, this::spoken));
        if (files().size() > 1) all.add(new Tabs.Tab(FILMS, "Films", Icons.VIDEO, this::films));
        all.add(new Tabs.Tab(OPTIONS, "Options", Icons.SETTINGS, this::options));
        tabs.set(all, tab);
        before.enabled(at() > 0);
        after.enabled(hasNext());
        show();
    }

    @Override
    void around() {
        build();
    }

    private View spoken(Kit k) {
        line = -1;
        fresh = true;
        list = new Lines(k, new Spoken(k));
        return list;
    }

    private View films(Kit k) {
        list = null;
        Lines films = new Lines(k, new Films(k));
        films.row(at());
        return films;
    }

    private View options(Kit k) {
        list = null;
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        List<Player.Sound> sounds = player == null ? Collections.emptyList() : player.sounds();
        if (sounds.size() > 1) {
            String[] all = new String[sounds.size()];
            int chosen = 0;
            for (int i = 0; i < all.length; i++) {
                all[i] = sounds.get(i).language == null ? "Track " + (i + 1) : language(sounds.get(i).language) + " (" + (i + 1) + ")";
                if (sounds.get(i).track == player.sound()) chosen = i;
            }
            l.addView(k.choice("Sound", null, all, chosen, i -> {
                player.setSound(sounds.get(i).track);
                with.put("sound", Integer.toString(sounds.get(i).track));
                keep();
            }));
        }
        if (!found.isEmpty()) {
            String[] all = new String[found.size() + 1];
            all[0] = "None";
            int chosen = 0;
            for (int i = 0; i < found.size(); i++) {
                all[i + 1] = found.get(i).file.name;
                if (beside(found.get(i)).equals(with.get("lines"))) chosen = i + 1;
            }
            l.addView(k.choice("Subtitles", null, all, chosen, i -> {
                if (i > 0) {
                    load(found.get(i - 1));
                } else {
                    with.put("lines", NONE);
                    subtitles = null;
                    build();
                }
                keep();
            }));
        }
        if (subtitles != null) {
            l.addView(k.slide("Subtitle timing", -15_000, 15_000, 250, delay, v -> v == 0 ? "As in the file" : String.format(Locale.getDefault(), "%.2f s %s", Math.abs(v) / 1000.0, v > 0 ? "later" : "earlier"), (v, done) -> {
                delay = v;
                tick();
                if (done) keep();
            }));
            l.addView(k.slide("Subtitle size", 60, 220, 10, prefs.number("film.lines", 100), v -> v + " %", (v, done) -> {
                view.captions.setScale(v / 100f);
                if (done) prefs.put("film.lines", v);
            }));
        }
        l.addView(k.slide("Speed", 50, 300, 10, prefs.number("film.speed", 100), v -> v / 100 + "." + v % 100 / 10 + "×", (v, done) -> {
            if (!done) return;
            prefs.put("film.speed", v);
            if (player != null) player.setSpeed(v / 100f);
        }));
        l.addView(k.toggle("Fill the display", "Crops the edges of the picture", prefs.is("film.fill", false), on -> {
            prefs.put("film.fill", on);
            view.setFit(on ? FilmView.Fit.FILL : FilmView.Fit.ALL);
        }));
        if (!one()) l.addView(k.toggle("Darken this display while it plays", "A touch or any button brings it back", prefs.is("film.dark", false), on -> {
            prefs.put("film.dark", on);
            touch();
        }));
        l.addView(k.toggle("Play the next film", "When this one ends", prefs.is("film.next", false), on -> prefs.put("film.next", on)));
        links(k, l);
        return k.scroll(l);
    }


    private static String language(String code) {
        String s = Locale.forLanguageTag(code).getDisplayLanguage();
        return s.isEmpty() ? code : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** What is said in the film. A tap goes there. */
    private final class Spoken extends Lines.Adapter {
        private final Subtitles all = subtitles;
        private final Kit k;

        Spoken(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return all.count();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, true);
        }

        @Override
        public View make(Kit k, int kind) {
            return k.row(null, "", null).compact(true);
        }

        @Override
        public void bind(View v, int i) {
            Subtitles.Cue c = all.get(i);
            ((Row) v).title(c.text.replace('\n', ' ')).end(Texts.length(Math.max(0, c.from + delay))).marked(i == line);
        }

        @Override
        public void click(int i) {
            touch();
            seek(Math.max(0, all.get(i).from + delay));
            play();
        }

        @Override
        public String hint(int i) {
            return "Go there";
        }

        @Override
        public String bubble(int i) {
            return Texts.length(Math.max(0, all.get(i).from + delay));
        }
    }

    private final class Films extends Lines.Adapter {
        private final List<FileItem> all = files();
        private final Places known = Keep.placesNow(() -> {
            if (there() && tabs.shows(FILMS)) tabs.fill();
        });
        private final Kit k;

        Films(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return all.size();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, false);
        }

        @Override
        public View make(Kit k, int kind) {
            return k.row(Icons.VIDEO, "", null);
        }

        @Override
        public void bind(View v, int i) {
            FileItem f = all.get(i);
            Row r = (Row) v;
            r.onIcon(null).icon(Icons.VIDEO, k.look.kind(Kind.VIDEO)).title(f.name).marked(i == at());
            Places.Place p = known == null ? null : known.get(new Spot(source, f.path), f.size);
            boolean some = p != null && p.at > 0 && p.of > 0;
            r.note(Texts.size(f.size) + (some ? " · stopped at " + Texts.length(p.at) + " of " + Texts.length(p.of) : "")).part(some ? p.at / (double) p.of : -1);
            r.picture(Thumbs.get(source, f, k.dp(48), () -> {
                if (v.isAttachedToWindow()) ((Lines) v.getParent()).bindAgain();
            }));
        }

        @Override
        public Object id(int i) {
            return all.get(i).path;
        }

        @Override
        public void click(int i) {
            go(i);
        }

        @Override
        public String hint(int i) {
            return "Play";
        }
    }

    private String said() {
        return problem != null ? problem : player == null ? null : player.problem();
    }

    /** Brings everything on the displays up to date. */
    private void show() {
        if (view == null) return;
        String wrong = said();
        name.setText(item().name);
        boolean message = wrong != null;
        if (message != (view.getParent() == null)) {
            stage.removeAllViews();
            Kit k = Kit.of(stage);
            if (message) {
                View v = k.empty(Icons.VIDEO, "This film can't be played", wrong, k.mainButton(Icons.OPEN_WITH, "Open with another app", this::elsewhere));
                v.setBackgroundColor(k.look.ground);
                stage.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
            } else {
                stage.addView(view);
            }
        }
        boolean playing = player != null && player.playing();
        toggle.icon(playing ? Icons.PAUSE : Icons.PLAY).label(playing ? "Pause" : player != null && player.over() ? "Play again" : "Play").enabled(player != null && !message);
        over.setVisibility(resumed > 0 && !message ? View.VISIBLE : View.GONE);
        String words;
        if (message) words = "It can't be played here.";
        else if (player == null || player.waiting()) words = "Loading…";
        else if (player.silent() || player.ready() && player.sounds().isEmpty()) words = "It has no sound that Android can play. Another app may play it: " + "Options, Open with another app.";
        else if (resumed > 0) words = "Resumed at " + Texts.length(resumed);
        else words = files().size() > 1 ? "Film " + (at() + 1) + " of " + files().size() : Texts.size(item().size);
        note.setText(words);
        tick();
    }

    /** Whether the list goes along with the film. It doesn't while somebody looks for another line in it. */
    private boolean along(int old) {
        if (System.currentTimeMillis() - touched > LEFT_ALONE) return true;
        Stage s = Stage.of(list);
        return s != null && s.focus() != list && old >= list.firstShown() && old <= list.lastShown();
    }

    /** The time, the line that is spoken, and the subtitles on the picture. */
    private void tick() {
        Work.never(ticks);
        if (view == null) return;
        if (player == null || player.problem() != null) {
            time.show(0, 0);
            view.captions.show(Collections.emptyList());
            return;
        }
        long now = player.at();
        view.captions.show(subtitles == null ? Collections.emptyList() : subtitles.at(now - delay));
        time.show(now, player.length());
        if (list != null && subtitles != null) {
            int i = subtitles.last(now - delay);
            if (i != line || fresh) {
                int old = line;
                line = i;
                if (old >= 0) list.changed(old);
                if (i >= 0) list.changed(i);
                if (i >= 0 && (fresh || along(old))) {
                    // A few lines of what comes next stay in sight.
                    list.row(Math.min(i + 3, subtitles.count() - 1));
                    list.row(i);
                    fresh = false;
                }
            }
        }
        if (player.playing()) Work.later(TICK, ticks);
    }

    // The display with the controls in the dark.

    /** Somebody is here, so the lists stay where they are and the controls stay bright. */
    private void touch() {
        touched = System.currentTimeMillis();
        Work.never(night);
        if (prefs.is("film.dark", false) && player != null && player.playing()) Work.later(NIGHT, night);
    }

    private void dark(boolean on) {
        Work.never(night);
        if (shade == null || on == isDark) return;
        isDark = on;
        shade.setVisibility(on ? View.VISIBLE : View.GONE);
        Stage s = Stage.of(shade);
        if (on) {
            shade.before = s.focus();
            s.focus(shade);
        } else {
            s.focus(shade.before);
            touch();
        }
        changed();
    }

    /** In the dark, the line with the buttons has no place where it shows. */
    @Override
    protected ViewGroup hintsPlace() {
        return isDark ? shade.nowhere : null;
    }

    /** Black over everything. The first touch only takes it away. */
    private final class Shade extends FrameLayout implements PadView {
        final FrameLayout nowhere;
        /** What had the focus. */
        View before;

        Shade(Kit k) {
            super(k.context);
            setBackgroundColor(0xFF000000);
            setContentDescription("The controls are dark. Touch them to bring them back.");
            nowhere = new FrameLayout(k.context);
            addView(nowhere, new LayoutParams(0, 0));
        }

        @Override
        public boolean press(Press p) {
            return false;
        }

        @Override
        public boolean ring(Rect out) {
            out.set(-1000, -1000, -900, -900);
            return true;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) dark(false);
            return true;
        }
    }

    @Override
    protected void focusMoved() {
        touch();
    }

    @Override
    protected boolean press(Press p) {
        if (isDark) {
            // The buttons work in the dark, and everything that needs to be seen brings the light back.
            boolean plays = p.is(Press.Key.X) || p.second && (p.key == Press.Key.L1 || p.key == Press.Key.R1);
            if (!plays) {
                dark(false);
                return true;
            }
        }
        touch();
        if (p.is(Press.Key.X)) {
            if (!p.again) toggle();
        } else if (p.same(Press.second(Press.Key.L1))) {
            by(-LEAP);
        } else if (p.same(Press.second(Press.Key.R1))) {
            by(LEAP);
        } else if (p.same(Press.second(Press.Key.X))) {
            over();
        } else if (p.is(Press.Key.START) && !one()) {
            dark(true);
        } else {
            return super.press(p);
        }
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return Hints.of("L1/R1", "Back, forward 1 minute", "X", "Start over");
        List<Hints.Hint> all = hintsFor("Play, pause", " film");
        if (!one()) all.addAll(Hints.of("Start", "Darken"));
        return all;
    }

    @Override
    protected View first(boolean second) {
        return there() && (second || one() && bars) ? toggle : view;
    }

    // Its life.

    @Override
    protected void detach() {
        Work.never(ticks);
        Work.never(night);
        if (view != null) view.setPlayer(null);
        super.detach();
        view = null;
        stage = null;
        list = null;
        shade = null;
        isDark = false;
    }

    @Override
    protected String save() {
        keep();
        return "film";
    }

    @Override
    protected void covered(boolean now) {
        if (now) pause();
    }

    @Override
    protected void closed() {
        super.closed();
        if (reading != null) reading.stop();
        if (readingLines != null) readingLines.stop();
        stopPlayer();
        session.close();
        if (open == this) open = null;
    }
}
