package dev.thorfiles.view;

import android.view.ViewGroup;
import android.widget.FrameLayout;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Slide;
import dev.thorfiles.ui.Texts;

/**
 * Where a film or a song stands, and how long it is. Dragging it, or left and right, goes to another time, and the A
 * button plays and pauses as it does everywhere else on these screens.
 */
final class Timeline extends FrameLayout implements PadView {
    private final Slide slide;
    private final Runnable plays;
    private long length = -1;

    Timeline(Kit k, Runnable plays, Slide.Listener moved) {
        super(k.context);
        this.plays = plays;
        slide = k.slide("", 0, 1, 1, 0, v -> length > 0 ? Texts.length(length) : "", (v, done) -> {
            title(v);
            moved.moved(v, done);
        });
        slide.compact(true);
        addView(slide, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void title(long at) {
        slide.title(Texts.length(at));
    }

    /** Milliseconds. A length of 0 or less: it isn't known, so there is nowhere to go. */
    void show(long at, long of) {
        if (of != length) {
            length = of;
            slide.range(0, Math.max(1, of), of < 5 * 60_000 ? 1000 : of < 20 * 60_000 ? 5000 : 10_000);
            slide.enabled(of > 0);
            setEnabled(of > 0);
        } else if (at / 1000 == slide.value() / 1000 && at > 0) {
            return;
        }
        slide.set(at);
        title(slide.value());
    }

    @Override
    public boolean press(Press p) {
        if (!p.is(Press.Key.A)) return slide.press(p);
        if (!p.again) plays.run();
        return true;
    }

    @Override
    public String hint() {
        return "Play or pause";
    }
}
