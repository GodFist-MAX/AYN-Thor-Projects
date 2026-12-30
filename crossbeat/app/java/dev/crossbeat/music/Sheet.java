package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import dev.crossbeat.core.Track;

/** Choices, a question, or a form over the deck. The highlight stays inside until it closes. */
final class Sheet extends FrameLayout {
    private static final int WIDTH = 800;

    private final Host host;
    private final LinearLayout list, head;
    private final Panel panel;
    private Nav.Item first;
    private Runnable closed;

    private static final class Panel extends FrameLayout {
        Panel(Context ctx) {
            super(ctx);
            setWillNotDraw(false);
            // Touches on it don't close the sheet.
            setClickable(true);
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(WIDTH, MeasureSpec.getSize(w)), MeasureSpec.EXACTLY), h);
        }

        @Override
        protected void onDraw(Canvas c) {
            Tone t = Ui.tone();
            Ui.round(c, 0, 0, getWidth(), getHeight(), 36, t.panel);
            Ui.outline(c, 0, 0, getWidth(), getHeight(), 36, 2, t.outline);
        }
    }

    Sheet(Host host, String title, String sub) {
        super(host.screen());
        this.host = host;
        Context ctx = getContext();
        setBackgroundColor(0xB3000000);
        setOnClickListener(v -> close());
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        list = Ui.column(ctx);
        list.setPadding(32, 34, 32, 30);
        LinearLayout names = Ui.column(ctx);
        names.addView(Ui.text(ctx, title, Type.BOLD, 38, Tone.TEXT));
        if (sub != null && !sub.isEmpty()) {
            names.addView(Ui.body(ctx, sub, 28, Tone.SOFT), Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 8, 0, 0));
        }
        head = Ui.row(ctx);
        head.addView(names, Ui.stretch(LayoutParams.WRAP_CONTENT));
        list.addView(head, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 26, 0, 26, 0));
        space(16);
        panel = new Panel(ctx);
        panel.addView(new Pane(ctx, list), new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    Sheet space(int h) {
        list.addView(new View(getContext()), new LinearLayout.LayoutParams(1, h));
        return this;
    }

    /** The song's cover beside the title. */
    Sheet cover(Track t) {
        ImageView v = new ImageView(getContext());
        v.setImageBitmap(App.get.art.small(t, v::setImageBitmap));
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable edge = new GradientDrawable();
        edge.setCornerRadius(18);
        edge.setStroke(2, Tone.EDGE);
        v.setForeground(edge);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 18);
            }
        });
        v.setClipToOutline(true);
        head.addView(v, 0, Ui.line(120, 120, 0, 0, 26, 0));
        return this;
    }

    /** Closes the sheet and does it. */
    Sheet choice(int icon, String label, String sub, Runnable r) {
        return line(new Line(getContext(), Line.PLAIN, icon, label, sub, () -> {
            close();
            r.run();
        }));
    }

    Sheet line(Line l) {
        return add(l, l);
    }

    Sheet add(View v, Nav.Item item) {
        list.addView(v, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        if (first == null) first = item;
        return this;
    }

    /** Two buttons side by side: the way out, and what the sheet asks about. The way out has the highlight. */
    Sheet question(String no, String yes, Runnable r) {
        return buttons(no, yes, () -> {
            close();
            r.run();
        }, true);
    }

    Sheet buttons(String no, String yes, Runnable r, boolean startOnNo) {
        LinearLayout row = Ui.row(getContext());
        Btn a = new Btn(getContext(), Btn.CARD, 0, no, this::close).text(31), b = new Btn(getContext(), Btn.FILLED, 0, yes, r).text(31);
        row.addView(a, Ui.stretch(88));
        LinearLayout.LayoutParams p = Ui.stretch(88);
        p.leftMargin = 20;
        row.addView(b, p);
        list.addView(row, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 20, 0, 0));
        if (first == null) first = startOnNo ? a : b;
        return this;
    }

    Sheet start(Nav.Item item) {
        first = item;
        return this;
    }

    Sheet closed(Runnable r) {
        closed = r;
        return this;
    }

    Sheet open() {
        ViewGroup layer = host.layer();
        LayoutParams p = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        p.setMargins(30, 40, 30, 40);
        addView(panel, p);
        layer.addView(this, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        layer.setVisibility(VISIBLE);
        setAlpha(0);
        animate().alpha(1).setDuration(120).start();
        host.nav().push(this, first);
        // The highlight's place is only known once the sheet has its size.
        post(() -> {
            if (isAttachedToWindow() && first != null && host.nav().current() == first) host.nav().focus(first);
        });
        return this;
    }

    void close() {
        if (getParent() == null) return;
        Field typing = Field.typing();
        if (typing != null) typing.stop();
        host.nav().pop(this);
        ViewGroup layer = host.layer();
        layer.removeView(this);
        if (layer.getChildCount() == 0) layer.setVisibility(GONE);
        if (closed != null) closed.run();
    }

    /** Closes the sheet on top. False when none is open. */
    static boolean back(Host host) {
        ViewGroup layer = host.layer();
        int n = layer.getChildCount();
        if (n == 0) return false;
        ((Sheet) layer.getChildAt(n - 1)).close();
        return true;
    }

    static boolean openOver(Host host) {
        return host.layer().getChildCount() > 0;
    }
}
