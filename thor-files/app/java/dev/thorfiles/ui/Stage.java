package dev.thorfiles.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The root view of one display. From back to front it holds the screen's own views with a strip above and one below
 * them, a cover over all of that for the lock of the app, {@link Overlay}s, a short message, and the ring around what
 * has the focus.
 *
 * <p>The focus is the app's own and not Android's, because Android has one for each window and hides it after a touch.
 * Every view that can be clicked can have it, and every {@link PadView}.
 */
public final class Stage extends FrameLayout {
    /** Which of Android's own bars stay beside the app. A swipe from the edge shows the others for a moment. */
    public enum Bars {
        BOTH, TOP, NONE
    }

    /** Takes all touches of one gesture, such as the one that drags a file around. In the stage's coordinates. */
    public interface Grip {
        void move(float x, float y);

        /** The finger is up. The speed is in pixels per second. */
        void drop(float x, float y, float speedX, float speedY);

        /** It was broken off: with the B button, or because the display went away. */
        void cancel();
    }

    private static final long GLIDE = 110;
    private static Bars wanted = Bars.TOP;

    /** Whether this is the top display. */
    public final boolean top;
    private final LinearLayout column, head, foot;
    private final FrameLayout body, cover, layers, messages, effects;
    private final List<Overlay> overlays = new ArrayList<>();
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG), edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final DecelerateInterpolator ease = new DecelerateInterpolator(1.6f);
    private final Outline outline = new Outline();
    private final Rect rect = new Rect(), whole = new Rect(), from = new Rect(), drawnAt = new Rect();
    private final RectF ring = new RectF(), glideFrom = new RectF(), drawn = new RectF();
    private final float density;
    private View focus;
    private boolean ringOn, ringDrawn, fullScreen, wasInSight;
    /** Will be scrolled to as soon as it has a size. */
    private View late;
    /** The message was there before the overlay in front opened, so it lies behind that. */
    private boolean messageBehind;
    /** The focus moves as a part of something that is told once it is over. */
    private boolean quiet;
    private long glideStart;
    private final ViewTreeObserver.OnPreDrawListener follow = this::follow;
    private Runnable onFocus;
    private Supplier<View> first;
    private View low;
    private Grip grip;
    /** The view that had the gesture before knows that it is over for it. */
    private boolean handedOver;
    private VelocityTracker speed;

    public Stage(Context c, boolean top) {
        super(c);
        this.top = top;
        density = getResources().getDisplayMetrics().density;
        column = upright();
        addView(column, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        head = upright();
        body = new FrameLayout(c);
        foot = upright();
        column.addView(head, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        column.addView(body, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        column.addView(foot, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        cover = layer();
        cover.setVisibility(GONE);
        layers = layer();
        messages = layer();
        messages.setClickable(false);
        effects = layer();
        effects.setClickable(false);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDescendantFocusability(FOCUS_BEFORE_DESCENDANTS);
        setDefaultFocusHighlightEnabled(false);
        setMotionEventSplittingEnabled(false);
        setChildrenDrawingOrderEnabled(true);
        ringPaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStyle(Paint.Style.STROKE);
        look();
    }

    private LinearLayout upright() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private FrameLayout layer() {
        FrameLayout f = new FrameLayout(getContext());
        addView(f, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        return f;
    }

    /** Where the screens put their views. */
    public ViewGroup body() {
        return body;
    }

    /** The strip above the screens. */
    public ViewGroup head() {
        return head;
    }

    /** The strip below the screens. */
    public ViewGroup foot() {
        return foot;
    }

    /** Lies over everything except overlays. While it is {@link #covered}, nothing behind it can be used. */
    public ViewGroup cover() {
        return cover;
    }

    /** In front of everything, for what moves over the display for a moment. Nothing in it can be touched. */
    public ViewGroup effects() {
        return effects;
    }

    public void covered(boolean on) {
        if (on == (cover.getVisibility() == VISIBLE)) return;
        cover.setVisibility(on ? VISIBLE : GONE);
        column.setVisibility(on ? INVISIBLE : VISIBLE);
        setFocus(null, null);
    }

    private int dp(double v) {
        return (int) Math.round(v * density);
    }

    // The look.

    /** Takes the current colors, and builds the overlays again with them. */
    public void look() {
        Look l = Look.now();
        setBackgroundColor(l.bar);
        body.setBackgroundColor(l.ground);
        cover.setBackgroundColor(l.ground);
        ringPaint.setColor(l.ring);
        ringPaint.setStrokeWidth(dp(2.5));
        edgePaint.setColor(l.ringEdge);
        edgePaint.setStrokeWidth(dp(5));
        bars();
        for (Overlay o : new ArrayList<>(overlays)) {
            if (o.moves()) o.again();
            else o.close();
        }
        invalidate();
    }

    /** For all displays. They take it over with the next {@link #look}. */
    public static void bars(Bars b) {
        wanted = b;
    }

    /** Over the whole display, without Android's bars, for pictures and video. */
    public void fullScreen(boolean on) {
        fullScreen = on;
        bars();
        requestApplyInsets();
    }

    private void bars() {
        WindowInsetsController bars = getWindowInsetsController();
        if (bars == null) return;
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        bars.setSystemBarsAppearance(Look.now().night || fullScreen ? 0 : light, light);
        bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        boolean status = !fullScreen && wanted != Bars.NONE, navigation = !fullScreen && wanted == Bars.BOTH;
        if (status) bars.show(WindowInsets.Type.statusBars());
        else bars.hide(WindowInsets.Type.statusBars());
        if (navigation) bars.show(WindowInsets.Type.navigationBars());
        else bars.hide(WindowInsets.Type.navigationBars());
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        int types = WindowInsets.Type.ime();
        if (!fullScreen) types |= WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
        Insets i = insets.getInsets(types);
        setPadding(i.left, i.top, i.right, i.bottom);
        return WindowInsets.CONSUMED;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(follow);
        bars();
    }

    /** Before each frame: views were built again or went away, or moved because something around them scrolls. */
    private boolean follow() {
        ensureFocus();
        if (late != null && late == focus) reveal(late, true);
        late = null;
        if (ringOn && focus != null && ringRect(focus, rect) && !rect.equals(drawnAt)) invalidate();
        if (inSight() != wasInSight) {
            wasInSight = !wasInSight;
            post(this::tell);
        }
        return true;
    }

    private void tell() {
        if (quiet) return;
        wasInSight = inSight();
        if (onFocus != null) onFocus.run();
    }

    private boolean inSight() {
        return focus != null && ringRect(focus, rect) && hider(focus, rect, false) == null;
    }

    /** The view around it that has scrolled it out of sight, all of it or most of it. Null if there is none. */
    private View hider(View v, Rect r, boolean wholly) {
        Rect box = new Rect();
        for (ViewParent p = v.getParent(); p != null && p != this; p = p.getParent()) {
            if (!scrolls(p)) continue;
            ((View) p).getDrawingRect(box);
            offsetDescendantRectToMyCoords((View) p, box);
            int part = wholly ? 1 : 2;
            if (!box.intersect(r) || box.width() < r.width() / part || box.height() < r.height() / part) return (View) p;
        }
        return null;
    }

    private static boolean scrolls(ViewParent p) {
        return p instanceof ScrollView || p instanceof HorizontalScrollView;
    }

    /** The focus goes along with what can be seen after everything has moved. */
    private void along() {
        Rect at = new Rect(), r = new Rect();
        if (!stays(focus) || !ringRect(focus, at)) return;
        View in = hider(focus, at, false), best = null;
        if (in == null) return;
        int least = Integer.MAX_VALUE;
        for (View v : candidates()) {
            if (!within(v, (ViewParent) in) || !ringRect(v, r) || hider(v, r, true) != null) continue;
            int far = Math.abs(r.centerX() - at.centerX()) + Math.abs(r.centerY() - at.centerY());
            if (far >= least) continue;
            least = far;
            best = v;
        }
        if (best == null) return;
        if (focus instanceof PadView) ((PadView) focus).leave();
        focus = best;
        if (best instanceof PadView) ((PadView) best).enter(null, null);
        invalidate();
        tell();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        getViewTreeObserver().removeOnPreDrawListener(follow);
        letGo();
        effects.removeAllViews();
        Stages.out(this);
    }

    /** Android brings keys only to a window in which some view has its focus, and a text field that is done leaves none. */
    @Override
    public void clearChildFocus(View child) {
        super.clearChildFocus(child);
        post(() -> {
            if (findFocus() == null) requestFocus();
        });
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        Stages.windowFocus(this, has);
    }

    // Overlays and messages.

    void add(Overlay o) {
        messageBehind = true;
        overlays.add(o);
        o.put(this, focus);
        View v = o.start();
        late = v != null && v.isEnabled() ? v : null;
        setFocus(late, null);
    }

    void remove(Overlay o, View before) {
        if (!overlays.remove(o)) return;
        setFocus(before != null && before.isAttachedToWindow() ? before : null, null);
    }

    ViewGroup layers() {
        return layers;
    }

    /** The overlay in front, or null. */
    public Overlay front() {
        return overlays.isEmpty() ? null : overlays.get(overlays.size() - 1);
    }

    List<Overlay> overlays() {
        return new ArrayList<>(overlays);
    }

    /** Makes room at the bottom for the app's own keyboard, which comes as the overlay in front. 0 when it is gone. */
    void keyboard(Overlay keys, int height) {
        column.setPadding(0, 0, 0, height);
        cover.setPadding(0, 0, 0, height);
        messages.setPadding(0, 0, 0, height);
        for (Overlay o : overlays) {
            if (o != keys) o.keyboard(height);
        }
    }

    /** Takes the overlays off that the filter names, so that they can show elsewhere or later. */
    List<Overlay> takeOverlays(Predicate<Overlay> which) {
        List<Overlay> all = new ArrayList<>();
        for (Overlay o : new ArrayList<>(overlays)) {
            if (!which.test(o)) continue;
            if (!o.moves()) {
                o.close();
                continue;
            }
            o.lift();
            overlays.remove(o);
            all.add(o);
        }
        return all;
    }

    /** Messages stand above this view, such as a bar with buttons at the bottom of a screen. Null for none. */
    public void messagesAbove(View bar) {
        low = bar;
    }

    @Override
    protected int getChildDrawingOrder(int count, int i) {
        int a = indexOfChild(layers), b = indexOfChild(messages);
        return !messageBehind || i != a && i != b ? i : a + b - i;
    }

    /**
     * Shows one short message, in place of the one before. Null takes it away. It stands at the bottom, or at the top while
     * an overlay is open, because its buttons are at the bottom.
     */
    void message(View v) {
        messages.removeAllViews();
        if (v == null) return;
        messageBehind = false;
        boolean high = front() != null;
        LayoutParams p = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, (high ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL);
        int bottom = dp(72);
        if (low != null && low.isShown()) {
            rect.set(0, 0, low.getWidth(), low.getHeight());
            offsetDescendantRectToMyCoords(low, rect);
            bottom = Math.max(bottom, getHeight() - getPaddingBottom() - rect.top + dp(12));
        }
        p.setMargins(dp(16), dp(16), dp(16), bottom);
        messages.addView(v, p);
        v.setTranslationY(dp(high ? -16 : 16));
        v.setAlpha(0);
        v.animate().translationY(0).alpha(1).setDuration(140).start();
    }

    // Focus.

    /** Tells that the focus went somewhere else. */
    public void onFocus(Runnable r) {
        onFocus = r;
    }

    /** Asked for what has the focus when nothing has it. Null or nothing that shows leaves it to the stage. */
    public void first(Supplier<View> s) {
        first = s;
    }

    /** What has the focus, or null. */
    public View focus() {
        return focus;
    }

    public boolean ringShows() {
        return ringOn;
    }

    /** Gives a view the focus. The ring shows once the user presses a button, and before that nothing scrolls for it. */
    public void focus(View v) {
        setFocus(v, null);
    }

    /** The same without telling, and with the ring or without it. */
    void take(View v, boolean ring) {
        boolean before = quiet;
        quiet = true;
        ringOn = ring;
        setFocus(v, null);
        glideStart = 0;
        quiet = before;
    }

    /** Where in there the focus is, for {@link #focusAt}. Null if it is somewhere else. */
    public int[] focusIn(ViewGroup in) {
        List<Integer> way = new ArrayList<>();
        for (View v = focus; v != in; ) {
            ViewParent p = v == null ? null : v.getParent();
            if (!(p instanceof ViewGroup)) return null;
            way.add(0, ((ViewGroup) p).indexOfChild(v));
            v = (ViewGroup) p;
        }
        return way.stream().mapToInt(i -> i).toArray();
    }

    /** Gives the focus to what stands in this place now, after the same views were built again, and scrolls there. */
    public void focusAt(ViewGroup in, int[] way) {
        focusAt(in, way, true);
    }

    /** The same, but show decides whether it scrolls there. */
    public void focusAt(ViewGroup in, int[] way, boolean show) {
        if (way == null) return;
        View v = in;
        for (int i : way) {
            if (!(v instanceof ViewGroup) || i >= ((ViewGroup) v).getChildCount()) return;
            v = ((ViewGroup) v).getChildAt(i);
        }
        if (firstIn(v) != v) return;
        setFocus(v, null);
        if (show) late = v;
    }

    /** The ring around what has the focus shows while the user works with the buttons. */
    public void showRing(boolean on) {
        if (ring(on)) tell();
    }

    /** The same without telling. True if it is another way now. */
    boolean ring(boolean on) {
        if (ringOn == on) return false;
        ringOn = on;
        if (on) along();
        if (on && usable(focus)) reveal(focus, false);
        glideStart = 0;
        invalidate();
        return true;
    }

    private void setFocus(View v, Press.Key way) {
        View old = focus;
        if (old != v && old instanceof PadView) ((PadView) old).leave();
        boolean had = old != null && old.isAttachedToWindow() && ringRect(old, from);
        focus = v;
        if (v != null) {
            if (v instanceof PadView && (v != old || way != null)) ((PadView) v).enter(way, had ? inside(from, v) : null);
            // Without the ring, a finger may have just come down. What moves now isn't what it hits, and a view that scrolls
            // takes the touch for itself.
            if (ringOn) reveal(v, false);
        }
        if (ringOn && had && v != null) glide(from);
        invalidate();
        tell();
    }

    /** The stage that a view is on, or null. */
    public static Stage of(View v) {
        for (Object at = v; at instanceof View; at = ((View) at).getParent()) if (at instanceof Stage) return (Stage) at;
        return null;
    }

    /** The same as {@link #ringMoves} for a view that doesn't know its stage. Before can be null. */
    public static void ringMoved(View v, Rect before) {
        Stage s = of(v);
        if (s != null) s.ringMoves(before, v);
    }

    /** A {@link PadView} calls this when the ring moves inside of it. */
    public void ringMoves(Rect before, View view) {
        if (focus != view) return;
        if (before != null && ringOn) {
            from.set(before);
            offsetDescendantRectToMyCoords(view, from);
            glide(from);
        }
        invalidate();
        tell();
    }

    private void glide(Rect start) {
        if (glideStart != 0 && SystemClock.uptimeMillis() - glideStart < GLIDE) glideFrom.set(drawn);
        else glideFrom.set(start);
        glideStart = SystemClock.uptimeMillis();
    }

    private Rect inside(Rect mine, View v) {
        Rect r = new Rect(mine);
        offsetRectIntoDescendantCoords(v, r);
        return r;
    }

    /** Scrolls so that the place of the ring can be seen. At once means without motion. */
    private void reveal(View v, boolean atOnce) {
        if (ringOn && v instanceof PadView) ((PadView) v).ringShows();
        if (!(v instanceof PadView) || !((PadView) v).ring(rect)) v.getDrawingRect(rect);
        rect.inset(0, -dp(14));
        v.requestRectangleOnScreen(rect, atOnce);
    }

    private boolean usable(View v) {
        return stays(v) && v.isEnabled();
    }

    /**
     * Whether what has the focus can still be seen. Views come and go without telling. A button that can't be used any more
     * keeps it, such as one in a tool bar after it has done its work, or the focus would jump to another part of the display.
     */
    private boolean stays(View v) {
        if (v == null || !v.isShown() || !v.isAttachedToWindow()) return false;
        for (ViewParent p = v.getParent(); p != null; p = p.getParent()) {
            if (p == root() || p == messages && front() == null) return true;
        }
        return false;
    }

    private ViewGroup root() {
        Overlay o = front();
        return o != null ? o.holder() : cover.getVisibility() == VISIBLE ? cover : column;
    }

    /** Puts the focus on the first thing there is if it got lost. */
    public void ensureFocus() {
        if (stays(focus)) return;
        Overlay o = front();
        View v = o != null ? o.start() : first == null || cover.getVisibility() == VISIBLE ? null : first.get();
        if (!usable(v)) v = begin();
        if (v != null || focus != null) setFocus(v, null);
    }

    /**
     * Where to start when nobody says it: with what wants to come first, or else in the middle and not with a line at the edge.
     * Never with the button in a message, or the next press would be an "Undo" that nobody has asked for. Only a move goes there.
     */
    private View begin() {
        View best = null;
        int most = -1;
        for (View v : candidates()) {
            if (within(v, messages)) continue;
            int rank = v instanceof PadView && ((PadView) v).comesFirst() ? 2 : within(v, body) ? 1 : 0;
            if (rank <= most) continue;
            most = rank;
            best = v;
        }
        return best;
    }

    /** Whether nothing on it can have the focus. */
    public boolean isEmpty() {
        ensureFocus();
        return focus == null && front() == null;
    }

    /** The first one in there that can have the focus, also before anything was laid out. Null if there is none. */
    public static View firstIn(View v) {
        if (v.getVisibility() != VISIBLE || !v.isEnabled()) return null;
        if (v instanceof PadView && ((PadView) v).takesFocus() || v.isClickable()) return v;
        View found = null;
        for (int i = 0; v instanceof ViewGroup && found == null && i < ((ViewGroup) v).getChildCount(); i++) found = firstIn(((ViewGroup) v).getChildAt(i));
        return found;
    }

    private List<View> candidates() {
        List<View> all = new ArrayList<>();
        collect(root(), all);
        if (front() == null) collect(messages, all);
        return all;
    }

    private void collect(View v, List<View> out) {
        if (v.getVisibility() != VISIBLE || v.getWidth() == 0 || v.getHeight() == 0 || !v.isEnabled()) return;
        if (v instanceof PadView && ((PadView) v).takesFocus()) {
            out.add(v);
            return;
        }
        if (v.isClickable() && v != root()) out.add(v);
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
    }

    /** The rectangle of the ring around the view, in the stage's coordinates. */
    private boolean ringRect(View v, Rect out) {
        if (!(v instanceof PadView) || !((PadView) v).ring(out)) v.getDrawingRect(out);
        for (ViewParent p = v.getParent(); p != this; p = p.getParent()) {
            if (p == null) return false;
        }
        offsetDescendantRectToMyCoords(v, out);
        return true;
    }

    private View next(Press.Key way) {
        Rect r = new Rect(), c = new Rect();
        // Then there is nothing but the button in a message.
        if (focus == null) return candidates().stream().findFirst().orElse(null);
        if (!ringRect(focus, r)) return null;
        View best = null;
        double least = Double.MAX_VALUE;
        for (View v : candidates()) {
            if (v == focus) continue;
            v.getDrawingRect(c);
            offsetDescendantRectToMyCoords(v, c);
            boolean beside = beside(focus, v);
            // What stands in another column is neither above nor below.
            if (beside && (way == Press.Key.UP || way == Press.Key.DOWN)) continue;
            double s = score(r, c, way, beside);
            if (s < least) {
                least = s;
                best = v;
            }
        }
        return best;
    }

    /** Whether the two are in different parts of a line, such as two columns. */
    private static boolean beside(View a, View b) {
        for (ViewParent p = a.getParent(); p != null; p = p.getParent()) {
            if (!within(b, p)) continue;
            return p instanceof LinearLayout && ((LinearLayout) p).getOrientation() == LinearLayout.HORIZONTAL;
        }
        return false;
    }

    private static boolean within(View v, ViewParent in) {
        for (ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == in) return true;
        return false;
    }

    /** What scrolls out of sight takes its part of the ring along. On the other sides, a ring that stands out stays whole. */
    private void clip(Canvas c) {
        focus.getDrawingRect(whole);
        offsetDescendantRectToMyCoords(focus, whole);
        for (ViewParent p = focus.getParent(); p != this; p = p.getParent()) {
            if (!scrolls(p)) continue;
            View v = (View) p;
            v.getDrawingRect(rect);
            offsetDescendantRectToMyCoords(v, rect);
            c.clipRect(whole.left < rect.left ? rect.left : 0, whole.top < rect.top ? rect.top : 0,
                    whole.right > rect.right ? rect.right : getWidth(), whole.bottom > rect.bottom ? rect.bottom : getHeight());
        }
    }

    /** How far it is from one rectangle to the other in this direction; endless if it lies elsewhere. */
    private static double score(Rect r, Rect c, Press.Key way, boolean beside) {
        boolean upright = way == Press.Key.UP || way == Press.Key.DOWN;
        boolean back = way == Press.Key.UP || way == Press.Key.LEFT;
        int near = upright ? r.top : r.left, far = upright ? r.bottom : r.right;
        int cNear = upright ? c.top : c.left, cFar = upright ? c.bottom : c.right;
        boolean there = back ? cNear < near && cFar < far && (cFar <= near || cNear + cFar < near + far)
                : cFar > far && cNear > near && (cNear >= far || cNear + cFar > near + far);
        if (!there) return Double.MAX_VALUE;
        int gap = Math.max(0, back ? near - cFar : cNear - far);
        int a = upright ? r.left : r.top, b = upright ? r.right : r.bottom;
        int ca = upright ? c.left : c.top, cb = upright ? c.right : c.bottom;
        int aside = Math.max(0, Math.max(ca - b, a - cb));
        // Sideways only to what is beside it, or a press at the end of a row would jump to another corner.
        if (!upright && !beside && aside > (b - a) / 2) return Double.MAX_VALUE;
        return gap + aside * 2.5 + Math.abs((ca + cb) - (a + b)) * 0.06;
    }

    // The controller.

    /**
     * Gives the press to what has the focus, then to the views around it. What they leave moves the focus, presses the
     * view or closes the overlay in front. False if nothing here used it.
     */
    public boolean press(Press p) {
        if (grip != null) {
            if (p.is(Press.Key.B)) letGo();
            return true;
        }
        boolean hidden = !ringOn;
        ensureFocus();
        showRing(true);
        // Nobody can know where the focus is after a touch, so the first press only shows it.
        if (hidden && !p.second && (p.key.isWay() || p.key == Press.Key.A)) return true;
        Overlay o = front();
        if (o != null && o.press(p)) return true;
        if (p.is(Press.Key.A) && focus != null && !inSight()) {
            reveal(focus, false);
            return true;
        }
        for (View v = focus; v != null && v != this; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v instanceof PadView && ((PadView) v).press(p)) return true;
        }
        if (p.second) return false;
        if (p.key.isWay()) return move(p);
        if (p.key == Press.Key.A && focus != null) {
            click(focus);
            return true;
        }
        if (p.key == Press.Key.B && o != null) {
            o.cancel();
            return true;
        }
        return false;
    }

    private boolean move(Press p) {
        View next = next(p.key);
        if (p.key == Press.Key.UP || p.key == Press.Key.DOWN) {
            // A long text between two buttons gets read before the focus jumps over it.
            int step = (p.key == Press.Key.UP ? -1 : 1) * dp(120);
            View s = scroller(focus, step);
            if (s != null && (next == null || !near(next))) {
                s.scrollBy(0, step);
                return true;
            }
        }
        if (next == null) return false;
        setFocus(next, p.key);
        return true;
    }

    private boolean near(View v) {
        Rect r = new Rect();
        return v.getGlobalVisibleRect(r) && r.height() >= Math.min(v.getHeight(), dp(24));
    }

    private static View scroller(View v, int dy) {
        for (ViewParent p = v == null ? null : v.getParent(); p instanceof View; p = p.getParent()) {
            if (((View) p).canScrollVertically(dy)) return (View) p;
        }
        return null;
    }

    private static void click(View v) {
        if (!v.isEnabled()) return;
        v.setPressed(true);
        v.postDelayed(() -> v.setPressed(false), 90);
        v.performClick();
    }

    /** The right stick. */
    public void stick(float dx, float dy) {
        ensureFocus();
        for (View v = focus; v != null && v != this; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v instanceof PadView && ((PadView) v).scroll(dx, dy)) return;
            boolean down = dy != 0 && v.canScrollVertically(dy > 0 ? 1 : -1);
            if (!down && (dx == 0 || !v.canScrollHorizontally(dx > 0 ? 1 : -1))) continue;
            v.scrollBy(down ? 0 : Math.round(dx), down ? Math.round(dy) : 0);
            along();
            return;
        }
    }

    /** What the A button does now, in words, or null. */
    public String hint() {
        if (!usable(focus) || !inSight()) return null;
        String h = focus instanceof PadView ? ((PadView) focus).hint() : null;
        if (h == null && focus instanceof Drawn) h = ((Drawn) focus).does();
        if (h != null) return h;
        CharSequence d = focus.getContentDescription();
        return d == null ? null : d.toString();
    }

    @Override
    public boolean dispatchKeyEventPreIme(KeyEvent e) {
        return Stages.pad().key(e, true) || super.dispatchKeyEventPreIme(e);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        // A letter on a keyboard goes into the field that has the ring.
        if (focus instanceof Field && usable(focus)) ((Field) focus).letter(e);
        if (Stages.pad().key(e, false)) return true;
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        return Stages.pad().motion(e) || super.dispatchGenericMotionEvent(e);
    }

    /** From now on until the finger is up, its touches go there and to no view. */
    public void grab(Grip g) {
        letGo();
        grip = g;
        handedOver = false;
    }

    /** Whether a finger holds something, see {@link #grab}. Until it is up, the B button ends that, and all others do nothing. */
    public boolean isHeld() {
        return grip != null;
    }

    private void letGo() {
        Grip g = grip;
        grip = null;
        if (speed != null) speed.recycle();
        speed = null;
        if (g != null) g.cancel();
    }

    private void toGrip(MotionEvent e) {
        if (!handedOver) {
            handedOver = true;
            speed = VelocityTracker.obtain();
            MotionEvent end = MotionEvent.obtain(e);
            end.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(end);
            end.recycle();
        }
        speed.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                grip.move(e.getX(), e.getY());
                break;
            case MotionEvent.ACTION_UP:
                speed.computeCurrentVelocity(1000);
                float x = speed.getXVelocity(), y = speed.getYVelocity();
                Grip g = grip;
                grip = null;
                letGo();
                g.drop(e.getX(), e.getY(), x, y);
                break;
            case MotionEvent.ACTION_CANCEL:
                letGo();
                break;
            default:
                // More fingers change nothing.
                break;
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (grip != null) {
            toGrip(e);
            return true;
        }
        if (e.getActionMasked() != MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e);
        // The focus that this display had before says nothing about what was touched. So everyone hears of the touch only
        // when the focus is there and the views know of it too.
        boolean news = Stages.touch(this);
        View at = at((int) e.getX(), (int) e.getY());
        if (at != null && at != focus) {
            take(at, false);
            news = true;
        }
        boolean used = super.dispatchTouchEvent(e);
        if (news) tell();
        return used;
    }

    private View at(int x, int y) {
        View best = null;
        Rect r = new Rect();
        for (View v : candidates()) {
            v.getDrawingRect(r);
            offsetDescendantRectToMyCoords(v, r);
            if (r.contains(x, y) && !covered(v, x, y)) best = v;
        }
        return best;
    }

    /** Whether the view has scrolled out of sight there, so that the finger is on something else. */
    private boolean covered(View v, int x, int y) {
        Rect box = new Rect();
        for (ViewParent p = v.getParent(); p != this; p = p.getParent()) {
            if (!scrolls(p)) continue;
            ((View) p).getDrawingRect(box);
            offsetDescendantRectToMyCoords((View) p, box);
            if (!box.contains(x, y) || p instanceof Belt && ((Belt) p).arrowAt(x - box.left) != 0) return true;
        }
        return false;
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        ringDrawn = false;
        super.dispatchDraw(c);
        if (!ringDrawn) ring(c);
    }

    @Override
    protected boolean drawChild(Canvas c, View child, long time) {
        // A message lies over the ring as well, unless the ring is in it.
        if (child == messages && !messageBehind && focus != null && !within(focus, messages)) ring(c);
        return super.drawChild(c, child, time);
    }

    private void ring(Canvas c) {
        ringDrawn = true;
        if (!ringOn || !stays(focus) || !ringRect(focus, rect)) return;
        drawnAt.set(rect);
        // A list keeps the focus while its rows are on the way, but there is nothing to show it on.
        if (focus instanceof PadView && !((PadView) focus).takesFocus()) return;
        ring.set(rect);
        float in = dp(2.5) / 2f + dp(1);
        ring.inset(in, in);
        float t = glideStart == 0 ? 1 : (SystemClock.uptimeMillis() - glideStart) / (float) GLIDE;
        if (t < 1) {
            float k = ease.getInterpolation(t);
            drawn.set(mix(glideFrom.left, ring.left, k), mix(glideFrom.top, ring.top, k), mix(glideFrom.right, ring.right, k), mix(glideFrom.bottom, ring.bottom, k));
            postInvalidateOnAnimation();
        } else {
            drawn.set(ring);
        }
        float radius = radius(focus);
        c.save();
        if (t >= 1) clip(c);
        c.drawRoundRect(drawn, radius, radius, edgePaint);
        c.drawRoundRect(drawn, radius, radius, ringPaint);
        c.restore();
    }

    private static float mix(float a, float b, float k) {
        return a + (b - a) * k;
    }

    private float radius(View v) {
        if (!(v instanceof PadView) && v.getOutlineProvider() != null) {
            outline.setEmpty();
            v.getOutlineProvider().getOutline(v, outline);
            float r = outline.getRadius();
            if (r > 0) return Math.max(dp(4), r - dp(1));
        }
        return dp(9);
    }
}
