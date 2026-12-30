package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Filmstrip;
import dev.thor.livewallpaper.Filmstrips;
import dev.thor.livewallpaper.Library;

import java.util.Locale;

/**
 * The large live preview with its readouts.
 *
 * <p>On the Thor's 1920×1080 top screen the picture fills the screen and the readouts sit on plates
 * over it. When everything shares one screen this is a side panel, and the readouts go under or
 * beside the picture. During a try-on there is only the picture.
 */
public final class StageView extends ViewGroup {
    private static final int BLOCKS = 8;
    private static final float FALL = 0.07f;
    private static final float[] SILENT = new float[Filmstrip.BANDS];

    private final Deck deck;
    private final Filmstrips strips;
    private final Brush brush = new Brush();
    private final SurfaceView surface;
    private final Readouts readouts;
    private final Filmstrip idle;
    private final RectF window = new RectF();
    private boolean whole = true;

    /** @param idle what plays while the library is empty, for the readouts that follow the picture */
    public StageView(Context context, Deck deck, Filmstrips strips, Filmstrip idle) {
        super(context);
        this.deck = deck;
        this.strips = strips;
        this.idle = idle;
        setFocusable(false);
        setSoundEffectsEnabled(false);
        setOnClickListener(v -> deck.tapPreview());
        surface = new SurfaceView(context);
        addView(surface);
        readouts = new Readouts(context);
        addView(readouts);
    }

    public SurfaceView surface() {
        return surface;
    }

    /** @param whole true if this view is the whole top screen, false if it is a panel next to the deck */
    public void setWhole(boolean whole) {
        this.whole = whole;
        requestLayout();
    }

    public void show() {
        boolean trying = deck.mode() == Deck.Mode.TRY_ON;
        if ((readouts.getVisibility() == VISIBLE) == trying) {
            readouts.setVisibility(trying ? GONE : VISIBLE);
            requestLayout();
        }
        readouts.show();
    }

    public boolean moves() {
        return deck.mode() != Deck.Mode.TRY_ON && readouts.moves();
    }

    public void tick(long elapsedNs) {
        readouts.tick(elapsedNs);
    }

    /** Where the picture's surface goes. */
    private void frame(int w, int h) {
        if (whole || deck.mode() == Deck.Mode.TRY_ON) window.set(0, 0, w, h);
        else if (w > h * 2) window.set(24, 24, w * 0.6f, h - 24);
        else window.set(24, 24, w - 24, 24 + (w - 48) * 9f / 16f);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int h = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(w, h);
        frame(w, h);
        surface.measure(MeasureSpec.makeMeasureSpec(Math.round(window.width()), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.round(window.height()), MeasureSpec.EXACTLY));
        readouts.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        frame(r - l, b - t);
        surface.layout(Math.round(window.left), Math.round(window.top), Math.round(window.right), Math.round(window.bottom));
        readouts.layout(0, 0, r - l, b - t);
        readouts.arrange();
    }

    /** Everything drawn around and over the picture. Text is always on an opaque plate. */
    private final class Readouts extends View {
        private final RectF picture = new RectF();
        private final RectF info = new RectF();
        private final RectF map = new RectF();
        private final RectF name = new RectF();
        private final RectF box = new RectF();
        private final Paint shade = new Paint();
        private final float[] peaks = new float[Filmstrip.BANDS];
        private Library.Item item;
        private Filmstrip strip;
        private String title = "";
        private String facts = "";
        /** Where this wallpaper is in the library, like a track number. */
        private String count = "";
        private long elapsedNs;
        private long sinceNs;
        private float u = 1f;

        Readouts(Context context) {
            super(context);
            setFocusable(false);
        }

        void show() {
            Library.Item next = deck.current();
            item = next;
            strip = next == null ? idle : strips.get(next);
            String text = next == null ? "Ready" : next.name;
            if (!text.equals(title)) {
                title = text;
                sinceNs = elapsedNs;
            }
            facts = next == null ? "Import a wallpaper to start" : TileView.facts(next) + " · " + rate(next);
            count = next == null ? "" : String.format(Locale.US, "%02d/%02d", deck.index() + 1, deck.items().size());
            setContentDescription("Preview: " + title + ", " + facts);
            arrange();
            invalidate();
        }

        private String rate(Library.Item item) {
            return item.kind == Library.Kind.STILL ? "one picture" : fps() + " fps";
        }

        private int fps() {
            return item == null ? 16 : TargetCard.fps(deck, item);
        }

        boolean moves() {
            return strip != null && strip.moves() || Brush.arriving(elapsedNs - sinceNs) || brush.runsOver(title, room(), pitch());
        }

        void tick(long elapsedNs) {
            this.elapsedNs = elapsedNs;
            float[] levels = levels();
            for (int i = 0; i < peaks.length; i++) peaks[i] = Math.max(levels[i], peaks[i] - FALL);
            invalidate();
        }

        private float[] levels() {
            return strip == null ? SILENT : strip.levels(elapsedNs, fps());
        }

        /** Works out where the picture and the plates go. */
        void arrange() {
            int w = getWidth();
            int h = getHeight();
            if (w == 0 || h == 0) return;
            if (item != null && item.width > 0 && item.height > 0) Brush.placed(item.width, item.height, window, Fit.Crop.FIT, picture);
            else if (strip != null) Brush.placed(strip.width, strip.height, window, Fit.Crop.FIT, picture);
            else picture.set(window);
            if (whole) {
                u = Math.min(w / 1920f, h / 1080f);
                name.set(44f * u, 40f * u, 604f * u, 208f * u);
                map.set(w - 664f * u, 40f * u, w - 44f * u, 262f * u);
                info.set(44f * u, h - 220f * u, w - 44f * u, h - 40f * u);
            } else if (w > h * 2) {
                u = h / 330f * 0.72f;
                name.setEmpty();
                info.set(window.right + 24f, 24f, w - 24f, 24f + (h - 60f) * 0.46f);
                map.set(info.left, info.bottom + 12f, info.right, h - 24f);
            } else {
                u = w / 720f;
                name.setEmpty();
                info.set(24f, window.bottom + 24f, w - 24f, window.bottom + 24f + 330f * u);
                map.set(24f, info.bottom + 24f, w - 24f, Math.min(h - 24f, info.bottom + 24f + 260f * u));
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            drawSurround(canvas);
            if (!name.isEmpty()) drawName(canvas);
            drawInfo(canvas);
            drawMap(canvas);
        }

        /** The picture's light on the black around it, and a neon line along its edges. */
        private void drawSurround(Canvas canvas) {
            canvas.save();
            canvas.clipOutRect(picture);
            if (!whole) canvas.drawColor(Oel.VOID);
            if (strip != null) {
                box.set(whole ? 0 : window.left, whole ? 0 : window.top, whole ? getWidth() : window.right, whole ? getHeight() : window.bottom);
                brush.spill(canvas, strip.glow(elapsedNs, fps()), box, 0.62f);
                darken(canvas, box);
            }
            canvas.restore();
            if (picture.top > window.top + 6f * u) {
                brush.neon(canvas, picture.left, picture.right, picture.top - 5f * u, 5f * u, Oel.BLUE);
                brush.neon(canvas, picture.left, picture.right, picture.bottom + 5f * u, 5f * u, Oel.BLUE);
            }
        }

        /** Fades the spill to black away from the picture. */
        private void darken(Canvas canvas, RectF area) {
            if (picture.top > area.top) {
                shade.setShader(new LinearGradient(0, area.top, 0, picture.top, Oel.VOID, 0, Shader.TileMode.CLAMP));
                canvas.drawRect(area.left, area.top, area.right, picture.top, shade);
                shade.setShader(new LinearGradient(0, picture.bottom, 0, area.bottom, 0, Oel.VOID, Shader.TileMode.CLAMP));
                canvas.drawRect(area.left, picture.bottom, area.right, area.bottom, shade);
            }
            if (picture.left > area.left) {
                shade.setShader(new LinearGradient(area.left, 0, picture.left, 0, Oel.VOID, 0, Shader.TileMode.CLAMP));
                canvas.drawRect(area.left, area.top, picture.left, area.bottom, shade);
                shade.setShader(new LinearGradient(picture.right, 0, area.right, 0, 0, Oel.VOID, Shader.TileMode.CLAMP));
                canvas.drawRect(picture.right, area.top, area.right, area.bottom, shade);
            }
        }

        private void drawName(Canvas canvas) {
            brush.plate(canvas, name, 26f * u, u, Oel.PLATE, Oel.EDGE);
            brush.dots(canvas, "THOR LIVE", name.left + 34f * u, name.top + 28f * u, 9f * u, Oel.CYAN);
            brush.text(canvas, item == null ? "Your library is empty" : "Preview of the chosen wallpaper", name.left + 34f * u,
                    name.bottom - 32f * u, name.width() - 60f * u, 33f * u, Brush.PLAIN, Oel.INK);
        }

        /** Room for the level meter beside the text. Without it the meter goes underneath. */
        private float bars() {
            return whole ? 600f * u : 0f;
        }

        private float room() {
            float all = info.width() - 68f * u - (whole ? bars() + 40f * u : 0f);
            return all - (count.isEmpty() ? 0f : brush.dotText(count).width(5f * u) + 36f * u);
        }

        private float pitch() {
            return whole ? brush.pitch(title, room(), 7f * u, 10f * u) : brush.pitch(title, room(), 5.6f * u, 8f * u);
        }

        private void drawInfo(Canvas canvas) {
            brush.plate(canvas, info, 26f * u, u, Oel.PLATE, Oel.EDGE);
            float bars = bars();
            float x = info.left + 34f * u;
            float room = info.width() - 68f * u - (whole ? bars + 40f * u : 0f);
            float line = whole ? info.top + 68f * u : info.top + 62f * u;
            brush.display(canvas, title, x, line, room(), pitch(), Oel.CYAN, elapsedNs - sinceNs);
            if (!count.isEmpty()) {
                float pitch = 5f * u;
                float end = x + room - brush.dotText(count).width(pitch);
                brush.dots(canvas, count, end, line + DotText.height(pitch()) / 2f - DotText.height(pitch), pitch, Oel.INK);
            }
            float under = line + (whole ? 76f : 70f) * u;
            float used = 0;
            if (item != null) used = tag(canvas, item.badge(), x, under) + 18f * u;
            brush.text(canvas, facts, x + used, brush.middle(under, 34f * u, Brush.PLAIN), room - used, 34f * u, Brush.PLAIN, Oel.INK);
            if (whole) box.set(info.right - 34f * u - bars, info.top + 26f * u, info.right - 34f * u, info.bottom - 26f * u);
            else if (info.height() > 250f * u) box.set(x, under + 44f * u, info.right - 34f * u, info.bottom - 28f * u);
            else return;
            drawLevels(canvas, box.left, box.top, box.right, box.bottom);
        }

        private float tag(Canvas canvas, String text, float x, float cy) {
            float width = brush.measure(text, 32f * u, Brush.HEAVY) + 32f * u;
            box.set(x, cy - 25f * u, x + width, cy + 25f * u);
            brush.fill(canvas, box, 12f * u, Oel.CYAN);
            brush.textCentered(canvas, text, box.centerX(), cy, width, 32f * u, Brush.HEAVY, Oel.NIGHT);
            return width;
        }

        /** A level meter that follows the picture: each column is how bright that part of the frame is. */
        private void drawLevels(Canvas canvas, float left, float top, float right, float bottom) {
            float[] levels = levels();
            float step = (right - left) / Filmstrip.BANDS;
            float rise = (bottom - top) / BLOCKS;
            for (int band = 0; band < Filmstrip.BANDS; band++) {
                int lit = Math.round(levels[band] * BLOCKS);
                int peak = Math.min(BLOCKS - 1, Math.round(peaks[band] * BLOCKS));
                for (int block = 0; block < BLOCKS; block++) {
                    float x = left + band * step;
                    float y = bottom - (block + 1) * rise;
                    box.set(x, y + 3f * u, x + step - 5f * u, y + rise);
                    int color = block < lit ? Oel.mix(Oel.BLUE, Oel.CYAN, block / (BLOCKS - 2f)) : block == peak && peak > 0 ? Oel.INK : Oel.UNLIT;
                    brush.fill(canvas, box, 2f * u, color);
                }
            }
        }

        /** Both screens and what they show right now. */
        private void drawMap(Canvas canvas) {
            brush.plate(canvas, map, 26f * u, u, Oel.PLATE, Oel.EDGE);
            float tall = map.height() - 36f * u;
            float each = (tall - 10f * u) / 2f;
            float x = map.left + 20f * u;
            float y = map.top + 18f * u;
            float wide = each * 16f / 9f;
            box.set(x, y, x + wide, y + each);
            drawScreen(canvas, box, Assignments.DISPLAY_TOP, deck.target() != Target.BOTTOM);
            float low = each * 1240f / 1080f;
            box.set(x + (wide - low) / 2f, y + each + 10f * u, x + (wide + low) / 2f, y + tall);
            drawScreen(canvas, box, Assignments.DISPLAY_BOTTOM, deck.target() != Target.TOP);
            float text = x + wide + 26f * u;
            if (deck.assigned().span()) {
                label(canvas, "SPAN", nameOn(Assignments.DISPLAY_TOP), text, y + tall / 2f);
            } else {
                label(canvas, "TOP", nameOn(Assignments.DISPLAY_TOP), text, y + each / 2f);
                label(canvas, "BOTTOM", nameOn(Assignments.DISPLAY_BOTTOM), text, y + each * 1.5f + 10f * u);
            }
        }

        private void drawScreen(Canvas canvas, RectF area, int displayId, boolean chosen) {
            Deck.Show show = deck.on(displayId);
            int fps = show.item() == null ? 1 : TargetCard.fps(deck, show.item());
            brush.miniScreen(canvas, area, u, show, strips.get(show.item()), elapsedNs, fps, chosen);
        }

        private void label(Canvas canvas, String screen, String playing, float x, float cy) {
            brush.dots(canvas, screen, x, cy - 41f * u, 5f * u, Oel.CYAN);
            brush.text(canvas, playing, x, cy + 34f * u, map.right - 24f * u - x, 36f * u, Brush.HEAVY, Oel.INK);
        }

        private String nameOn(int displayId) {
            Library.Item on = deck.on(displayId).item();
            return on == null ? "Empty" : on.name;
        }
    }
}
