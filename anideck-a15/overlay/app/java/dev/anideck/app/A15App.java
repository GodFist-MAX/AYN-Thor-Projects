package dev.anideck.app;

/** AniDeck with the test report's measuring, which starts first so it also sees a crash while AniDeck starts. */
public final class A15App extends App {
    @Override public void onCreate() {
        Stops.watch(this);
        Perf.start(this);
        super.onCreate();
    }
}
