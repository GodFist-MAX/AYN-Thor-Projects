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
    private final Track track;
    private final Runnable plays;
    private long length = -1;

    Timeline(Kit k, Runnable plays, Slide.Listener moved) {
        super(k.context);
        this.plays = plays;
        track = new Track(k, "Time", Texts::length, v -> length > 0 ? Texts.length(length) : "", moved);
        addView(track, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** Milliseconds. A length of 0 or less: it isn't known, so there is nowhere to go. */
    void show(long at, long of) {
        if (of != length) {
            length = of;
            track.range(0, Math.max(1, of), of < 5 * 60_000 ? 1000 : of < 20 * 60_000 ? 5000 : 10_000);
            track.enabled(of > 0);
            setEnabled(of > 0);
        } else if (at / 1000 == track.value() / 1000 && at > 0) {
            return;
        }
        track.set(at);
    }

    @Override
    public boolean press(Press p) {
        if (!p.is(Press.Key.A)) return track.press(p);
        if (!p.again) plays.run();
        return true;
    }

    @Override
    public String hint() {
        return "Play or pause";
    }
}
