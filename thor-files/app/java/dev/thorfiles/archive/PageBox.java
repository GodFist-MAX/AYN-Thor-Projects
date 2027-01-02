package dev.thorfiles.archive;

import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.EditText;
import android.widget.TextView;

import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Type;

/**
 * Title, content and buttons of a page, one below the other. The content always keeps enough room: a high title scrolls
 * along with it, and while somebody types, the keyboard takes the place of the title and the buttons.
 */
public final class PageBox extends ViewGroup {
    private static final int FREE = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
    /** In dp: no display leaves a page so little height, only a keyboard does. */
    private static final int LOW = 280;
    /** So many times the size of its letters a page has to be wide for two columns. */
    private static final int WIDE = 48;
    private static final int LONGEST = 60;

    private final int low;
    /** Null if it scrolls along. */
    private final View head;
    private final View body, end;

    /** @param sum stands beside the buttons, or above them where they leave it too little room. Null for none */
    public PageBox(Kit k, View head, View content, TextView sum, View... buttons) {
        super(k.context);
        low = k.dp(LOW);
        DisplayMetrics d = k.context.getResources().getDisplayMetrics();
        k.pad(head, 16, 10).measure(exactly(d.widthPixels), FREE);
        k.pad(content, 16, 4);
        boolean along = head.getMeasuredHeight() * 5 > d.heightPixels;
        this.head = along ? null : head;
        body = k.scroll(along ? k.column(head, content) : content);
        end = k.pad(new End(k, body, sum, k.flow(buttons)), 16, 8);
        end.setBackgroundColor(k.look.bar);
        if (!along) addView(head);
        addView(body);
        addView(end);
    }

    /** Whether two columns have room for letters of the size that is chosen. */
    public static boolean wide(Kit k) {
        return k.context.getResources().getDisplayMetrics().widthPixels >= WIDE * Type.BODY.size(k.context);
    }

    /** A name for the title of a question, which has no room for a long one. What is left out is in its middle. */
    public static String brief(String name) {
        if (name.length() <= LONGEST) return name;
        int front = LONGEST / 2, back = name.length() - LONGEST / 2;
        if (Character.isHighSurrogate(name.charAt(front - 1))) front--;
        if (Character.isLowSurrogate(name.charAt(back))) back++;
        return name.substring(0, front) + "…" + name.substring(back);
    }

    private static int exactly(int size) {
        return MeasureSpec.makeMeasureSpec(Math.max(0, size), MeasureSpec.EXACTLY);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w), height = MeasureSpec.getSize(h);
        int bars = height < low && findFocus() instanceof EditText ? exactly(0) : FREE;
        if (head != null) head.measure(exactly(width), bars);
        end.measure(exactly(width), bars);
        body.measure(exactly(width), exactly(height - end.getMeasuredHeight() - (head == null ? 0 : head.getMeasuredHeight())));
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int y = head == null ? 0 : put(head, 0, 0);
        put(end, 0, put(body, 0, y));
    }

    /** Returns where it ends. */
    private static int put(View v, int x, int y) {
        v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
        return v.getBottom();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        post(this::showTyped);
    }

    /** What somebody types in stays in sight, with its name and with what is wrong with it. */
    private void showTyped() {
        for (View v = findFocus(); v != null && v != this; v = (View) v.getParent()) {
            if (v instanceof Field) v.requestRectangleOnScreen(new Rect(0, 0, v.getWidth(), v.getHeight()), false);
        }
    }

    /**
     * The buttons. While one of them has the focus, the D-pad and the right stick move the page above them, or nobody could
     * read a page to its end that has nothing in it to choose.
     */
    private static final class End extends ViewGroup implements PadView {
        private final int gap, least, step;
        private final View page;
        private final TextView text;
        private final Flow buttons;
        private boolean above;

        End(Kit k, View page, TextView text, Flow buttons) {
            super(k.context);
            gap = k.dp(10);
            least = k.dp(60);
            step = k.dp(120);
            this.page = page;
            this.text = text;
            this.buttons = buttons;
            if (text != null) addView(text);
            addView(buttons);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int inner = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight();
            buttons.measure(MeasureSpec.makeMeasureSpec(Math.max(0, inner), MeasureSpec.AT_MOST), FREE);
            int high = buttons.getMeasuredHeight();
            above = false;
            if (text != null && text.length() > 0) {
                text.measure(exactly(inner), FREE);
                int both = text.getMeasuredHeight() + gap + high, beside = inner - buttons.getMeasuredWidth() - gap;
                above = beside < least;
                if (!above) {
                    text.measure(exactly(beside), FREE);
                    above = text.getMeasuredHeight() > both;
                    if (above) text.measure(exactly(inner), FREE);
                }
                high = above ? both : Math.max(high, text.getMeasuredHeight());
            }
            setMeasuredDimension(MeasureSpec.getSize(w), resolveSize(high + getPaddingTop() + getPaddingBottom(), h));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int top = getPaddingTop(), inner = b - t - top - getPaddingBottom(), high = buttons.getMeasuredHeight();
            put(buttons, r - l - getPaddingRight() - buttons.getMeasuredWidth(), top + (above ? inner - high : (inner - high) / 2));
            if (text != null) put(text, getPaddingLeft(), top + (above ? 0 : (inner - text.getMeasuredHeight()) / 2));
        }

        @Override
        public boolean takesFocus() {
            return false;
        }

        @Override
        public boolean press(Press p) {
            int way = p.is(Press.Key.UP) ? -1 : p.is(Press.Key.DOWN) ? 1 : 0;
            return way != 0 && !another(way) && !(way < 0 && offers(page)) && scroll(0, way * step);
        }

        @Override
        public boolean scroll(float dx, float dy) {
            if (dy == 0 || !page.canScrollVertically(dy > 0 ? 1 : -1)) return false;
            page.scrollBy(0, Math.round(dy));
            return true;
        }

        /** Whether a button stands above or below the one that has the focus. */
        private boolean another(int way) {
            View on = null;
            for (ViewParent p = getParent(); p != null && on == null; p = p.getParent()) if (p instanceof Stage) on = ((Stage) p).focus();
            for (int i = 0; on != null && i < buttons.getChildCount(); i++) {
                View v = buttons.getChildAt(i);
                if (v.isShown() && v.isEnabled() && (way < 0 ? v.getBottom() <= on.getTop() : v.getTop() >= on.getBottom())) return true;
            }
            return false;
        }

        /** Whether something in there can have the focus and is in sight. */
        private static boolean offers(View v) {
            if (v.getVisibility() != VISIBLE || !v.isEnabled()) return false;
            if (v instanceof PadView && ((PadView) v).takesFocus() || v.isClickable()) return v.getGlobalVisibleRect(new Rect());
            boolean any = false;
            for (int i = 0; v instanceof ViewGroup && !any && i < ((ViewGroup) v).getChildCount(); i++) any = offers(((ViewGroup) v).getChildAt(i));
            return any;
        }
    }
}
