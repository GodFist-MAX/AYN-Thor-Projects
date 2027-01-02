package dev.thorfiles.ui;

import android.view.View;
import android.view.ViewGroup;

/**
 * Title, content and buttons of a question, one below the other. When a keyboard leaves too little room for that, the
 * buttons stand beside the title, so that a field and what is wrong with it can still be seen.
 */
final class AskBox extends ViewGroup {
    private static final int LOW = 260;

    private final Kit k;
    private final View head, body, buttons;
    private boolean low;

    /** The body can be null. */
    AskBox(Kit k, View head, View body, View buttons) {
        super(k.context);
        this.k = k;
        this.head = head;
        this.body = body;
        this.buttons = buttons;
        addView(head);
        if (body != null) addView(body);
        addView(buttons);
    }

    private int ends() {
        return k.dp(low ? 10 : 18);
    }

    private static int exactly(int size) {
        return MeasureSpec.makeMeasureSpec(Math.max(0, size), MeasureSpec.EXACTLY);
    }

    private static int atMost(int size) {
        return MeasureSpec.makeMeasureSpec(Math.max(0, size), MeasureSpec.AT_MOST);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w), inner = width - k.dp(20) * 2;
        int most = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE / 2 : MeasureSpec.getSize(h);
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        buttons.measure(atMost(inner), free);
        low = body != null && most < k.dp(LOW) && buttons.getMeasuredWidth() < inner * 0.65;
        head.measure(exactly(low ? inner - buttons.getMeasuredWidth() - k.dp(10) : inner), free);
        int high = ends() * 2 + (low ? Math.max(head.getMeasuredHeight(), buttons.getMeasuredHeight())
                : head.getMeasuredHeight() + k.dp(18) + buttons.getMeasuredHeight());
        if (body != null) {
            body.measure(exactly(inner), atMost(most - high));
            high += body.getMeasuredHeight();
        }
        setMeasuredDimension(width, resolveSize(high, h));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int x = k.dp(20), right = r - l - x, y = ends();
        int line = low ? Math.max(head.getMeasuredHeight(), buttons.getMeasuredHeight()) : head.getMeasuredHeight();
        put(head, x, y + (line - head.getMeasuredHeight()) / 2);
        if (low) put(buttons, right - buttons.getMeasuredWidth(), y + (line - buttons.getMeasuredHeight()) / 2);
        y += line;
        if (body != null) {
            put(body, x, y);
            y += body.getMeasuredHeight();
        }
        if (!low) put(buttons, right - buttons.getMeasuredWidth(), y + k.dp(18));
        Field.revealTyped(this);
    }

    private static void put(View v, int x, int y) {
        v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
    }
}
