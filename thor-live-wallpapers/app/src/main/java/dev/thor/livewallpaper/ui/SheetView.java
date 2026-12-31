package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.ViewGroup;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments;
import dev.thor.livewallpaper.Library;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Import, menu, delete and link sheets: a title and a list of large rows over the dimmed deck. */
final class SheetView extends ViewGroup {
    private static final float WIDTH = 1060f;
    private static final float HEAD = 142f;
    private static final float ROW = 122f;
    private static final float GAP = 18f;
    private static final float FOOT = 118f;

    private final Brush brush;
    private final Deck deck;
    private final RectF sheet = new RectF();
    private final TextPaint footType = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final List<RowView> lines = new ArrayList<>();
    private List<Deck.Row> shown = List.of();
    private float unit = 1f;
    private float u = 1f;
    private String title = "";
    private String foot = "";
    private boolean warn;

    SheetView(Context context, Brush brush, Deck deck) {
        super(context);
        this.brush = brush;
        this.deck = deck;
        setWillNotDraw(false);
        setClipChildren(false);
        setClickable(true);
        setFocusable(false);
        setSoundEffectsEnabled(false);
        setOnClickListener(v -> deck.press(Deck.Key.B));
        setContentDescription("Close");
    }

    void setUnit(float unit) {
        this.unit = unit;
    }

    void show() {
        List<Deck.Row> rows = deck.rows();
        setVisibility(rows.isEmpty() ? GONE : VISIBLE);
        if (rows.isEmpty()) return;
        if (!rows.equals(shown)) {
            shown = rows;
            removeAllViews();
            lines.clear();
            for (Deck.Row row : rows) {
                RowView line = new RowView(getContext(), brush, row);
                lines.add(line);
                addView(line);
            }
        }
        for (int i = 0; i < lines.size(); i++) lines.get(i).show(i == deck.row());
        title = title();
        foot = foot();
        arrange();
        invalidate();
    }

    private String title() {
        return switch (deck.mode()) {
            case IMPORT -> "IMPORT";
            case LINK -> "LINK";
            case MENU -> "MENU";
            case DELETE -> "DELETE?";
            case BROWSE, TRY_ON -> "";
        };
    }

    private String foot() {
        warn = false;
        return switch (deck.mode()) {
            case MENU -> {
                if (!deck.live()) yield "Nothing shows on your screens until you set this app as the live wallpaper.";
                warn = !deck.playsOn(Assignments.DISPLAY_BOTTOM);
                yield warn
                        ? "Android has not started the wallpaper on the bottom screen (display 4). Logcat tag: ThorWallpaper."
                        : "Android is drawing the wallpaper on both screens.";
            }
            case IMPORT -> "Files are copied into this app. Up to 48 MB each.";
            case LINK -> "Type or paste the link on the top screen.";
            case DELETE -> {
                Library.Item item = deck.current();
                yield item == null || deck.placesOf(item).isEmpty()
                        ? "Your original file is not touched."
                        : "It comes off your screens too. Your original file is not touched.";
            }
            case BROWSE, TRY_ON -> "";
        };
    }

    private void arrange() {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0 || lines.isEmpty()) return;
        float height = HEAD + lines.size() * (ROW + GAP) + FOOT;
        u = Math.min(unit, Math.min(h / (height + 40f), w / (WIDTH + 60f)));
        sheet.set((w - WIDTH * u) / 2f, (h - height * u) / 2f, (w + WIDTH * u) / 2f, (h + height * u) / 2f);
        float y = sheet.top + HEAD * u;
        for (RowView line : lines) {
            line.place(sheet.left + 40f * u, y, sheet.width() - 80f * u, ROW * u, u);
            y += (ROW + GAP) * u;
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        arrange();
    }

    /** A touch on the sheet itself is not a touch outside it. */
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (sheet.contains(event.getX(), event.getY())) return true;
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(Oel.fade(Oel.VOID, 0.82f));
        brush.plate(canvas, sheet, 34f * u, u, Oel.PLATE, Oel.CYAN);
        brush.neon(canvas, sheet.left + 60f * u, sheet.right - 60f * u, sheet.top + 104f * u, 4f * u, Oel.BLUE);
        brush.dots(canvas, title, sheet.left + 48f * u, sheet.top + 34f * u, 7f * u, Oel.CYAN);
        float right = sheet.right - 48f * u;
        float back = brush.measure("Back", 34f * u, Brush.HEAVY);
        brush.text(canvas, "Back", right - back, brush.middle(sheet.top + 58f * u, 34f * u, Brush.HEAVY), back + 2f, 34f * u,
                Brush.HEAVY, Oel.INK);
        brush.cap(canvas, right - back - 42f * u, sheet.top + 58f * u, 26f * u, "B", false);
        drawFoot(canvas);
    }

    private void drawFoot(Canvas canvas) {
        float x = sheet.left + 48f * u;
        float cy = sheet.bottom - (FOOT + 8f) / 2f * u;
        if (warn) {
            brush.icon(canvas, Icon.WARNING, x + 22f * u, cy, 44f * u, Oel.AMBER);
            x += 62f * u;
        }
        footType.setTypeface(Brush.PLAIN);
        footType.setTextSize(30f * u);
        footType.setColor(warn ? Oel.INK : Oel.SOFT);
        int width = Math.max(1, Math.round(sheet.right - 48f * u - x));
        StaticLayout text = StaticLayout.Builder.obtain(foot, 0, foot.length(), footType, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(2).build();
        canvas.save();
        canvas.translate(x, cy - text.getHeight() / 2f);
        text.draw(canvas);
        canvas.restore();
    }

    private final class RowView extends Panel {
        private final Deck.Row row;
        private float touchX;

        RowView(Context context, Brush brush, Deck.Row row) {
            super(context, brush, null);
            this.row = row;
            setOnClickListener(v -> tapped());
        }

        void show(boolean cursor) {
            setCursor(cursor);
            setContentDescription(name() + ". " + detail() + (value().isEmpty() ? "" : ". " + value()));
            invalidate();
        }

        @Override
        protected float growth() {
            return 0.012f;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            touchX = event.getX();
            return super.onTouchEvent(event);
        }

        private void tapped() {
            // There are two scales, so a tap anywhere switches to the other one.
            if (row == Deck.Row.SCALE || value().isEmpty() || touchX < plate.right - 2f * side()) deck.tapRow(row);
            else deck.tapStep(row, touchX < plate.right - side() ? -1 : 1);
        }

        /** From the end of the row to the middle of its value. The arrows are inside twice this. */
        private float side() {
            return (row == Deck.Row.SCALE ? 227f : 165f) * u;
        }

        @Override
        protected void drawPlate(Canvas canvas) {
            boolean lit = hasCursor();
            int ink = lit ? Oel.NIGHT : Oel.INK;
            brush.plate(canvas, plate, radius(), u, lit ? Oel.CYAN : Oel.PLATE_LIT, lit ? Oel.CYAN : Oel.EDGE);
            float cy = plate.centerY();
            boolean danger = row == Deck.Row.DELETE || row == Deck.Row.CONFIRM_DELETE;
            brush.icon(canvas, icon(), plate.left + 62f * u, cy, 60f * u, lit ? Oel.NIGHT : danger ? Oel.ROSE : Oel.CYAN);
            String value = value();
            float x = plate.left + 118f * u;
            float room = plate.right - x - (value.isEmpty() ? 24f * u : 2f * side() + 10f * u);
            brush.text(canvas, name(), x, cy - 6f * u, room, 40f * u, Brush.HEAVY, ink);
            brush.text(canvas, detail(), x, cy + 38f * u, room, 30f * u, Brush.PLAIN, lit ? Oel.NIGHT : Oel.SOFT);
            if (value.isEmpty()) return;
            float middle = plate.right - side();
            float arrow = side() - 47f * u;
            brush.textCentered(canvas, value, middle, cy, 2f * side() - 130f * u, 44f * u, Brush.HEAVY, ink);
            brush.arrow(canvas, middle - arrow, cy, 34f * u, false, ink);
            brush.arrow(canvas, middle + arrow, cy, 34f * u, true, ink);
        }

        private Icon icon() {
            return switch (row) {
                case FILE -> Icon.FILE;
                case PICTURES -> Icon.PICTURES;
                case LINK -> Icon.LINK;
                case WAITING, KEEP -> Icon.BACK;
                case LIVE -> deck.live() ? Icon.CHECK : Icon.THOR;
                case CLEAR -> Icon.CLEAR;
                case SCALE -> Icon.SCALE;
                case LKD_FPS, OTHER_FPS -> Icon.SPEED;
                case DELETE, CONFIRM_DELETE -> Icon.DELETE;
            };
        }

        private String name() {
            return switch (row) {
                case FILE -> "File";
                case PICTURES -> "Pictures";
                case LINK -> "Link";
                case WAITING -> "Cancel";
                case LIVE -> "Set as live wallpaper";
                case CLEAR -> "Clear " + (deck.clearTarget() == null ? "" : Deck.nameOf(deck.clearTarget()));
                case SCALE -> "Scale";
                case LKD_FPS -> ".lkd speed";
                case OTHER_FPS -> "GIF, picture and video speed";
                case DELETE -> "Delete this wallpaper";
                case KEEP -> "Keep it";
                case CONFIRM_DELETE -> "Delete it";
            };
        }

        private String detail() {
            Library.Item item = deck.current();
            String current = item == null ? "" : item.name;
            return switch (row) {
                case FILE -> "One .lkd, GIF, picture, MP4 or WebM";
                case PICTURES -> "One, or several as the frames of an animation";
                case LINK -> "An https link to a file";
                case WAITING -> "Go back without importing";
                case LIVE -> deck.live() ? "It is your wallpaper now" : "Android asks you to confirm";
                case CLEAR -> cleared();
                case SCALE -> crops() ? "Keeps its shape, trims edges" : "Shows all of the picture";
                case LKD_FPS -> "16 unless you change it";
                case OTHER_FPS -> "The most frames drawn each second";
                case DELETE, CONFIRM_DELETE -> current;
                case KEEP -> "Go back to the menu";
            };
        }

        private String cleared() {
            Assignments.Target target = deck.clearTarget();
            if (target == null) return "";
            int display = target == Assignments.Target.BOTTOM ? Assignments.DISPLAY_BOTTOM : Assignments.DISPLAY_TOP;
            Library.Item item = deck.on(display).item();
            String name = item == null ? "a missing file" : item.name;
            return target == Assignments.Target.SPAN ? "Takes down " + name + " from both screens" : "Takes down " + name;
        }

        private boolean crops() {
            return deck.assigned().scale == Fit.Scale.CROP;
        }

        private String value() {
            return switch (row) {
                case SCALE -> crops() ? "Crop/zoom to fill" : "Stretch to fill";
                case LKD_FPS -> String.format(Locale.US, "%d fps", deck.assigned().lkdFps);
                case OTHER_FPS -> String.format(Locale.US, "%d fps", deck.assigned().otherFps);
                default -> "";
            };
        }
    }
}
