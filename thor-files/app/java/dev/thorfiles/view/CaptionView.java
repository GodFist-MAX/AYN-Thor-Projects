package dev.thorfiles.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.view.View;

import dev.thorfiles.ui.Colors;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The subtitles over a film. Each has a dark plate, so that it can be read over any picture. */
final class CaptionView extends View {
    /** The plate over a white picture is as dark as {@link #WORST}, over any other one it is darker. */
    static final int PLATE = 0xCC000000, WORST = Colors.over(PLATE, 0xFFFFFFFF);

    private final Paint plate = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final List<StaticLayout> layouts = new ArrayList<>();
    private List<Subtitles.Cue> cues = Collections.emptyList();
    private float scale = 1;

    CaptionView(Context c) {
        super(c);
        plate.setColor(PLATE);
        text.setColor(0xFFFFFFFF);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void show(List<Subtitles.Cue> now) {
        if (now.equals(cues)) return;
        cues = now;
        lay();
    }

    /** 1 is the usual size. */
    void setScale(float s) {
        scale = s;
        lay();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        lay();
    }

    private void lay() {
        layouts.clear();
        invalidate();
        if (getWidth() == 0 || cues.isEmpty()) return;
        // As large as on a television, and never too small for the hand that holds the device.
        float size = Math.max(getHeight() * 0.052f, 15 * getResources().getDisplayMetrics().scaledDensity) * scale;
        text.setTextSize(size);
        int room = (int) Math.max(1, getWidth() * 0.9f - size);
        for (Subtitles.Cue c : cues) {
            SpannableString s = new SpannableString(c.text);
            for (int i = 0; i + 3 < c.styles.length; i += 4) {
                int from = Math.max(0, c.styles[i]), to = Math.min(c.text.length(), c.styles[i + 1]), look = c.styles[i + 2], color = c.styles[i + 3];
                if (from >= to) continue;
                int face = ((look & Subtitles.BOLD) != 0 ? Typeface.BOLD : 0) | ((look & Subtitles.ITALIC) != 0 ? Typeface.ITALIC : 0);
                if (face != 0) s.setSpan(new StyleSpan(face), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if ((look & Subtitles.UNDERLINE) != 0) s.setSpan(new UnderlineSpan(), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (color != 0) s.setSpan(new ForegroundColorSpan(Colors.readable(color, Colors.TEXT, WORST, 0xFF000000)), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            int wide = (int) Math.ceil(Math.min(room, Layout.getDesiredWidth(s, text)));
            layouts.add(StaticLayout.Builder.obtain(s, 0, s.length(), text, Math.max(1, wide)).setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).setLineSpacing(0, 1.05f).build());
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float size = text.getTextSize(), side = size * 0.45f, high = size * 0.16f, gap = size * 0.2f, edge = getHeight() * 0.035f;
        float top = edge, bottom = getHeight() - edge;
        for (int i = 0; i < layouts.size(); i++) {
            StaticLayout l = layouts.get(i);
            float w = 0;
            for (int k = 0; k < l.getLineCount(); k++) w = Math.max(w, l.getLineWidth(k));
            float h = l.getHeight() + 2 * high, y;
            if (cues.get(i).top) {
                y = top;
                top += h + gap;
            } else {
                y = bottom - h;
                bottom -= h + gap;
            }
            float x = (getWidth() - w) / 2;
            canvas.drawRoundRect(x - side, y, x + w + side, y + h, size * 0.25f, size * 0.25f, plate);
            canvas.save();
            canvas.translate((getWidth() - l.getWidth()) / 2f, y + high);
            l.draw(canvas);
            canvas.restore();
        }
    }
}
