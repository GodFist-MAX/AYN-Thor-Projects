package dev.anideck.app;

import android.content.Context;

/** Takes the place of AniDeck's CoroBugs: a web page that stopped goes into the test report instead of to Coronamon. */
final class CoroBugs {
    private CoroBugs() {
    }

    static void rendererGone(Context ctx, String screen, boolean crashed) {
        Perf.get().pageGone("login".equals(screen) ? "The AniList login page" : "The app's web page", crashed);
    }
}
