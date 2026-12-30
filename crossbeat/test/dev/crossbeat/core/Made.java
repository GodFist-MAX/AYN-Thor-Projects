package dev.crossbeat.core;

/** Makes what only the core can make, for the app's tests. */
public final class Made {
    private Made() {}

    public static Extension extension(String authority, Extension.State state) {
        return new Extension("com.example.extension", "Sample Extension", authority, "AB:CD", state);
    }

    /** These lyrics, with every line moved by this much. */
    public static SongLyrics shifted(String text, long ms) {
        SongLyrics l = SongLyrics.of(text, "LRCLIB");
        return new SongLyrics(l.state, l.lines, l.source, l.sourceName, l.match, l.language, ms, l.chosen, l.problem);
    }

    public static LineExtra extra(String translation, String romanization) {
        return new LineExtra(translation, romanization);
    }

    public static LanguageModel model(String code, String name, long size, LanguageModel.State state, long done) {
        return new LanguageModel(code, name, size, state, done, null);
    }
}
