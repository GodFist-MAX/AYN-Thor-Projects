package dev.crossbeat.music;

import dev.crossbeat.core.Extension;
import dev.crossbeat.core.Identification;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.TikTokItem;

import java.util.List;

/** Asks a paired extension for the songs of the videos that wait for one, video by video. */
final class Identifier {
    private static final int MOST = 500, GIVE_UP = 5;

    private final App app;
    private volatile boolean stop;
    private volatile int asked, named, total;
    private boolean running;
    private String label = "";

    Identifier(App app) {
        this.app = app;
    }

    boolean running() {
        return running;
    }

    int asked() {
        return asked;
    }

    int total() {
        return total;
    }

    /** Whose turn it is. */
    String label() {
        return label;
    }

    void stop() {
        stop = true;
    }

    void start(Extension e) {
        if (running) return;
        running = true;
        stop = false;
        asked = named = total = 0;
        label = e.label;
        app.load(() -> run(e.packageName), (n, error) -> {
            running = false;
            app.notice(error != null ? error.getMessage() : named == 0 ? label + " didn't know any of them"
                    : label + " named " + Texts.count(named, "song", "songs"));
            app.tiktokChanged();
        });
        app.tiktokChanged();
    }

    private Integer run(String extension) throws MusicException {
        List<TikTokItem> waiting = app.tiktok.items(i -> !i.isIdentified(), 0, MOST);
        total = waiting.size();
        int failures = 0;
        for (TikTokItem i : waiting) {
            if (stop) break;
            try {
                Identification found = app.extensions.identify(extension, i.link.url());
                app.tiktok.setIdentification(i.key, found);
                if (!found.title.isEmpty()) named++;
                failures = 0;
            } catch (MusicException e) {
                boolean gone = MusicException.NOT_PAIRED.equals(e.code) || MusicException.CHANGED.equals(e.code)
                        || MusicException.NOT_INSTALLED.equals(e.code) || MusicException.UNSUPPORTED.equals(e.code);
                if (gone || ++failures >= GIVE_UP) throw e;
            }
            asked++;
        }
        return named;
    }
}
