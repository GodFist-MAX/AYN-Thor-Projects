package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/** The glass display at the top of the deck. It shows the app's name, or what just happened. */
final class HeaderLine extends View {
    private static final String NAME = "THOR LIVE WALLPAPERS";
    private static final float MAX_PITCH = 6.4f;
    private static final float MIN_PITCH = 4.6f;

    private final Brush brush;
    private final RectF glass = new RectF();
    private final TextPaint type = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private float u = 1f;
    private String text = NAME;
    private Deck.Tone tone = Deck.Tone.QUIET;
    private long elapsedNs;
    private long sinceNs;

    HeaderLine(Context context, Brush brush) {
        super(context);
        this.brush = brush;
        setFocusable(false);
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    void setUnit(float unit) {
        u = unit;
    }

    void show(String notice, Deck.Tone tone) {
        String next = notice.isEmpty() ? NAME : notice;
        this.tone = tone;
        if (!next.equals(text)) {
            text = next;
            sinceNs = elapsedNs;
        }
        setContentDescription(text);
        invalidate();
    }

    boolean moves() {
        if (tone == Deck.Tone.PROBLEM) return false;
        return tone == Deck.Tone.BUSY || Brush.arriving(elapsedNs - sinceNs) || brush.runsOver(text, room(), pitch());
    }

    void tick(long elapsedNs) {
        boolean moved = moves();
        this.elapsedNs = elapsedNs;
        if (moved) invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        glass.set(0, 0, getWidth(), getHeight());
        float r = 20f * u;
        brush.glass(canvas, glass, r, u);
        brush.outline(canvas, glass, r, 2f * u, tone == Deck.Tone.PROBLEM ? Oel.AMBER : Oel.EDGE);
        float cy = glass.centerY();
        if (tone == Deck.Tone.PROBLEM) {
            brush.icon(canvas, Icon.WARNING, 44f * u, cy, 48f * u, Oel.AMBER);
            drawSentence(canvas, cy);
            return;
        }
        if (tone == Deck.Tone.DONE) brush.icon(canvas, Icon.CHECK, 44f * u, cy, 48f * u, Oel.CYAN);
        if (tone == Deck.Tone.BUSY) drawBusy(canvas, cy);
        brush.display(canvas, text, left(), cy, room(), pitch(), Oel.CYAN, elapsedNs - sinceNs);
    }

    /** Problems are whole sentences, so they use a plain font on up to two lines instead of dots. */
    private void drawSentence(Canvas canvas, float cy) {
        type.setTypeface(Brush.PLAIN);
        type.setTextSize(31f * u);
        type.setColor(Oel.INK);
        StaticLayout lines = StaticLayout.Builder.obtain(text, 0, text.length(), type, Math.max(1, Math.round(room())))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false).build();
        canvas.save();
        canvas.translate(left(), cy - lines.getHeight() / 2f);
        lines.draw(canvas);
        canvas.restore();
    }

    /** Three dots that light up one after another. */
    private void drawBusy(Canvas canvas, float cy) {
        int step = (int) (elapsedNs / 250_000_000L % 4);
        for (int i = 0; i < 3; i++) {
            float x = (24f + i * 20f) * u;
            glassDot(canvas, x, cy, i < step ? Oel.CYAN : Oel.EDGE);
        }
    }

    private void glassDot(Canvas canvas, float cx, float cy, int color) {
        glass.set(cx - 7f * u, cy - 7f * u, cx + 7f * u, cy + 7f * u);
        brush.fill(canvas, glass, 7f * u, color);
    }

    private float pitch() {
        return brush.pitch(text, room(), MIN_PITCH * u, MAX_PITCH * u);
    }

    private float left() {
        return (tone == Deck.Tone.QUIET ? 28f : 84f) * u;
    }

    private float room() {
        return getWidth() - left() - 24f * u;
    }
}
