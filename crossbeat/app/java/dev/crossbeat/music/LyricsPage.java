package dev.crossbeat.music;

import dev.crossbeat.core.Track;

/** The lyrics in the deck, and the pages for finding others and picking the language. */
final class LyricsPage extends Tab {
    private final LyricsPane pane;

    LyricsPage(Deck deck) {
        super(deck);
        pane = new LyricsPane(getContext(), "The page", null);
        root(pane);
    }

    /** The lyrics hear about everything themselves. */
    @Override
    void refresh() {}

    @Override
    Nav.Item first() {
        return pane.first();
    }

    @Override
    boolean unwind() {
        return pane.unwind();
    }

    /** Other lyrics for the song that plays. */
    void match() {
        Track song = app.songbook.track();
        home();
        if (song != null) open(new MatchLevel(this, song));
    }

    void language() {
        home();
        open(new LanguageLevel(this));
    }
}
