package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.edit.Clip;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Slide;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The pictures of a folder: one on top, and below it its controls, all of them in small, and what is known about it. */
final class PhotoScreen extends FileScreen implements PhotoView.Host {
    private static final String PICTURES = "pictures", ZOOM = "zoom", DETAILS = "details", OPTIONS = "options", BLACK = "photo.black", PAUSE = "photo.pause";
    private static final long[] PAUSES = {3, 5, 10, 30};
    private static final int STEPS = 1000, WAIT = 400;

    private final Prefs prefs = Prefs.of("view");
    private final Photos photos;
    /** How the user turned them, by their paths. */
    private final Map<String, Integer> turns = new HashMap<>();
    private final Runnable shows = this::forward, waits = this::late;
    private StopSwitch looking;
    private List<PhotoFacts.Fact> facts;
    private boolean show, late, fades;
    private String label = "";
    private int w = 1920, h = 1080, skipped;

    private FrameLayout stage, over;
    private PhotoView view;
    private PhotoMap map;
    private Slide slide, size;
    private Btn whole, before, after, play;
    private Lines grid;
    /** The one that is marked in the grid. */
    private int now = -1;

    PhotoScreen(Opening what) {
        super(what, Photo::is);
        photos = new Photos(source, this::read);
        lists = false;
        opened();
    }

    // The file.

    @Override
    void opened() {
        opened(0);
    }

    private void opened(int by) {
        facts = null;
        late = false;
        if (looking != null) looking.stop();
        want();
        Work.never(waits);
        if (photo(0) == null) Work.later(WAIT, waits);
        if (view != null) {
            view.news(true);
            if (by != 0) view.slide(by);
        }
        show();
        mark();
        if (tabs != null && (tabs.shows(DETAILS) || tabs.shows(ZOOM))) tabs.fill();
        if (show) rest(photo(0));
    }

    /** It takes a while, so it says so. */
    private void late() {
        late = true;
        show();
    }

    private void want() {
        List<FileItem> all = new ArrayList<>(Collections.singletonList(item()));
        if (has(1)) all.add(files().get(at() + 1));
        if (has(-1)) all.add(files().get(at() - 1));
        photos.want(all, w, h);
    }

    private void read(Photo p) {
        p.turn = turns.getOrDefault(p.file.path, 0);
        if (p != photo(0)) return;
        if (view != null) view.news(false);
        show();
        changed();
        if (tabs != null && tabs.shows(DETAILS)) tabs.fill();
        if (show) rest(p);
    }

    @Override
    void around() {
        want();
        now = at();
        if (there()) build();
    }

    // For the view.

    @Override
    public Photo photo(int by) {
        return has(by) ? photos.get(files().get(at() + by)) : null;
    }

    @Override
    public Bitmap small(int by) {
        return Thumbs.get(source, files().get(at() + by), 384, () -> {
            if (view != null) view.invalidate();
        });
    }

    @Override
    public boolean has(int by) {
        return at() + by >= 0 && at() + by < files().size();
    }

    @Override
    public void step(int by) {
        go(at() + by);
    }

    @Override
    void went(int by) {
        opened(fades ? 0 : Integer.signum(by));
    }

    @Override
    public void moved() {
        if (!there()) return;
        if (map != null) map.invalidate();
        if (size != null) size.set(step());
        name();
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), low = bottom == null ? k : Kit.of(bottom).pane(true);
        DisplayMetrics d = k.context.getResources().getDisplayMetrics();
        w = d.widthPixels;
        h = d.heightPixels;
        stage = new FrameLayout(k.context) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && show) {
                    play(false);
                    return true;
                }
                return false;
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                return true;
            }
        };
        view = new PhotoView(k, this);
        view.onTap = this::tapped;
        view.around(around(k));
        over = new FrameLayout(k.context);
        stage.addView(view);
        stage.addView(over);
        slide = low.slide("Picture", 1, 2, 1, 1, v -> v + " of " + files().size(), (v, done) -> go((int) v - 1));
        slide.compact(true);
        before = low.iconButton(Icons.CHEVRON_LEFT, "The picture before", this::previous);
        after = low.iconButton(Icons.CHEVRON_RIGHT, "The next picture", this::next);
        label = "";
        whole = low.mainButton(Icons.IMAGE, "", () -> view.other());
        play = low.iconButton(Icons.PLAY, "Slide show", () -> play(!show));
        LinearLayout keys = keys(low, whole, Arrays.asList(before, low.iconButton(ViewIcons.ZOOM_OUT, "Smaller", () -> view.zoomStep(false))),
                Arrays.asList(low.iconButton(ViewIcons.ZOOM_IN, "Larger", () -> view.zoomStep(true)), after));
        desk(low, top, bottom, stage, bar(low, bottom == null, files().size() > 1 ? slide : null, keys, null, low.iconButton(Icons.ROTATE, "Turn it to the right", this::turn), play,
                low.iconButton(Icons.MORE, "Menu", this::menu)));
        now = at();
        view.news(true);
        build();
    }

    private int around(Kit k) {
        return prefs.is(BLACK, true) ? 0xFF000000 : k.look.ground;
    }

    @Override
    protected void arrange() {
        super.arrange();
        if (view != null) view.ring(!show && (!one() || bars));
    }

    private void build() {
        if (!there()) return;
        List<Tabs.Tab> all = new ArrayList<>();
        if (files().size() > 1) all.add(new Tabs.Tab(PICTURES, "Pictures", Icons.GRID, this::grid));
        all.add(new Tabs.Tab(ZOOM, "Zoom", ViewIcons.ZOOM_IN, this::zoom));
        all.add(new Tabs.Tab(DETAILS, "Details", Icons.INFO, this::details));
        all.add(new Tabs.Tab(OPTIONS, "Options", Icons.SETTINGS, this::options));
        tabs.set(all, tab != null ? tab : PICTURES);
        show();
        mark();
    }

    private void show() {
        if (!there()) return;
        Photo p = photo(0);
        Kit k = Kit.of(stage);
        over.removeAllViews();
        over.setBackground(null);
        if (p == null && late) {
            TextView t = k.text(Type.LABEL, "Opening…", k.look.onPlate);
            t.setBackground(k.box(k.look.plate, 12));
            over.addView(k.pad(t, 18, 10), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        } else if (p != null && p.problem != null) {
            over.setBackgroundColor(k.look.ground);
            Kit.fill(over, k.empty(Icons.IMAGE, "This picture can't be shown", p.problem, k.mainButton(Icons.OPEN_WITH, "Open with another app", this::elsewhere)));
        }
        boolean can = p != null && p.problem == null;
        whole.enabled(can);
        play.enabled(files().size() > 1);
        play.icon(show ? Icons.PAUSE : Icons.PLAY);
        slide.range(1, Math.max(2, files().size()), 1).enabled(files().size() > 1);
        slide.set(at() + 1);
        before.enabled(has(-1));
        after.enabled(has(1));
        name.setText(item().name);
        name();
    }

    /** What stands below the name, and on the button in the middle. */
    private void name() {
        Photo p = photo(0);
        StringBuilder s = new StringBuilder();
        if (p != null && p.problem == null) {
            s.append(dots(p)).append("  ·  ");
            if (p.broken) s.insert(0, "Damaged  ·  ");
        }
        s.append(Texts.size(item().size));
        String n = s.toString();
        if (!n.contentEquals(note.getText())) note.setText(n);
        boolean has = p != null && p.problem == null, all = !has || view.whole();
        boolean one = one();
        String now = !all ? view.zoom < view.fit() ? "Enlarge" : one ? "Whole" : "Whole picture" : has && Math.abs(view.fit() - 1) < 0.02f ? one ? "Twice" : "Twice as large" : one ? "Original" : "Original size";
        if (now.equals(label)) return;
        label = now;
        whole.label(label);
        changed();
    }

    private static String dots(Photo p) {
        if (p.drawn()) return p.kind();
        double m = p.width * (double) p.height / 1e6;
        String size = p.width + " × " + p.height;
        return m < 1 ? size : size + "  ·  " + (m < 9.95 ? String.format(Locale.ROOT, "%.1f", m) : Long.toString(Math.round(m))) + " MP";
    }

    private void turn() {
        Photo p = photo(0);
        if (p == null || p.problem != null) return;
        view.turn();
        turns.put(p.file.path, p.turn);
        if (map != null) map.invalidate();
    }

    // The lists.

    @Override
    protected void turned() {
        mark();
    }

    private void mark() {
        if (grid == null || !there() || !tabs.shows(PICTURES)) return;
        int old = now;
        now = at();
        grid.changed(old);
        grid.changed(now);
        if (!grid.hasFocus()) grid.row(now);
    }

    private View grid(Kit k) {
        size = null;
        map = null;
        now = at();
        grid = new Lines(k, new Small(k));
        grid.cells(k.dp(88));
        grid.row(now);
        return grid;
    }

    /** All pictures of the folder in small. */
    private final class Small extends Lines.Adapter {
        private final Kit k;

        Small(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return files().size();
        }

        @Override
        public int height(int kind, int width) {
            return Stamp.height(k, width, 1, false);
        }

        @Override
        public View make(Kit k, int kind) {
            return new Stamp(k).icon(Icons.IMAGE, k.look.kind(Kind.IMAGE));
        }

        @Override
        public void bind(View v, int i) {
            FileItem f = files().get(i);
            Bitmap b = Thumbs.get(source, f, k.dp(88), () -> {
                if (grid != null) grid.bindAgain();
            });
            ((Stamp) v).picture(b, false).now(i == now);
            v.setContentDescription(f.name);
        }

        @Override
        public void click(int i) {
            go(i);
        }

        @Override
        public void hold(int i) {
            FileItem f = files().get(i);
            Deck.menu(new Pick(null, source, FilePath.parent(f.path), Collections.singletonList(f), null));
        }

        @Override
        public String hint(int i) {
            return "Show";
        }

        @Override
        public String bubble(int i) {
            return Integer.toString(i + 1);
        }
    }

    /** The slider's steps are even for the eye: each makes it larger by the same part. */
    private long step() {
        double least = view.least(), most = view.most();
        return Math.round(STEPS * Math.log(view.zoom / least) / Math.log(most / least));
    }

    private float zoom(long step) {
        double least = view.least(), most = view.most();
        return (float) (least * Math.pow(most / least, step / (double) STEPS));
    }

    private View zoom(Kit k) {
        grid = null;
        size = k.slide("Size", 0, STEPS, 25, step(), v -> Math.round(zoom(v) * 100) + " %", (v, done) -> view.zoomAt(zoom(v), view.getWidth() / 2f, view.getHeight() / 2f));
        map = new PhotoMap(k, view);
        LinearLayout l = k.column(size, k.growDown(map));
        l.setPadding(0, 0, 0, k.dp(6));
        return l;
    }

    private View details(Kit k) {
        grid = null;
        size = null;
        map = null;
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        FileItem f = item();
        Photo p = photo(0);
        fact(k, l, Icons.IMAGE, "Name", f.name);
        if (p != null && p.problem == null) {
            fact(k, l, ViewIcons.ZOOM_IN, "Picture", p.kind().equals(dots(p)) ? dots(p) : p.kind() + "  ·  " + dots(p));
        }
        fact(k, l, Icons.FILE, "File", Texts.exactSize(f.size));
        fact(k, l, Icons.CLOCK, "Changed", Texts.exactly(f.modified));
        if (facts != null) {
            for (PhotoFacts.Fact x : facts) fact(k, l, x.place != null ? Icons.INFO : x.name.equals("Taken") ? Icons.CLOCK : Icons.CAMERA, x.name, x.value);
        } else if (p != null && p.problem == null) {
            if (looking != null) looking.stop();
            looking = Work.run(stop -> p.facts(), all -> {
                facts = all;
                if (tabs != null && tabs.shows(DETAILS) && !all.isEmpty()) tabs.fill();
            }, e -> facts = Collections.emptyList());
        }
        return k.scroll(l);
    }

    private void fact(Kit k, LinearLayout l, Icon icon, String name, String value) {
        l.addView(k.row(icon, value, name).endIcon(Icons.COPY).run(() -> {
            Clip.put(value, isPrivate() ? source.id() : null);
            Say.it("Copied: " + name);
        }));
    }

    private View options(Kit k) {
        grid = null;
        size = null;
        map = null;
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        if (one()) {
            l.addView(k.link(Icons.ROTATE, "Turn it to the right", null, this::turn));
            l.addView(k.link(Icons.PLAY, "Start the slide show", null, () -> play(true)).enabled(files().size() > 1));
        }
        l.addView(k.choice("Around the picture", null, new String[] {"Black", "Like the app"}, prefs.is(BLACK, true) ? 0 : 1, i -> {
            prefs.put(BLACK, i == 0);
            view.around(around(Kit.of(stage)));
        }));
        String[] words = new String[PAUSES.length];
        int chosen = 1;
        for (int i = 0; i < words.length; i++) {
            words[i] = PAUSES[i] + " s";
            if (PAUSES[i] * 1000 == pause()) chosen = i;
        }
        l.addView(k.choice("Slide show", "So long each picture shows", words, chosen, i -> prefs.put(PAUSE, PAUSES[i])));
        links(k, l);
        return k.scroll(l);
    }

    // The slide show.

    private long pause() {
        return 1000 * prefs.number(PAUSE, 5);
    }

    private void play(boolean on) {
        if (show == on || on && files().size() < 2) return;
        show = on;
        keepOn(on);
        Work.never(shows);
        skipped = 0;
        if (view != null) {
            view.shows = on;
            if (on) Stage.of(view).focus(view);
            if (on) Stages.use(Stage.of(view));
        }
        if (on) rest(photo(0));
        if (one()) bars(!on);
        else arrange();
        show();
        changed();
    }

    /** Goes on when this one has been seen for long enough, and at once when there is nothing to see. */
    private void rest(Photo p) {
        Work.never(shows);
        if (p == null) return;
        skipped = p.problem == null ? 0 : skipped + 1;
        if (skipped >= files().size()) play(false);
        else Work.later(p.problem == null ? pause() : 0, shows);
    }

    /** The next one, and after the last one the first. */
    private void forward() {
        if (!show || view == null) return;
        Photo old = photo(0);
        fades = true;
        go(has(1) ? at() + 1 : 0);
        fades = false;
        if (old != null && old.problem == null) view.fade(old);
    }

    // The controller.

    @Override
    protected boolean press(Press p) {
        if (show && !p.again) {
            play(false);
            return true;
        }
        if (p.is(Press.Key.X)) {
            if (p.again) return true;
            if (view.moves()) view.pause(!view.paused());
            else view.other();
            changed();
        } else if (p.same(Press.second(Press.Key.L1))) {
            view.zoomStep(false);
        } else if (p.same(Press.second(Press.Key.R1))) {
            view.zoomStep(true);
        } else if (p.same(Press.second(Press.Key.X))) {
            turn();
        } else if (p.same(Press.second(Press.Key.A))) {
            play(true);
        } else {
            return super.press(p);
        }
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return Hints.of("L1/R1", "Smaller, larger", "X", "Turn", "A", "Slide show");
        if (show) return Collections.emptyList();
        Photo p = photo(0);
        if (p == null || p.problem != null) return hintsWith("L1/R1", "Before, next", "Y", "Menu");
        String x = view != null && view.moves() ? view.paused() ? "Go on" : "Pause" : label;
        return hintsWith("X", x, "L1/R1", "Before, next", "Y", "Menu");
    }

    @Override
    protected View first(boolean second) {
        return second ? whole : view;
    }

    // Its life.

    @Override
    protected String save() {
        return "photo";
    }

    @Override
    protected void covered(boolean now) {
        if (now) play(false);
    }

    @Override
    protected void detach() {
        super.detach();
        stage = over = null;
        view = null;
        map = null;
        size = null;
        grid = null;
    }

    @Override
    protected void closed() {
        super.closed();
        play(false);
        Work.never(shows);
        Work.never(waits);
        if (looking != null) looking.stop();
        photos.close();
    }
}
