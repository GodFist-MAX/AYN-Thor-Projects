package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A PDF file: its pages on top, and below them where one is, the buttons, and all pages in small. */
final class PdfScreen extends FileScreen {
    private static final String PAGES = "pages", OPTIONS = "options", FIT = "pdf.fit", PAPER = "pdf.paper";
    private static final int CHUNK = 50;
    /** The place is written down when it has been the same for so long. */
    private static final long KEEP = 2000;

    private final Prefs prefs = Prefs.of("view");
    private final Runnable keeps = this::keep;
    private StopSwitch opening;
    /** Counts the files that were opened, so that what comes late for an older one is known. */
    private int turn;
    private Spot held;
    private PdfPages pages;
    private int count;
    private float[] sizes = {};
    private long size = -1, at;
    private String problem;
    private boolean locked;

    private FrameLayout stage;
    private PdfView view;
    private Track slide;
    private Btn fit, before, after;
    private Lines grid;
    /** The page that is marked in the grid. */
    private int now = -1;

    PdfScreen(Opening what) {
        super(what, f -> Kind.of(f) == Kind.PDF);
        lists = false;
        opened();
    }

    /** What the background found out. */
    private static final class Found {
        Spot held;
        Pdf pdf;
        float[] sizes;
        long size;
        Places.Place place;
        /** The screen has it, and closes it. */
        boolean given;
    }

    @Override
    void opened() {
        read(null);
    }

    private void read(char[] password) {
        shut();
        problem = null;
        locked = false;
        count = 0;
        sizes = new float[0];
        Spot s = spot();
        int mine = ++turn;
        opening = Work.run(stop -> {
            Found f = new Found();
            f.held = s.hold();
            try {
                unlock(f.held, stop);
                FileItem i = f.held.source.stat(s.path, stop);
                f.size = i == null ? -1 : i.size;
                f.pdf = new Pdf(f.held, f.size, password, stop);
                f.place = Keep.places().get(s, f.size);
                if (f.pdf.count() == 0) throw new SourceException(SourceException.Kind.DAMAGED, "This PDF file has no pages.");
                f.sizes = Arrays.copyOf(f.pdf.sizes(0, Math.min(CHUNK, f.pdf.count())), 2 * f.pdf.count());
                f.given = true;
                Work.main(() -> there(f, mine));
                for (int from = CHUNK; from < f.pdf.count(); from += CHUNK) {
                    stop.check();
                    int a = from;
                    float[] more = f.pdf.sizes(a, Math.min(a + CHUNK, f.pdf.count()));
                    Work.main(() -> more(mine, a, more));
                }
            } catch (IOException | RuntimeException e) {
                if (f.given) return f;
                if (f.pdf != null) f.pdf.close();
                f.held.release();
                throw e;
            }
            return f;
        }, f -> { }, e -> {
            problem = Say.why(e);
            locked = SourceException.kind(e) == SourceException.Kind.LOCKED;
            build();
        });
        build();
    }

    private void password() {
        Password[] field = new Password[1];
        new Ask("Password of the file").icon(Icons.LOCK).view(k -> field[0] = k.password("Password")).main("Open", () -> {
            char[] c = field[0].chars();
            field[0].wipe();
            read(c);
        }).cancel("Cancel").show();
    }

    private void there(Found f, int of) {
        if (of != turn) {
            f.pdf.close();
            f.held.release();
            return;
        }
        held = f.held;
        size = f.size;
        count = f.pdf.count();
        sizes = f.sizes;
        at = f.place == null ? 0 : f.place.at;
        pages = new PdfPages(f.pdf, () -> {
            if (view != null) view.drawn();
        });
        if (view != null) {
            view.set(pages, sizes);
            view.place(at);
        }
        build();
    }

    private void more(int of, int from, float[] some) {
        if (of != turn || pages == null) return;
        float[] all = sizes.clone();
        System.arraycopy(some, 0, all, 2 * from, some.length);
        sizes = all;
        if (view != null) view.sizes(all);
    }

    private void shut() {
        Work.never(keeps);
        keep();
        if (opening != null) opening.stop();
        if (pages != null) pages.close();
        pages = null;
        if (held != null) held.release();
        held = null;
    }

    private void keep() {
        if (pages == null || size < 0) return;
        if (view != null) at = view.place();
        Keep.places().put(held, size, at == 0 ? null : new Places.Place(at, count * 1000L, System.currentTimeMillis(), null));
        Keep.write();
    }

    private void rested() {
        Work.never(keeps);
        Work.later(KEEP, keeps);
    }

    private PdfView.Fit fit() {
        return PdfView.Fit.valueOf(prefs.text(FIT, PdfView.Fit.WIDTH.name()));
    }

    private PdfView.Tint tint() {
        return PdfView.Tint.valueOf(prefs.text(PAPER, PdfView.Tint.WHITE.name()));
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), low = bottom == null ? k : Kit.of(bottom).pane(true);
        stage = new FrameLayout(k.context);
        stage.setBackgroundColor(k.look.ground);
        view = new PdfView(k, this::turned, this::rested);
        view.onTap = this::tapped;
        view.fit(fit());
        view.tint(tint());
        if (pages != null) {
            view.set(pages, sizes);
            view.place(at);
        }
        slide = new Track(low, "Page", null, v -> count == 0 ? "" : v + " of " + count, (v, done) -> view.go((int) v - 1, false)).range(1, 2, 1);
        before = low.iconButton(Icons.CHEVRON_UP, "Previous page", () -> turn(-1));
        after = low.iconButton(Icons.CHEVRON_DOWN, "Next page", () -> turn(1));
        fit = low.mainButton(ViewIcons.PAPER, "Whole page", this::otherFit);
        LinearLayout keys = keys(low, fit, Arrays.asList(before, low.iconButton(ViewIcons.ZOOM_OUT, "Smaller", () -> view.zoomStep(false))),
                Arrays.asList(low.iconButton(ViewIcons.ZOOM_IN, "Larger", () -> view.zoomStep(true)), after));
        desk(low, top, bottom, stage, bar(low, bottom == null, slide, keys, null, low.iconButton(Icons.MORE, "Menu", this::menu)));
        build();
    }

    @Override
    void renamed() {
        if (held != null) held = new Spot(held.source, item().path);
        show();
    }

    @Override
    protected void arrange() {
        super.arrange();
        if (view != null) view.ring(!one() || bars);
    }

    private void build() {
        if (!there()) return;
        List<Tabs.Tab> all = new ArrayList<>();
        if (count > 0) all.add(new Tabs.Tab(PAGES, "Pages", ViewIcons.PAGES, this::grid));
        all.add(new Tabs.Tab(OPTIONS, "Options", Icons.SETTINGS, this::options));
        tabs.set(all, tab != null ? tab : PAGES);
        show();
    }

    private void show() {
        if (!there()) return;
        Kit k = Kit.of(stage);
        name.setText(item().name);
        boolean there = pages != null;
        if (there) {
            if (view.getParent() == null) {
                Kit.fill(stage, view);
                arrived(stage);
            }
        } else if (problem != null) {
            boolean can = locked && PdfService.passwords();
            Kit.fill(stage, k.empty(locked ? Icons.LOCK : Icons.PDF, locked ? "It needs a password" : "This file can't be shown",
                    locked && !can ? "This version of Android can't open PDF files with a password. Another app may do it." : problem,
                    can ? k.mainButton(Icons.LOCK, "Enter the password", this::password) : k.mainButton(Icons.OPEN_WITH, "Open with another app", this::elsewhere)));
            arrived(stage);
        } else {
            Kit.fill(stage, k.empty(Icons.PDF, "Opening…", null, null));
        }
        boolean wide = fit() == PdfView.Fit.WIDTH;
        fit.icon(wide ? ViewIcons.PAPER : ViewIcons.FILL).label(wide ? "Whole page" : "Page width").enabled(there);
        slide.range(1, Math.max(2, count), 1).enabled(count > 1);
        note.setText(files().size() > 1 ? "File " + (at() + 1) + " of " + files().size() : "");
        if (!there) {
            slide.set(1);
            before.enabled(false);
            after.enabled(false);
        }
        turned(view.page());
    }

    private void turned(int page) {
        if (!there() || pages == null) return;
        slide.set(page + 1);
        before.enabled(page > 0);
        after.enabled(page < count - 1);
        if (grid != null && tabs.shows(PAGES)) {
            int old = now;
            now = page;
            grid.changed(old);
            grid.changed(page);
            if (!grid.hasFocus()) grid.row(now);
        }
    }

    private void turn(int by) {
        int p = view.page();
        view.go(p + (by > 0 && fit() == PdfView.Fit.TWO && p > 0 ? 2 : by), true);
    }

    private void otherFit() {
        setFit(fit() == PdfView.Fit.WIDTH ? PdfView.Fit.PAGE : PdfView.Fit.WIDTH);
        if (tabs.shows(OPTIONS)) tabs.fill();
    }

    private void setFit(PdfView.Fit f) {
        int page = view.page();
        prefs.put(FIT, f.name());
        view.fit(f);
        view.go(page, false);
        show();
    }

    private View grid(Kit k) {
        now = view.page();
        grid = new Lines(k, new Small(k));
        grid.cells(k.dp(96));
        grid.row(now);
        return grid;
    }

    /** All pages in small. */
    private final class Small extends Lines.Adapter {
        private final Kit k;

        Small(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return count;
        }

        @Override
        public int height(int kind, int width) {
            return Stamp.height(k, width, 1.25, true);
        }

        @Override
        public View make(Kit k, int kind) {
            return new Stamp(k).icon(ViewIcons.PAPER, k.look.dim);
        }

        @Override
        public void bind(View v, int i) {
            float w = sizes[2 * i] > 0 ? sizes[2 * i] : 595, h = sizes[2 * i + 1] > 0 ? sizes[2 * i + 1] : 842, s = Math.min(k.dp(96) / w, k.dp(120) / h);
            Bitmap b = pages == null ? null : pages.small(new PdfPages.Piece(i, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s))), () -> {
                if (grid != null) grid.bindAgain();
            });
            ((Stamp) v).picture(b, true).label(Integer.toString(i + 1)).now(i == now);
        }

        @Override
        public void click(int i) {
            view.go(i, false);
        }

        @Override
        public String hint(int i) {
            return "Go there";
        }

        @Override
        public String bubble(int i) {
            return Integer.toString(i + 1);
        }
    }

    private View options(Kit k) {
        grid = null;
        LinearLayout l = k.column();
        l.setPadding(k.dp(4), 0, k.dp(4), k.dp(16));
        l.addView(k.choice("Size", null, new String[] {"Page width", "Whole page", "Two pages"}, fit().ordinal(), i -> setFit(PdfView.Fit.values()[i])));
        l.addView(k.choice("Paper", null, new String[] {"As it is", "Warm", "Dark"}, tint().ordinal(), i -> {
            prefs.put(PAPER, PdfView.Tint.values()[i].name());
            view.tint(tint());
        }));
        links(k, l);
        return k.scroll(l);
    }

    // The controller.

    @Override
    protected boolean press(Press p) {
        if (p.is(Press.Key.X)) {
            if (!p.again && pages != null) otherFit();
        } else if (p.same(Press.second(Press.Key.L1)) && pages != null) {
            view.zoomStep(false);
        } else if (p.same(Press.second(Press.Key.R1)) && pages != null) {
            view.zoomStep(true);
        } else {
            return super.press(p);
        }
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return Hints.of("L1/R1", "Smaller, larger");
        return hintsFor(fit() == PdfView.Fit.WIDTH ? "Whole page" : "Page width", " file");
    }

    @Override
    protected View first(boolean second) {
        return pages == null ? null : second ? fit : view;
    }

    // Its life.

    @Override
    protected String save() {
        keep();
        return "pdf";
    }

    @Override
    protected void detach() {
        keep();
        super.detach();
        stage = null;
        view = null;
        grid = null;
    }

    @Override
    protected void closed() {
        super.closed();
        turn++;
        shut();
    }
}
