package dev.thorfiles.view;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Slide;
import dev.thorfiles.ui.Texts;

/** Where a film or a song stands, and how long it is. Dragging it, or left and right, goes to another time. */
final class Timeline {
    final Slide view;
    private long length = -1;

    Timeline(Kit k, Slide.Listener moved) {
        view = k.slide("", 0, 1, 1, 0, v -> length > 0 ? Texts.length(length) : "", (v, done) -> {
            title(v);
            moved.moved(v, done);
        });
        view.compact(true);
    }

    private void title(long at) {
        view.title(Texts.length(at));
    }

    /** Milliseconds. A length of 0 or less: it isn't known, so there is nowhere to go. */
    void show(long at, long of) {
        if (of != length) {
            length = of;
            view.range(0, Math.max(1, of), of < 5 * 60_000 ? 1000 : of < 20 * 60_000 ? 5000 : 10_000);
            view.enabled(of > 0);
        } else if (at / 1000 == view.value() / 1000 && at > 0) {
            return;
        }
        view.set(at);
        title(view.value());
    }
}
