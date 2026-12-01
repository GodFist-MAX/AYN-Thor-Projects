package dev.crosswave.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** The player's subtitles, laid over the picture at its exact size. PlayerActivity calls at() with the playback position. */
final class SubtitleView extends View {
    private final SubtitleRenderer renderer = new SubtitleRenderer();
    private final List<Subs.Event> now = new ArrayList<>(), shown = new ArrayList<>();
    private Subs.Store store;
    private Subs.Script script;
    private long pos;
    private boolean moving;
    private int videoH;

    SubtitleView(Context c) {
        super(c);
        setFocusable(View.NOT_FOCUSABLE);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** The lines of a newly opened video. */
    void bind(Subs.Store s) {
        store = s;
        script = null;
        shown.clear();
        renderer.clear();
        invalidate();
    }

    void setVideoHeight(int h) {
        if (h > 0 && h != videoH) {
            videoH = h;
            invalidate();
        }
    }

    /** Shows the lines for this moment (us); redraws only when they change, or while one fades or moves. */
    void at(long posUs) {
        Subs.Store s = store;
        if (s == null) return;
        Subs.Script sc = s.script();
        s.at(posUs, now);
        boolean changed = sc != script || !now.equals(shown);
        pos = posUs;
        script = sc;
        if (changed || moving) {
            shown.clear();
            shown.addAll(now);
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        moving = script != null && !shown.isEmpty() && renderer.draw(c, script, shown, pos, getWidth(), getHeight(), videoH);
    }
}
