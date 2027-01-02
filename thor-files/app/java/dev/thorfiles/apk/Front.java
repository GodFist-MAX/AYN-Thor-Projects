package dev.thorfiles.apk;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Life;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.List;

/** Keeps what has to wait until the app shows again: Android lets no app open a screen from behind another one. */
final class Front implements Life {
    private static final List<Runnable> WAITING = new ArrayList<>();

    static void run(Runnable r) {
        Work.main(() -> {
            if (Deck.shows()) r.run();
            else WAITING.add(r);
        });
    }

    @Override
    public void front() {
        List<Runnable> all = new ArrayList<>(WAITING);
        WAITING.clear();
        for (Runnable r : all) r.run();
    }
}
