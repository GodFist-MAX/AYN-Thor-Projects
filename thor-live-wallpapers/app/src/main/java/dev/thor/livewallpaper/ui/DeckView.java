package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

import dev.thor.livewallpaper.Assignments;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Filmstrips;
import dev.thor.livewallpaper.Library;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The controls: screen targets, the library, and the buttons. It is drawn for the Thor's
 * 1240×1080 bottom screen and scales by width. The library takes whatever height is left.
 */
public final class DeckView extends ViewGroup {
    public static final float WIDTH = 1240f;
    private static final float SIDE = 36f;
    private static final float CARDS = 138f;
    /** From here down to the floor the library shows exactly two rows on the bottom screen. */
    private static final float GRID = 326f;
    private static final float FLOOR = 134f;
    private static final float BAR = 148f;
    private static final long BAR_MS = 4_000;

    private final Deck deck;
    private final Filmstrips strips;
    private final boolean ownScreen;
    private final Brush brush = new Brush();
    private final Wave wave = new Wave();
    private final RectF box = new RectF();
    private final Runnable hideBar = () -> showBar(false);

    private final SurfaceView surface;
    private final HeaderLine header;
    private final StatusChip status;
    private final List<TargetCard> cards = new ArrayList<>();
    private final Shoulder left;
    private final Shoulder right;
    private final TileGrid grid;
    private final EmptyView empty;
    private final FloorView floor;
    private final Map<Deck.Action, DockButton> dock = new EnumMap<>(Deck.Action.class);
    private final SheetView sheet;
    private final List<View> browsing = new ArrayList<>();
    private final BarView bar;
    private final DockButton previous;
    private final DockButton next;
    private final DockButton apply;
    private final DockButton back;
    private float u = 1f;
    /** The try-on buttons keep the deck's size when this view takes over a whole wide screen. */
    private float barU = 1f;
    private long elapsedNs;
    private boolean barUp;

    /**
     * @param ownScreen true on the bottom screen, where a try-on fills this view as well. False when
     *                  everything shares one screen and {@link StageView} shows the try-on.
     */
    public DeckView(Context context, Deck deck, Filmstrips strips, boolean ownScreen, Runnable onScroll) {
        super(context);
        this.deck = deck;
        this.strips = strips;
        this.ownScreen = ownScreen;
        setWillNotDraw(false);
        setClipChildren(false);
        setFocusable(false);
        setSoundEffectsEnabled(false);

        surface = new SurfaceView(context);
        surface.setVisibility(GONE);
        addView(surface);
        header = browse(new HeaderLine(context, brush));
        status = browse(new StatusChip(context, brush, deck::tapLive));
        grid = browse(new TileGrid(context, brush, deck, strips, onScroll));
        empty = browse(new EmptyView(context, brush, () -> deck.tapDock(Deck.Action.IMPORT)));
        for (Target target : Target.values()) {
            cards.add(browse(new TargetCard(context, brush, target, () -> deck.tapTarget(target))));
        }
        left = browse(new Shoulder(context, brush, "L1"));
        right = browse(new Shoulder(context, brush, "R1"));
        floor = browse(new FloorView(context));
        for (Deck.Action action : Deck.Action.values()) {
            dock.put(action, browse(new DockButton(context, brush, () -> deck.tapDock(action))));
        }
        bar = add(new BarView(context));
        previous = add(new DockButton(context, brush, () -> deck.press(Deck.Key.L1)));
        next = add(new DockButton(context, brush, () -> deck.press(Deck.Key.R1)));
        apply = add(new DockButton(context, brush, () -> deck.press(Deck.Key.A)));
        back = add(new DockButton(context, brush, () -> deck.press(Deck.Key.B)));
        sheet = add(new SheetView(context, brush, deck));
    }

    private <T extends View> T add(T view) {
        addView(view);
        return view;
    }

    private <T extends View> T browse(T view) {
        browsing.add(view);
        return add(view);
    }

    /** The bottom screen's own picture during a try-on. */
    public SurfaceView surface() {
        return surface;
    }

    /** Draws what the deck holds now. */
    public void show() {
        boolean trying = deck.mode() == Deck.Mode.TRY_ON;
        boolean none = deck.items().isEmpty();
        for (View view : browsing) view.setVisibility(trying ? GONE : VISIBLE);
        if (!trying) {
            grid.setVisibility(none ? GONE : VISIBLE);
            empty.setVisibility(none ? VISIBLE : GONE);
        }
        surface.setVisibility(trying && ownScreen ? VISIBLE : GONE);
        showBar(trying);
        removeCallbacks(hideBar);
        if (trying) postDelayed(hideBar, BAR_MS);

        header.show(deck.notice(), deck.tone());
        status.show(deck.live(), deck.mode() == Deck.Mode.BROWSE && deck.zone() == Deck.Zone.STATUS);
        showPictures();
        showDock();
        sheet.show();
        invalidate();
    }

    /** Draws the small pictures again, after another one was decoded. */
    public void showPictures() {
        Library.Item top = deck.on(Assignments.DISPLAY_TOP).item();
        Library.Item bottom = deck.on(Assignments.DISPLAY_BOTTOM).item();
        boolean note = false;
        for (TargetCard card : cards) {
            card.show(deck, strips.get(top), strips.get(bottom));
            note |= card.hasNote();
        }
        for (TargetCard card : cards) card.raise(note);
        grid.show();
    }

    private void showDock() {
        boolean here = deck.mode() == Deck.Mode.BROWSE && deck.zone() == Deck.Zone.DOCK;
        boolean some = deck.current() != null;
        dock.get(Deck.Action.PUT).show(deck.aPuts() ? "A" : "", putLabel(), some && deck.aPuts(), here && deck.dock() == Deck.Action.PUT);
        dock.get(Deck.Action.TRY_ON).show("Y", "Try it", false, here && deck.dock() == Deck.Action.TRY_ON);
        dock.get(Deck.Action.IMPORT).show("X", "Import", !some, here && deck.dock() == Deck.Action.IMPORT);
        dock.get(Deck.Action.MENU).show("START", "Menu", false, here && deck.dock() == Deck.Action.MENU);
        previous.show("L1", "", false, false);
        previous.setContentDescription("Previous screen");
        next.show("R1", "", false, false);
        next.setContentDescription("Next screen");
        apply.show("A", putLabel(), true, false);
        back.show("B", "Back", false, false);
    }

    private String putLabel() {
        return deck.target() == Target.SPAN ? "Span both" : "Put on " + Deck.nameOf(deck.target());
    }

    /** What is worth decoding now: the chosen wallpaper, what the screens show, then the library. */
    public List<Library.Item> wanted() {
        Map<String, Library.Item> out = new LinkedHashMap<>();
        for (Library.Item item : new Library.Item[]{deck.current(), deck.on(Assignments.DISPLAY_TOP).item(),
                deck.on(Assignments.DISPLAY_BOTTOM).item()}) {
            if (item != null) out.putIfAbsent(item.id, item);
        }
        for (Library.Item item : grid.wanted()) out.putIfAbsent(item.id, item);
        return new ArrayList<>(out.values());
    }

    /** The deck stands still under an open sheet and during a try-on. */
    public boolean moves() {
        return deck.mode() == Deck.Mode.BROWSE;
    }

    public void tick(long elapsedNs) {
        this.elapsedNs = elapsedNs;
        if (!moves()) return;
        invalidate();
        header.tick(elapsedNs);
        for (TargetCard card : cards) card.tick(elapsedNs);
        grid.tick(elapsedNs);
    }

    private void showBar(boolean up) {
        barUp = up;
        for (View view : new View[]{bar, previous, next, apply, back}) view.setVisibility(up ? VISIBLE : GONE);
        bar.invalidate();
    }

    /** During a try-on a touch on the picture brings the buttons back, or puts them away. */
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (deck.mode() != Deck.Mode.TRY_ON) return super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        if (deck.mode() != Deck.Mode.TRY_ON) return false;
        showBar(!barUp);
        removeCallbacks(hideBar);
        if (barUp) postDelayed(hideBar, BAR_MS);
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(hideBar);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int h = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(w, h);
        u = w / WIDTH;
        barU = Math.min(u, h / 1080f);
        header.setUnit(u);
        grid.setUnit(u);
        sheet.setUnit(u);
        fix(surface, w, h);
        fix(sheet, w, h);
        fix(header, Math.round(806f * u), Math.round(86f * u));
        fix(grid, w, Math.max(1, Math.round(h - (GRID + FLOOR) * u)));
    }

    private static void fix(View view, int w, int h) {
        view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        int h = b - t;
        surface.layout(0, 0, w, h);
        sheet.layout(0, 0, w, h);
        int side = Math.round(SIDE * u);
        header.layout(side, Math.round(22f * u), side + header.getMeasuredWidth(), Math.round(22f * u) + header.getMeasuredHeight());
        status.place((SIDE + 822f) * u, 22f * u, 346f * u, 86f * u, u);
        float card = (WIDTH - 2 * SIDE - 32f) / 3f;
        for (int i = 0; i < cards.size(); i++) {
            cards.get(i).place((SIDE + i * (card + 16f)) * u, CARDS * u, card * u, TargetCard.HEIGHT * u, u);
        }
        left.place(20f * u, (CARDS - 25f) * u, u);
        right.place(w - 20f * u - right.width(u), (CARDS - 25f) * u, u);
        int top = Math.round(GRID * u);
        grid.layout(0, top, w, top + grid.getMeasuredHeight());
        empty.place(SIDE * u, top + 20f * u, w - 2 * SIDE * u, grid.getMeasuredHeight() - 40f * u, u);
        floor.layout(0, h - Math.round(FLOOR * u), w, h);
        float y = h - 117f * u;
        float x = SIDE * u;
        float[] widths = {384f, 226f, 238f, 272f};
        for (Deck.Action action : Deck.Action.values()) {
            float width = widths[action.ordinal()] * u;
            dock.get(action).place(x, y, width, 100f * u, u);
            x += width + 16f * u;
        }
        layoutBar(w, h);
    }

    /** A span's picture meets the other screen. With one screen that is the lower edge, so the bar goes on top. */
    private void layoutBar(int w, int h) {
        int high = Math.round(BAR * barU);
        int above = ownScreen ? h - high : 0;
        bar.layout(0, above, w, above + high);
        float mid = w / 2f;
        float line = above + 24f * barU;
        previous.place(mid - 584f * barU, line, 104f * barU, 100f * barU, barU);
        next.place(mid - 210f * barU, line, 104f * barU, 100f * barU, barU);
        apply.place(mid - 66f * barU, line, 400f * barU, 100f * barU, barU);
        back.place(mid + 350f * barU, line, 234f * barU, 100f * barU, barU);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (deck.mode() != Deck.Mode.TRY_ON) wave.draw(canvas, getWidth(), getHeight(), elapsedNs);
    }

    /** A shoulder button's name on the corner of the tabs it switches. */
    private static final class Shoulder extends View {
        private static final float HEIGHT = 40f;
        private final Brush brush;
        private final String name;

        Shoulder(Context context, Brush brush, String name) {
            super(context);
            this.brush = brush;
            this.name = name;
            setFocusable(false);
        }

        float width(float u) {
            return brush.pillWidth(name, HEIGHT * u);
        }

        void place(float x, float y, float u) {
            layout(Math.round(x), Math.round(y), Math.round(x) + (int) Math.ceil(width(u)), Math.round(y) + Math.round(HEIGHT * u));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            brush.pill(canvas, 0, getHeight() / 2f, getHeight(), name);
        }
    }

    /** Solid ground for the dock, so nothing in the library shows between its buttons. */
    private final class FloorView extends View {
        FloorView(Context context) {
            super(context);
            setFocusable(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            box.set(0, 0, getWidth(), getHeight());
            brush.fill(canvas, box, 0, Oel.VOID);
            brush.neon(canvas, 0, getWidth(), 2f * u, 3f * u, Oel.BLUE);
        }
    }

    /** The plate under the try-on buttons, with the name of the target. */
    private final class BarView extends View {
        BarView(Context context) {
            super(context);
            setFocusable(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            box.set(0, 0, getWidth(), getHeight());
            brush.fill(canvas, box, 0, Oel.PLATE);
            brush.neon(canvas, 0, getWidth(), ownScreen ? 3f * barU : getHeight() - 3f * barU, 4f * barU, Oel.BLUE);
            String name = Deck.nameOf(deck.target()).toUpperCase(Locale.ROOT);
            float pitch = 6f * barU;
            float middle = getWidth() / 2f - 345f * barU;
            brush.dots(canvas, name, middle - brush.dotText(name).width(pitch) / 2f, (getHeight() - DotText.height(pitch)) / 2f, pitch, Oel.CYAN);
        }
    }
}
