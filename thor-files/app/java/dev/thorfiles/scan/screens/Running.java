package dev.thorfiles.scan.screens;

import dev.thorfiles.app.Life;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.scan.Engine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Everything that reads on its own now. In the background it rests. Android ends an app that keeps a file open on a card
 * that is being taken out, so then all of it has to let go at once.
 */
final class Running {
    private static final List<Engine> ALL = new ArrayList<>();
    private static Set<String> volumes = new HashSet<>();
    private static boolean back;

    private Running() {
    }

    static Life life() {
        return new Life() {
            @Override
            public void front() {
                rest(false);
            }

            @Override
            public void back() {
                rest(true);
            }
        };
    }

    private static void rest(boolean on) {
        back = on;
        for (Engine e : ALL) e.rest(on);
    }

    static void watchVolumes() {
        volumes = ids();
        Volumes.onChange(() -> {
            Set<String> now = ids();
            for (String id : volumes) {
                if (now.contains(id)) continue;
                for (Engine e : new ArrayList<>(ALL)) e.leave(id);
            }
            volumes = now;
        });
    }

    private static Set<String> ids() {
        Set<String> ids = new HashSet<>();
        for (FileSource s : Volumes.all()) ids.add(s.id());
        return ids;
    }

    static <E extends Engine> E add(E e) {
        ALL.add(e);
        if (back) e.rest(true);
        return e;
    }

    static void end(Engine e) {
        ALL.remove(e);
        e.close();
    }
}
