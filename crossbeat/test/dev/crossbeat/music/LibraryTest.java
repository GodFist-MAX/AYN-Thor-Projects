package dev.crossbeat.music;

import dev.crossbeat.core.Track;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** How the songs of the media library become lists of songs, albums, and artists. The songs are made up. */
final class LibraryTest extends Test {
    private static int ids;

    private static Library.Song song(String title, String artist, String album, long albumId, String albumArtist, int disc, int number, int year) {
        return new Library.Song(Track.local(++ids, title, artist, album, 180_000), albumId, albumArtist, disc, number, year, 0);
    }

    private static List<String> titles(List<Track> tracks) {
        return tracks.stream().map(t -> t.title).collect(Collectors.toList());
    }

    private static List<String> names(List<Library.Group> groups) {
        return groups.stream().map(g -> g.title).collect(Collectors.toList());
    }

    private static Library.Built build(Library.Song... songs) {
        return Library.build(new ArrayList<>(Arrays.asList(songs)));
    }

    void songsSortWithoutTheAndCapitals() {
        Library.Built b = build(song("the Moth Song", "A", "X", 1, "", 0, 1, 0), song("Zebra", "A", "X", 1, "", 0, 2, 0),
                song("gulls", "A", "X", 1, "", 0, 3, 0), song("The", "A", "X", 1, "", 0, 4, 0), song("Été", "A", "X", 1, "", 0, 5, 0));
        eq(Arrays.asList("Été", "gulls", "the Moth Song", "The", "Zebra"), titles(b.songs));
    }

    void anAlbumPlaysInItsOwnOrder() {
        Library.Built b = build(song("C", "A", "Low Tide", 7, "", 2, 1, 0), song("B", "A", "Low Tide", 7, "", 1, 2, 0),
                song("No number", "A", "Low Tide", 7, "", 1, 0, 0), song("A", "A", "Low Tide", 7, "", 1, 1, 0));
        eq(1, b.albums.size());
        eq(Arrays.asList("A", "B", "No number", "C"), titles(b.albums.get(0).tracks));
    }

    void albumsWithTheSameNameStayApart() {
        Library.Built b = build(song("One", "Kite Theory", "Live", 1, "", 0, 1, 0), song("Two", "Soda Parade", "Live", 2, "", 0, 1, 0));
        eq(Arrays.asList("Live", "Live"), names(b.albums));
        eq("Kite Theory", b.albums.get(0).sub);
        eq("Soda Parade", b.albums.get(1).sub);
    }

    void aCompilationHasVariousArtists() {
        eq("Various artists", build(song("One", "Kite Theory", "Mix", 1, "", 0, 1, 0), song("Two", "Soda Parade", "Mix", 1, "", 0, 2, 0)).albums.get(0).sub);
        eq("The Label", build(song("One", "Kite Theory", "Mix", 1, "The Label", 0, 1, 0), song("Two", "Soda Parade", "Mix", 1, "The Label", 0, 2, 0)).albums.get(0).sub);
    }

    void anArtistHasTheNewestAlbumFirst() {
        Library.Built b = build(song("Old", "Kite Theory", "First", 1, "", 0, 1, 2019), song("New", "KITE THEORY", "Second", 2, "", 0, 1, 2024),
                song("Other", "Soda Parade", "Third", 3, "", 0, 1, 2025));
        eq(2, b.artists.size());
        Library.Group kite = b.artists.get(0);
        eq(Arrays.asList("New", "Old"), titles(kite.tracks));
        eq(Arrays.asList("Second", "First"), names(kite.albums));
        eq("2 albums · 2 songs", kite.sub);
        eq("1 album · 1 song", b.artists.get(1).sub);
    }

    void anEmptyLibraryIsFine() {
        Library.Built b = build();
        yes(b.songs.isEmpty() && b.albums.isEmpty() && b.artists.isEmpty());
    }

    void soundsOfGamesAreNotMusic() {
        yes(Library.music(true, 180_000, "Music/"));
        yes(Library.music(true, 180_000, null));
        no(Library.music(false, 180_000, "Music/"));
        no(Library.music(true, 12_000, "Music/"));
        no(Library.music(true, 180_000, "Android/data/a.game/files/"));
        no(Library.music(true, 180_000, "Games/mods/romfs/sound/"));
        no(Library.music(true, 180_000, "atmosphere/contents/"));
    }
}
