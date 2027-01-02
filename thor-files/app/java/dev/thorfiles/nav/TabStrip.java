package dev.thorfiles.nav;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

import java.util.ArrayList;
import java.util.List;

/** The tabs of a pane. With only one of them it isn't there, and the files have its room. */
final class TabStrip extends Drawn implements PadView {
    interface Taps {
        void front(int i);

        void close(int i);

        void menu(int i);

        void add();
    }

    private final Taps taps;
    private final List<Words> names = new ArrayList<>();
    private int front, chosen, scroll;
    private boolean active;
    private float downX, lastX;
    private int down = -1;
    private boolean onClose, moving;
    private final Runnable hold = this::held;

    TabStrip(Kit k, Taps taps) {
        super(k, 9);
        this.taps = taps;
        setBackgroundColor(look.ground);
        setContentDescription("Tabs");
    }

    void set(List<String> now, int at) {
        while (names.size() > now.size()) names.remove(names.size() - 1);
        while (names.size() < now.size()) names.add(new Words(Type.LABEL.paint(k.context, 0), 1, true));
        for (int i = 0; i < now.size(); i++) if (!now.get(i).contentEquals(names.get(i).text())) names.get(i).set(now.get(i));
        boolean other = front != at;
        front = at;
        chosen = other ? at : Math.min(chosen, names.size());
        if (other) show(at);
        invalidate();
    }

    void active(boolean b) {
        if (active == b) return;
        active = b;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), (int) Math.max(k.dp(38), Type.LABEL.size(k.context) * 2.2f));
    }

    private int plus() {
        return k.dp(46);
    }

    private int each() {
        float letter = Type.LABEL.size(k.context);
        int rest = k.dp(44), least = rest + Math.round(letter * 5), most = rest + Math.round(letter * 10.5f);
        return Math.max(least, Math.min(most, (getWidth() - plus()) / Math.max(1, names.size())));
    }

    private int most() {
        return Math.max(0, each() * names.size() + plus() - getWidth());
    }

    /** Scrolls so far that the tab, or the plus after the last one, can be seen. */
    private void show(int i) {
        if (getWidth() == 0) return;
        int l = i * each(), r = l + (i == names.size() ? plus() : each());
        scroll = Math.max(0, Math.min(most(), Math.max(r - getWidth(), Math.min(l, scroll))));
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        show(front);
    }

    @Override
    protected void onDraw(Canvas c) {
        int each = each(), h = getHeight();
        float mid = h / 2f + k.dp(1), x = -scroll, size = k.dp(15);
        for (int i = 0; i < names.size(); i++, x += each) {
            if (x + each < 0 || x > getWidth()) continue;
            boolean is = i == front;
            if (is) {
                box(c, x + k.dp(2), k.dp(3), x + each - k.dp(2), h + k.dp(12), k.dp(9), look.bar);
                if (active) box(c, x + k.dp(12), k.dp(3), x + each - k.dp(12), k.dp(6), k.dp(1.5), k.accent);
            } else if (i == down && !onClose) {
                box(c, x + k.dp(3), k.dp(4), x + each - k.dp(3), h - k.dp(3), k.dp(8), look.press);
            } else if (i + 1 != front && i + 1 < names.size()) {
                box(c, x + each - k.dp(0.5), h / 4f, x + each + k.dp(0.5), h * 3 / 4f, 0, look.line);
            }
            Words w = names.get(i);
            w.fit(each - k.dp(44));
            w.draw(c, x + k.dp(13), mid - w.height() / 2, is ? look.text : look.dim);
            float cx = x + each - k.dp(19);
            if (i == down && onClose) dot(c, cx, mid, k.dp(12), look.press);
            Icons.CLOSE.draw(c, cx - size / 2, mid - size / 2, size, is ? look.text : look.dim);
        }
        if (down == names.size()) box(c, x + k.dp(4), k.dp(4), x + plus() - k.dp(4), h - k.dp(3), k.dp(8), look.press);
        float s = k.dp(19);
        Icons.PLUS.draw(c, x + (plus() - s) / 2, mid - s / 2, s, look.text);
    }

    private int at(float x) {
        int i = (int) ((x + scroll) / each());
        return i < 0 || i > names.size() || i == names.size() && x + scroll > names.size() * each() + plus() ? -1 : i;
    }

    private void held() {
        int i = down;
        end();
        if (i < 0 || i >= names.size()) return;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        taps.menu(i);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = at(x);
                onClose = down >= 0 && down < names.size() && x + scroll > (down + 1) * each() - k.dp(36);
                downX = lastX = x;
                moving = false;
                postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!moving && Math.abs(x - downX) > ViewConfiguration.get(k.context).getScaledTouchSlop()) {
                    moving = true;
                    removeCallbacks(hold);
                    down = -1;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (moving) {
                    scroll = Math.max(0, Math.min(most(), scroll + Math.round(lastX - x)));
                    invalidate();
                }
                lastX = x;
                return true;
            case MotionEvent.ACTION_UP:
                int i = moving ? -1 : down;
                boolean close = onClose;
                end();
                if (i >= 0) run(i, close);
                return true;
            default:
                end();
                return true;
        }
    }

    private void end() {
        removeCallbacks(hold);
        down = -1;
        onClose = false;
        invalidate();
    }

    private void run(int i, boolean close) {
        if (i == names.size()) taps.add();
        else if (close) taps.close(i);
        else taps.front(i);
    }

    // The controller.

    @Override
    public void enter(Press.Key way, Rect from) {
        chosen = way == Press.Key.RIGHT ? 0 : front;
    }

    @Override
    public void ringShows() {
        show(chosen);
    }

    @Override
    public boolean ring(Rect out) {
        int each = each(), x = chosen * each - scroll;
        out.set(x + k.dp(1), k.dp(2), x + (chosen == names.size() ? plus() : each) - k.dp(1), getHeight());
        return true;
    }

    @Override
    public String hint() {
        return chosen == names.size() ? "New tab" : "Show this tab";
    }

    @Override
    public boolean press(Press p) {
        if (p.is(Press.Key.LEFT) || p.is(Press.Key.RIGHT)) {
            int to = chosen + (p.key == Press.Key.LEFT ? -1 : 1);
            if (to < 0 || to > names.size()) return p.again;
            Rect before = new Rect();
            ring(before);
            chosen = to;
            show(to);
            Stage.ringMoved(this, before);
            return true;
        }
        if (p.again) return false;
        if (p.is(Press.Key.A)) run(chosen, false);
        else if (p.is(Press.Key.X) && chosen < names.size()) taps.close(chosen);
        else if (p.is(Press.Key.Y) && chosen < names.size()) taps.menu(chosen);
        else return false;
        return true;
    }
}
