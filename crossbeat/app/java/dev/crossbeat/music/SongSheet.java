package dev.crossbeat.music;

import dev.crossbeat.core.Track;

import java.util.Collections;
import java.util.function.Consumer;

/** Everything one can do with a song besides playing it. */
final class SongSheet {
    private SongSheet() {}

    /** @param own adds choices that only the list it came from has, or null */
    static void open(Deck deck, Track t, Consumer<Sheet> own) {
        open(deck, t, "", own);
    }

    /** @param why the list has this song, for a line of its own */
    static void open(Deck deck, Track t, String why, Consumer<Sheet> own) {
        App app = App.get;
        Sheet s = new Sheet(deck, t.title, Texts.join(t.artist, t.album) + (why.isEmpty() ? "" : "\n" + why)).cover(t);
        if (own != null) own.accept(s);
        else {
            s.choice(R.drawable.ic_queue, "Play next", null, () -> app.playback.playNext(t));
            s.choice(R.drawable.ic_plus, "Add to the queue", null, () -> app.playback.append(Collections.singletonList(t)));
        }
        Library.Group album = app.library.albumOf(t), artist = app.library.artistOf(t);
        if (album != null) s.choice(R.drawable.ic_album, "Show the album", album.title, () -> deck.library().album(album));
        if (artist != null) s.choice(R.drawable.ic_artist, "Show the artist", artist.title, () -> deck.library().artist(artist));
        if (t.isYouTube()) {
            s.choice(R.drawable.ic_open, "Open in YouTube Music", null, () -> Links.open(deck.screen(), t, true));
            s.choice(R.drawable.ic_video, "Open in YouTube", null, () -> Links.open(deck.screen(), t, false));
        }
        s.open();
    }
}
