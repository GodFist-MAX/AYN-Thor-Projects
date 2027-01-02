package dev.thorfiles.view;

import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Overlay;
import dev.thorfiles.ui.Work;

import java.util.HashMap;
import java.util.Map;

/**
 * Menus and boxes that name a file from another place than the one where the user is. When a place is locked, the core
 * closes only what was opened there. On the main thread.
 */
public final class Boxes {
    private static final Map<Overlay, Spot> OPEN = new HashMap<>();

    private Boxes() {
    }

    /** Once when the process starts. */
    static void start() {
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> OPEN.forEach((box, from) -> {
                    if (from.isIn(source)) box.close();
                }));
            }
        });
    }

    /** from: the file that it names, or null. */
    public static void show(Overlay box, Spot from) {
        OPEN.keySet().removeIf(b -> !b.isOpen());
        if (from != null && from.isPrivate()) OPEN.put(box, from);
        box.show();
    }
}
