package dev.thorfiles.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EdgeEffect;
import android.widget.OverScroller;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * A list or a grid of any length. Only the rows that show exist as views, and they are used again while it scrolls. Each
 * kind of row has one height, which is known without measuring, so 100,000 rows cost no more than twenty.
 */
public final class Lines extends ViewGroup implements PadView {
    /** What is in the list. All calls come on the main thread. */
    public abstract static class Adapter {
        public abstract int count();

        /** Rows of the same kind share their views. 0, 1, 2 and so on. */
        public int kind(int i) {
            return 0;
        }

        /** The height of all rows of this kind, for cells of this width. */
        public abstract int height(int kind, int width);

        /** Whether it takes the whole width of a grid, like a heading. */
        public boolean full(int kind) {
            return false;
        }

        /** Whether it can have the focus. Headings can't. */
        public boolean takesFocus(int i) {
            return true;
        }

        public abstract View make(Kit k, int kind);

        public abstract void bind(View v, int i);

        /** Something that stays the same when rows come and go around it, so that the list keeps its place. */
        public Object id(int i) {
            return i;
        }

        public void click(int i) {
        }

        /** A long press. */
        public void hold(int i) {
        }

        /** A tap on the icon of a {@link Row}. Without anything else, the same as a tap on the row. */
        public void icon(int i) {
            click(i);
        }

        /** A long press on the icon of a {@link Row}, or on the mark of a {@link Tile}. */
        public void holdIcon(int i) {
            hold(i);
        }

        /** The finger moves on after a long press. True if the row goes with it, see {@link Stage#grab}. */
        public boolean pull(int i) {
            return false;
        }

        /** The finger is up after a long press, where it was. */
        public void letGo(int i) {
        }

        /** A long press below the last row. */
        public void holdEmpty() {
        }

        /** A press on the controller while this row has the focus, before the list sees it. */
        public boolean press(Press p, int i) {
            return false;
        }

        /** What stands beside the handle while the user pulls it, such as a letter or a date. */
        public String bubble(int i) {
            return null;
        }

        /** What the A button does with this row, in words. */
        public String hint(int i) {
            return "Open";
        }
    }

    /** Where a list was, for the next time. */
    public static final class Place {
        /** The first row that showed, or null for the start of the list. */
        final Object first, row;
        final int into;
        /** Whether the row with the focus showed. */
        final boolean seen;

        Place(Object first, int into, Object row, boolean seen) {
            this.first = first;
            this.into = into;
            this.row = row;
            this.seen = seen;
        }
    }

    static final class Slot extends LayoutParams {
        int index = -1;
        Object id;
        final int kind;

        Slot(int kind) {
            super(0, 0);
            this.kind = kind;
        }
    }

    private static final long HANDLE_TIME = 1300;

    private final Kit k;
    private Adapter adapter;
    private final List<View> shown = new ArrayList<>();
    private final List<ArrayDeque<View>> spare = new ArrayList<>();
    private final OverScroller scroller;
    private final EdgeEffect overTop, overBottom;
    private final int slop, leastFling, mostFling;
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint bubblePaint;
    private final RectF box = new RectF();
    private final Rect rect = new Rect();
    private final Runnable hideHandle = () -> handle(false);

    private int cellWidth;
    private int columns = 1;
    /** The top of each row, without the scrolling, and one more for the end. */
    private int[] tops = new int[1];
    private int[] column = new int[0];
    /** As many as were there when it was last arranged. */
    private int count;
    private int offset;
    private int row = -1;
    private Object rowId;
    private Place wanted;
    private boolean laidOut, stale = true, showRow;
    /** The list itself gave the row the focus, so another one can have it as well. */
    private boolean byItself;
    private IntConsumer onRow;
    private Runnable onScroll;

    private VelocityTracker velocity;
    private float lastY, downX, downY;
    private boolean dragging, onHandle, handleShown;
    /** The row that got a long press with this finger, or -1, and whether the gesture is over for the list. */
    private int held = -1;
    private Object heldId;
    private boolean spent;
    private final Runnable holdEmpty = this::holdEmpty;
    private float handleAlpha;

    public Lines(Kit kit, Adapter adapter) {
        super(kit.context);
        Context c = kit.context;
        k = kit;
        this.adapter = adapter;
        scroller = new OverScroller(c);
        overTop = new EdgeEffect(c);
        overBottom = new EdgeEffect(c);
        overTop.setColor(k.accent);
        overBottom.setColor(k.accent);
        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop();
        leastFling = vc.getScaledMinimumFlingVelocity();
        mostFling = vc.getScaledMaximumFlingVelocity();
        bubblePaint = Type.TITLE.paint(c, k.look.text);
        setWillNotDraw(false);
        setClipToPadding(false);
        setMotionEventSplittingEnabled(false);
    }

    // What is in it.

    public Adapter adapter() {
        return adapter;
    }

    /** Shows something else, from the start. */
    public void adapter(Adapter a) {
        if (adapter == a) {
            changed();
            return;
        }
        scroller.forceFinished(true);
        removeAllViews();
        shown.clear();
        spare.clear();
        adapter = a;
        offset = count = 0;
        row = -1;
        rowId = null;
        wanted = null;
        laidOut = showRow = false;
        changed();
    }

    /** A grid whose cells are at least this wide. 0 makes it a list again. */
    public void cells(int width) {
        if (cellWidth == width) return;
        cellWidth = width;
        changed();
    }

    public int columns() {
        return columns;
    }

    /** Rows were added, removed or reordered. The list stays where it is, and so does the focus. */
    public void changed() {
        // The adapter may have other rows already, so this counts on nothing but what was written down before.
        if (wanted == null && laidOut && !stale) wanted = place();
        stale = true;
        requestLayout();
        invalidate();
    }

    /** Only the content of this row is different. */
    public void changed(int i) {
        View v = view(i);
        if (v != null) adapter.bind(v, i);
    }

    /** The content of any row may be different, but there are as many as before, in the same order. */
    public void bindAgain() {
        settle();
        for (View v : shown) adapter.bind(v, slot(v).index);
    }

    private static Slot slot(View v) {
        return (Slot) v.getLayoutParams();
    }

    /** The view of a row, or null if it doesn't show. */
    public View view(int i) {
        settle();
        return shownAt(i);
    }

    private View shownAt(int i) {
        for (View v : shown) {
            if (slot(v).index == i) return v;
        }
        return null;
    }

    /** The row at this place of the view, or -1. */
    public int rowAt(float x, float y) {
        settle();
        for (View v : shown) if (x >= v.getLeft() && x < v.getRight() && y >= v.getTop() && y < v.getBottom()) return slot(v).index;
        return -1;
    }

    public int firstShown() {
        settle();
        return stale || count == 0 ? -1 : at(offset + getPaddingTop());
    }

    public int lastShown() {
        settle();
        return stale || count == 0 ? -1 : Math.max(0, at(offset + getHeight() - getPaddingBottom() - 1));
    }

    public Place place() {
        if (wanted != null) return wanted;
        View first = null;
        // At the start it stays there, even if rows come in above.
        if (offset > 0) for (View v : shown) {
            if (v.getBottom() > getPaddingTop() && (first == null || slot(v).index < slot(first).index)) first = v;
        }
        boolean seen = shownAt(row) != null;
        return first == null ? new Place(null, 0, rowId, seen) : new Place(slot(first).id, -first.getTop(), rowId, seen);
    }

    /** Goes back to a place as soon as its rows are there. Null is the start. */
    public void place(Place p) {
        wanted = p;
        if (p == null) {
            scroller.forceFinished(true);
            offset = 0;
            row = -1;
            rowId = null;
        }
        showRow = false;
        stale = true;
        requestLayout();
    }

    private int find(Object id, int near) {
        if (id == null) return -1;
        int n = adapter.count();
        // Mostly it is where it was, or close to it.
        for (int d = 0; d < n; d++) {
            int a = near - d, b = near + d;
            if (a < 0 && b >= n) return -1;
            if (a >= 0 && a < n && id.equals(adapter.id(a))) return a;
            if (b >= 0 && b < n && id.equals(adapter.id(b))) return b;
        }
        return -1;
    }

    // Layout.

    private int inner() {
        return getWidth() - getPaddingLeft() - getPaddingRight();
    }

    private void arrange() {
        int n = adapter.count(), width = Math.max(1, inner());
        count = n;
        columns = cellWidth <= 0 ? 1 : Math.max(1, width / cellWidth);
        if (tops.length != n + 1) tops = new int[n + 1];
        if (column.length != n) column = new int[n];
        int y = getPaddingTop(), c = 0, high = 0;
        int[] heights = new int[8];
        Arrays.fill(heights, -1);
        for (int i = 0; i < n; i++) {
            int kind = adapter.kind(i);
            if (kind >= heights.length) heights = Arrays.copyOf(heights, kind + 4);
            boolean full = columns == 1 || adapter.full(kind);
            if (heights[kind] <= 0) heights[kind] = adapter.height(kind, full ? width : width / columns);
            if (full && c > 0 || c >= columns) {
                y += high;
                c = high = 0;
            }
            tops[i] = y;
            column[i] = c;
            high = Math.max(high, heights[kind]);
            if (full) {
                y += high;
                c = high = 0;
            } else {
                c++;
            }
        }
        tops[n] = y + (c > 0 ? high : 0);
    }

    private int height(int i) {
        int kind = adapter.kind(i);
        return adapter.height(kind, cellWidthOf(kind));
    }

    private int cellWidthOf(int kind) {
        return columns == 1 || adapter.full(kind) ? inner() : inner() / columns;
    }

    private int most() {
        return Math.max(0, tops[tops.length - 1] + getPaddingBottom() - getHeight());
    }

    /** The first row of the line at this height. */
    private int at(int y) {
        int i = Arrays.binarySearch(tops, 0, count, y);
        if (i < 0) i = -i - 2;
        i = Math.max(0, Math.min(count - 1, i));
        while (i > 0 && column[i] > 0) i--;
        return i;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? k.dp(300) : MeasureSpec.getSize(h));
    }

    @Override
    protected void onLayout(boolean resized, int l, int t, int r, int b) {
        if (resized && !stale && laidOut) {
            if (wanted == null) wanted = place();
            stale = true;
        }
        settle();
        for (View v : shown) put(v, slot(v).index);
        overTop.setSize(r - l, b - t);
        overBottom.setSize(r - l, b - t);
    }

    /** Brings what shows in line with the adapter, if that has changed. Right away, so that no press meets old rows. */
    private void settle() {
        if (!stale || getWidth() == 0 || getHeight() == 0) return;
        stale = false;
        laidOut = true;
        int rowBefore = row;
        Object idBefore = rowId;
        arrange();
        List<View> before = new ArrayList<>(shown);
        shown.clear();
        Place to = wanted;
        wanted = null;
        if (to != null) restore(to);
        if (offset <= 0 && byItself) row = -1;
        row = Math.min(row, count - 1);
        Stage s = stage();
        if (row < 0 && count > 0 && s != null && s.focus() == this) {
            row = at(Math.max(0, Math.min(offset, most())) + getPaddingTop());
            byItself = true;
        }
        // What had the focus is gone. The next one that can have it takes its place.
        if (row >= 0 && !adapter.takesFocus(row)) row = next(row, 1) < count ? next(row, 1) : next(row, -1);
        rowId = row < 0 ? null : adapter.id(row);
        offset = Math.max(0, Math.min(offset, most()));
        keep(before);
        fill();
        if (showRow && row >= 0) reveal(row, true);
        showRow = false;
        if (row != rowBefore || !Objects.equals(rowId, idBefore)) post(this::tellRow);
        invalidate();
    }

    private void tellRow() {
        if (!stale) tell(null);
    }

    /** First whoever knows what the row stands for, and then the stage, which asks for that. Before: where the ring was, or null. */
    private void tell(Rect before) {
        if (onRow != null) onRow.accept(row);
        Stage s = stage();
        if (s != null) s.ringMoves(before, this);
    }

    private void restore(Place p) {
        int near = Math.max(0, Math.min(count - 1, row));
        int first = find(p.first, near);
        if (first >= 0) offset = tops[first] + p.into;
        int focus = find(p.row, near);
        if (focus >= 0) row = focus;
        if (p.first == null) offset = 0;
        else if (first < 0 && focus >= 0) offset = tops[focus] - getHeight() / 3;
        Stage s = stage();
        if (focus >= 0 && p.seen && !byItself && s != null && s.ringShows()) showRow = true;
        if (count == 0 && (p.first != null || p.row != null)) wanted = p;
    }

    /** A view goes on with its row if that still shows, because a finger may be on it. */
    private void keep(List<View> before) {
        for (int i = count == 0 ? 0 : at(offset); i < count && tops[i] < offset + getHeight(); i++) {
            for (View v : before) {
                if (slot(v).kind != adapter.kind(i) || !Objects.equals(slot(v).id, adapter.id(i))) continue;
                before.remove(v);
                show(v, i);
                break;
            }
        }
        for (View v : before) spare(v);
    }

    private void fill() {
        int top = offset, bottom = offset + getHeight();
        for (int i = shown.size() - 1; i >= 0; i--) {
            View v = shown.get(i);
            int at = slot(v).index;
            if (at < count && tops[at] + v.getHeight() > top && tops[at] < bottom) continue;
            shown.remove(i);
            spare(v);
        }
        if (count == 0) return;
        for (int i = at(top); i < count && tops[i] < bottom; i++) {
            if (shownAt(i) == null) show(take(adapter.kind(i)), i);
        }
    }

    private void spare(View v) {
        v.setVisibility(INVISIBLE);
        v.setPressed(false);
        // A tap that is under way was meant for the row that it showed until now.
        v.cancelPendingInputEvents();
        pool(slot(v).kind).push(v);
    }

    private ArrayDeque<View> pool(int kind) {
        while (spare.size() <= kind) spare.add(new ArrayDeque<>());
        return spare.get(kind);
    }

    private View take(int kind) {
        View v = pool(kind).poll();
        if (v != null) return v;
        v = adapter.make(k, kind);
        Slot s = new Slot(kind);
        v.setOnClickListener(x -> touched(s, adapter::click));
        v.setOnLongClickListener(x -> {
            boolean icon = x instanceof Drawn && ((Drawn) x).downOnPart();
            touched(s, i -> {
                held = i;
                heldId = rowId;
                if (icon) adapter.holdIcon(i);
                else adapter.hold(i);
            });
            return true;
        });
        if (v instanceof Row) ((Row) v).onIcon(() -> touched(s, adapter::icon));
        addViewInLayout(v, -1, s, true);
        return v;
    }

    /** From the row that a finger has touched, the user goes on with the buttons later. */
    private void touched(Slot s, IntConsumer what) {
        Object id = s.id;
        // The adapter may have other rows already than those that show.
        boolean other = stale;
        settle();
        int i = stale ? -1 : other ? find(id, s.index) : s.index;
        if (i < 0) return;
        if (i != row) {
            row = i;
            rowId = id;
            byItself = false;
            tell(null);
        }
        what.accept(i);
    }

    private void show(View v, int i) {
        slot(v).index = i;
        slot(v).id = adapter.id(i);
        adapter.bind(v, i);
        v.setVisibility(VISIBLE);
        boolean takes = adapter.takesFocus(i);
        v.setClickable(takes);
        v.setLongClickable(takes);
        shown.add(v);
        put(v, i);
    }

    private void put(View v, int i) {
        int w = cellWidthOf(slot(v).kind), h = height(i);
        if (v.getMeasuredWidth() != w || v.getMeasuredHeight() != h || v.isLayoutRequested()) {
            v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
        int x = getPaddingLeft() + column[i] * w, y = tops[i] - offset;
        v.layout(x, y, x + w, y + h);
    }

    @Override
    public boolean shouldDelayChildPressedState() {
        return true;
    }

    // Scrolling.

    public void onScroll(Runnable r) {
        onScroll = r;
    }

    @Override
    public boolean canScrollVertically(int way) {
        return way < 0 ? offset > 0 : offset < most();
    }

    @Override
    protected int computeVerticalScrollOffset() {
        return offset;
    }

    @Override
    protected int computeVerticalScrollRange() {
        return most() + getHeight();
    }

    /** Moves the content and returns how much of it was possible. */
    private int move(int dy) {
        settle();
        if (stale) return 0;
        int to = Math.max(0, Math.min(most(), offset + dy)), by = to - offset;
        if (by == 0) return 0;
        offset = to;
        for (View v : shown) v.offsetTopAndBottom(-by);
        fill();
        handle(true);
        invalidate();
        if (onScroll != null) onScroll.run();
        return by;
    }

    @Override
    public void scrollBy(int x, int y) {
        move(y);
    }

    public void toTop() {
        scroller.forceFinished(true);
        move(-offset);
    }

    @Override
    public void computeScroll() {
        if (!scroller.computeScrollOffset()) return;
        int want = scroller.getCurrY() - offset, did = move(want);
        if (did != want && !scroller.isFinished() && Math.abs(scroller.getCurrVelocity()) > leastFling && want != 0) {
            (want < 0 ? overTop : overBottom).onAbsorb((int) scroller.getCurrVelocity());
            scroller.forceFinished(true);
        }
        postInvalidateOnAnimation();
    }

    private void glideTo(int y, boolean fast) {
        y = Math.max(0, Math.min(most(), y));
        if (!scroller.isFinished()) scroller.forceFinished(true);
        if (fast || Math.abs(y - offset) > getHeight() * 2) {
            move(y - offset);
            return;
        }
        scroller.startScroll(0, offset, 0, y - offset, 120);
        postInvalidateOnAnimation();
    }

    private boolean isLong() {
        return most() > getHeight() * 2;
    }

    private void handle(boolean show) {
        if (show && !isLong()) return;
        handleShown = show;
        removeCallbacks(hideHandle);
        if (show && !onHandle) postDelayed(hideHandle, HANDLE_TIME);
        invalidate();
    }

    private boolean atHandle(float x, float y) {
        if (!isLong() || handleAlpha < 0.3f || x < getWidth() - k.dp(30)) return false;
        handleBox();
        return y > box.top - k.dp(14) && y < box.bottom + k.dp(14);
    }

    private void handleBox() {
        float h = Math.max(k.dp(44), getHeight() * (float) getHeight() / (most() + getHeight()));
        float y = k.dp(4) + (getHeight() - h - k.dp(8)) * offset / Math.max(1, most());
        box.set(getWidth() - k.dp(9), y, getWidth() - k.dp(4), y + h);
    }

    private void pull(float y) {
        handleBox();
        float h = box.height(), part = (y - h / 2 - k.dp(4)) / Math.max(1, getHeight() - h - k.dp(8));
        move(Math.round(Math.max(0, Math.min(1, part)) * most()) - offset);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                lastY = downY = e.getY();
                held = -1;
                spent = false;
                dragging = !scroller.isFinished();
                scroller.forceFinished(true);
                onHandle = atHandle(e.getX(), e.getY());
                track(e, true);
                return dragging || onHandle;
            case MotionEvent.ACTION_MOVE:
                if (held >= 0 && Math.hypot(e.getX() - downX, e.getY() - downY) > slop) {
                    spent = true;
                    endHold(adapter::pull);
                }
                // After a long press the list stays where it is.
                if (held >= 0 || spent) return false;
                track(e, false);
                if (!dragging && Math.abs(e.getY() - downY) > slop) {
                    dragging = true;
                    lastY = e.getY();
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return dragging;
            case MotionEvent.ACTION_UP:
                if (held >= 0) endHold(adapter::letGo);
                dragging = false;
                return false;
            case MotionEvent.ACTION_CANCEL:
                held = -1;
                dragging = false;
                return false;
            default:
                return dragging;
        }
    }

    /** Other rows may have come in while the finger was down. */
    private void endHold(IntConsumer then) {
        settle();
        int i = stale ? -1 : find(heldId, held);
        held = -1;
        if (i >= 0) then.accept(i);
    }

    private void track(MotionEvent e, boolean start) {
        if (velocity == null) velocity = VelocityTracker.obtain();
        else if (start) velocity.clear();
        velocity.addMovement(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (onHandle) {
                    handle(true);
                    pull(y);
                } else if (!dragging) {
                    postDelayed(holdEmpty, ViewConfiguration.getLongPressTimeout());
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                track(e, false);
                if (onHandle) {
                    pull(y);
                    return true;
                }
                if (!dragging && Math.abs(y - downY) > slop) {
                    removeCallbacks(holdEmpty);
                    dragging = true;
                    lastY = y;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    int want = Math.round(lastY - y), did = move(want);
                    lastY = y;
                    if (did != want) {
                        float over = (want - did) / (float) getHeight(), x = e.getX() / getWidth();
                        if (over < 0) overTop.onPullDistance(-over, x);
                        else overBottom.onPullDistance(over, 1 - x);
                        postInvalidateOnAnimation();
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                track(e, false);
                velocity.computeCurrentVelocity(1000, mostFling);
                float v = velocity.getYVelocity();
                if (dragging && !onHandle && Math.abs(v) > leastFling) {
                    scroller.fling(0, offset, 0, Math.round(-v), 0, 0, 0, most());
                    postInvalidateOnAnimation();
                }
                end();
                return true;
            case MotionEvent.ACTION_CANCEL:
                end();
                return true;
            default:
                return true;
        }
    }

    private void holdEmpty() {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        adapter.holdEmpty();
    }

    private void end() {
        removeCallbacks(holdEmpty);
        dragging = false;
        overTop.onRelease();
        overBottom.onRelease();
        if (onHandle) {
            onHandle = false;
            handle(true);
        }
        postInvalidateOnAnimation();
    }

    @Override
    public void draw(Canvas c) {
        super.draw(c);
        boolean more = false;
        if (!overTop.isFinished()) more = overTop.draw(c);
        if (!overBottom.isFinished()) {
            int state = c.save();
            c.translate(-getWidth(), getHeight());
            c.rotate(180, getWidth(), 0);
            more |= overBottom.draw(c);
            c.restoreToCount(state);
        }
        float want = handleShown || onHandle ? 1 : 0;
        if (handleAlpha != want) {
            handleAlpha += Math.signum(want - handleAlpha) * 0.14f;
            handleAlpha = Math.max(0, Math.min(1, handleAlpha));
            more = true;
        }
        if (handleAlpha > 0 && isLong()) drawHandle(c);
        if (more) postInvalidateOnAnimation();
    }

    private void drawHandle(Canvas c) {
        handleBox();
        if (onHandle) box.left -= k.dp(3);
        // A dark and a light edge, so that it can be seen on rows and on pictures.
        box.inset(-k.dp(1), -k.dp(1));
        handlePaint.setColor(k.look.ground);
        handlePaint.setAlpha(Math.round(handleAlpha * 255));
        c.drawRoundRect(box, box.width() / 2, box.width() / 2, handlePaint);
        box.inset(k.dp(1), k.dp(1));
        handlePaint.setColor(onHandle ? k.accent : k.look.dim);
        handlePaint.setAlpha(Math.round(handleAlpha * 255));
        c.drawRoundRect(box, box.width() / 2, box.width() / 2, handlePaint);
        if (!onHandle || count == 0 || stale) return;
        String s = adapter.bubble(at(offset + getHeight() / 2));
        if (s == null || s.isEmpty()) return;
        float w = bubblePaint.measureText(s) + k.dp(28), h = k.dp(44), mid = Math.max(h / 2, Math.min(getHeight() - h / 2, box.centerY()));
        float right = getWidth() - k.dp(26);
        box.set(right - w, mid - h / 2, right, mid + h / 2);
        handlePaint.setColor(k.look.text);
        c.drawRoundRect(box, h / 2, h / 2, handlePaint);
        bubblePaint.setColor(k.look.on(k.look.text));
        c.drawText(s, box.left + k.dp(14), mid - (bubblePaint.ascent() + bubblePaint.descent()) / 2, bubblePaint);
    }

    // The controller.

    /** Hears which row has the focus. */
    public void onRow(IntConsumer r) {
        onRow = r;
    }

    /** The row with the focus, or -1. */
    public int row() {
        settle();
        return row;
    }

    /** Whether the focus can't go any further up or down. */
    public boolean atEnd(Press.Key way) {
        settle();
        if (row < 0 || stale) return true;
        int to = upright(row, way == Press.Key.UP);
        return to < 0 || to >= count || to == row;
    }

    /** Puts the focus on a row and shows it. */
    public void row(int i) {
        settle();
        if (i < 0 || i >= adapter.count()) return;
        boolean moves = i != row;
        row = i;
        rowId = adapter.id(i);
        byItself = false;
        if (stale) {
            showRow = true;
            wanted = new Place(wanted == null ? null : wanted.first, wanted == null ? 0 : wanted.into, rowId, true);
        } else {
            reveal(i, true);
        }
        if (moves) tell(null);
        invalidate();
    }

    private Stage stage() {
        return Stage.of(this);
    }

    private void go(int to, boolean fast) {
        boolean had = ring(rect);
        Rect before = had ? new Rect(rect) : null;
        int old = offset;
        row = to;
        rowId = adapter.id(to);
        byItself = false;
        reveal(to, fast);
        if (before != null) before.offset(0, old - offset);
        tell(before);
    }

    private void reveal(int i, boolean fast) {
        int h = height(i), top = tops[i], room = Math.min(h, (getHeight() - h) / 3);
        int least = top + h + room + getPaddingBottom() - getHeight(), most = top - room - getPaddingTop();
        int goal = scroller.isFinished() ? offset : scroller.getFinalY();
        if (goal < least) glideTo(least, fast);
        else if (goal > most) glideTo(most, fast);
    }

    @Override
    public boolean ring(Rect out) {
        settle();
        if (row < 0 || stale) return false;
        int w = cellWidthOf(adapter.kind(row)), x = getPaddingLeft() + column[row] * w, y = tops[row] - offset;
        out.set(x, y, x + w, y + height(row));
        return true;
    }

    @Override
    public boolean takesFocus() {
        return adapter.count() > 0;
    }

    @Override
    public boolean comesFirst() {
        return true;
    }

    @Override
    public void enter(Press.Key way, Rect from) {
        settle();
        if (stale || count == 0) return;
        if (row >= 0 && (way == null || tops[row] + height(row) > offset && tops[row] < offset + getHeight())) return;
        boolean up = way == Press.Key.UP;
        int i = up ? lastShown() : firstShown();
        while (i >= 0 && i < count && !adapter.takesFocus(i)) i += up ? -1 : 1;
        if (i >= 0 && i < count) {
            row = i;
            rowId = adapter.id(i);
            byItself = way == null;
            if (onRow != null) onRow.accept(i);
        }
    }

    @Override
    public String hint() {
        settle();
        return row >= 0 && !stale ? adapter.hint(row) : null;
    }

    @Override
    public boolean scroll(float dx, float dy) {
        if (dy == 0 || move(Math.round(dy)) == 0) return false;
        along();
        return true;
    }

    @Override
    public void ringShows() {
        settle();
        along();
        if (row >= 0 && !stale) reveal(row, true);
    }

    /** The focus goes along with what can be seen, so that no button does something with a row out of sight. */
    private void along() {
        if (row < 0 || stale || Math.min(tops[row] + height(row), offset + getHeight()) - Math.max(tops[row], offset) > height(row) / 2) return;
        boolean up = tops[row] > offset;
        int i = row;
        do i = upright(i, up); while (i >= 0 && i < count && !whole(i));
        if (i < 0 || i >= count) return;
        row = i;
        rowId = adapter.id(i);
        byItself = false;
        tell(null);
        invalidate();
    }

    private boolean whole(int i) {
        return tops[i] >= offset && tops[i] + height(i) <= offset + getHeight();
    }

    @Override
    public boolean press(Press p) {
        settle();
        int n = count;
        if (n == 0 || stale) return false;
        if (row < 0) enter(null, null);
        if (row < 0) return false;
        if (adapter.press(p, row)) return true;
        int to = row;
        if (p.key == Press.Key.UP || p.key == Press.Key.DOWN) {
            boolean up = p.key == Press.Key.UP;
            if (p.second) to = up ? next(-1, 1) : next(n, -1);
            else to = upright(row, up);
        } else if (p.is(Press.Key.LEFT) && columns > 1 && column[row] > 0) {
            to = row - 1;
        } else if (p.is(Press.Key.RIGHT) && columns > 1 && row + 1 < n && column[row + 1] > column[row]) {
            to = row + 1;
        } else if (p.is(Press.Key.A)) {
            View v = view(row);
            if (v != null) {
                v.setPressed(true);
                v.postDelayed(() -> v.setPressed(false), 90);
            }
            adapter.click(row);
            return true;
        } else {
            return false;
        }
        if (to < 0 || to >= n || to == row) return p.again; // Held at the end: it stays here.
        go(to, p.again || p.second);
        return true;
    }

    private int next(int from, int step) {
        int i = from + step;
        while (i >= 0 && i < count && !adapter.takesFocus(i)) i += step;
        return i;
    }

    /** The row above or below, in the same column of a grid as far as the line has one. */
    private int upright(int from, boolean up) {
        int n = count, i = from, c = column[from];
        if (columns == 1) return next(from, up ? -1 : 1);
        if (up) {
            while (i > 0 && column[i] > 0) i--;
            i--;
            while (i >= 0 && !adapter.takesFocus(i)) i--;
            while (i > 0 && column[i] > c) i--;
            return i;
        }
        i++;
        while (i < n && column[i] > 0) i++;
        while (i < n && !adapter.takesFocus(i)) i++;
        while (i + 1 < n && column[i] < c && column[i + 1] > column[i]) i++;
        return i;
    }
}
