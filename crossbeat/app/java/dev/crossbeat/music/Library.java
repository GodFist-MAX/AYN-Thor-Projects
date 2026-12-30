package dev.crossbeat.music;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;

import dev.crossbeat.core.Track;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The music on the device, from Android's media library. It reloads when files come or go. */
final class Library {
    enum State { NO_PERMISSION, LOADING, READY, FAILED }

    interface Listener {
        void onLibrary();
    }

    /** One song with what the lists sort and group by. */
    static final class Song {
        final Track track;
        final long albumId, added;
        final int disc, number, year;
        final String albumArtist;

        Song(Track track, long albumId, String albumArtist, int disc, int number, int year, long added) {
            this.track = track;
            this.albumId = albumId;
            this.albumArtist = albumArtist;
            this.disc = disc;
            this.number = number;
            this.year = year;
            this.added = added;
        }
    }

    /** Songs that belong together: an album, or everything by one artist. */
    static final class Group {
        final String title, sub;
        final List<Track> tracks;
        /** An artist's albums; empty for an album. */
        final List<Group> albums;

        Group(String title, String sub, List<Track> tracks, List<Group> albums) {
            this.title = title;
            this.sub = sub;
            this.tracks = tracks;
            this.albums = albums;
        }
    }

    static final String UNKNOWN_ARTIST = "Unknown artist", UNKNOWN_ALBUM = "Unknown album";
    private static final long SHORT_CLIP = 30_000;

    volatile State state = State.LOADING;
    /** By title. Never changed in place, so any thread may read them. */
    volatile List<Track> songs = Collections.emptyList();
    volatile List<Group> albums = Collections.emptyList(), artists = Collections.emptyList();
    /** Short clips and game sounds that are left out. */
    volatile int hidden;

    private final App app;
    private final List<Listener> listeners = new ArrayList<>();
    private boolean watching;
    private final Runnable reload = this::load;

    Library(App app) {
        this.app = app;
    }

    void add(Listener l) {
        listeners.add(l);
    }

    void remove(Listener l) {
        listeners.remove(l);
    }

    static boolean allowed(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** Loads it when the user allowed or forbade access to it since. */
    void recheck() {
        if (allowed(app) == (state == State.NO_PERMISSION)) load();
    }

    /** Loads the library again. The old lists stay on screen in the meantime. */
    void load() {
        if (!allowed(app)) {
            songs = Collections.emptyList();
            albums = artists = Collections.emptyList();
            set(State.NO_PERMISSION);
            return;
        }
        watch();
        if (state != State.READY) set(State.LOADING);
        boolean everything = app.prefs.everything();
        app.io.execute(() -> {
            List<Song> found = new ArrayList<>();
            int[] left = new int[1];
            boolean ok = query(found, left, everything);
            Built b = build(found);
            app.main.post(() -> {
                if (!allowed(app)) return;
                if (!ok) {
                    set(songs.isEmpty() ? State.FAILED : State.READY);
                    return;
                }
                hidden = left[0];
                songs = b.songs;
                albums = b.albums;
                artists = b.artists;
                set(State.READY);
                app.playback.relink();
            });
        });
    }

    private void set(State s) {
        state = s;
        for (Listener l : new ArrayList<>(listeners)) l.onLibrary();
    }

    private void watch() {
        if (watching) return;
        watching = true;
        app.getContentResolver().registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, new ContentObserver(app.main) {
            @Override
            public void onChange(boolean self) {
                // A copied album changes the library once per file.
                app.main.removeCallbacks(reload);
                app.main.postDelayed(reload, 1500);
            }
        });
    }

    private boolean query(List<Song> out, int[] left, boolean everything) {
        String[] columns = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.ALBUM_ARTIST,
                MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.YEAR,
                MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.IS_MUSIC};
        try (Cursor c = app.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns, null, null, null)) {
            if (c == null) return false;
            while (c.moveToNext()) {
                long ms = c.getLong(6);
                if (!everything && !music(c.getInt(11) != 0, ms, c.getString(10))) {
                    left[0]++;
                    continue;
                }
                Track t = Track.local(c.getLong(0), known(c.getString(1), "Untitled"), known(c.getString(2), UNKNOWN_ARTIST),
                        known(c.getString(3), UNKNOWN_ALBUM), ms);
                int track = c.getInt(7);
                out.add(new Song(t, c.getLong(4), known(c.getString(5), ""), track / 1000, track % 1000, c.getInt(8), c.getLong(9)));
            }
            return true;
        } catch (RuntimeException e) {
            Log.w(App.TAG, "could not read the media library: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** Whether a file is music, and not a short sound or part of a game that was copied to the device. */
    static boolean music(boolean isMusic, long ms, String folder) {
        if (!isMusic || ms < SHORT_CLIP) return false;
        String f = folder == null ? "" : folder.toLowerCase(Locale.ROOT);
        return !(f.startsWith("android/") || f.startsWith("atmosphere/") || f.startsWith("romfs/")
                || f.contains("/romfs/") || f.contains("/exefs/"));
    }

    private static String known(String s, String fallback) {
        return s == null || s.trim().isEmpty() || s.equals(MediaStore.UNKNOWN_STRING) ? fallback : s.trim();
    }

    /** What the screens show of the songs. */
    static final class Built {
        final List<Track> songs = new ArrayList<>();
        final List<Group> albums = new ArrayList<>(), artists = new ArrayList<>();
    }

    static Built build(List<Song> found) {
        Collator order = Collator.getInstance();
        order.setStrength(Collator.SECONDARY);
        Comparator<String> names = Comparator.comparing(Library::sortName, order);
        Built b = new Built();
        found.sort(Comparator.comparing((Song s) -> s.track.title, names).thenComparing(s -> s.track.artist, names));
        Map<Long, List<Song>> byAlbum = new LinkedHashMap<>();
        Map<String, List<Song>> byArtist = new HashMap<>();
        for (Song s : found) {
            b.songs.add(s.track);
            byAlbum.computeIfAbsent(s.albumId, k -> new ArrayList<>()).add(s);
            byArtist.computeIfAbsent(s.track.artist.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(s);
        }
        Map<Long, Group> albums = new HashMap<>();
        for (Map.Entry<Long, List<Song>> e : byAlbum.entrySet()) {
            List<Song> songs = e.getValue();
            songs.sort(Comparator.comparingInt((Song s) -> s.disc).thenComparingInt(s -> s.number == 0 ? Integer.MAX_VALUE : s.number)
                    .thenComparing(s -> s.track.title, names));
            Group g = new Group(songs.get(0).track.album, artistOf(songs), tracks(songs), Collections.emptyList());
            albums.put(e.getKey(), g);
            b.albums.add(g);
        }
        b.albums.sort(Comparator.comparing((Group g) -> g.title, names).thenComparing(g -> g.sub, names));
        for (List<Song> songs : byArtist.values()) {
            Map<Long, Group> own = new LinkedHashMap<>();
            songs.sort(Comparator.comparingInt((Song s) -> -s.year).thenComparing(s -> s.track.album, names)
                    .thenComparingInt(s -> s.disc).thenComparingInt(s -> s.number));
            for (Song s : songs) own.putIfAbsent(s.albumId, albums.get(s.albumId));
            String sub = Texts.join(Texts.count(own.size(), "album", "albums"), Texts.count(songs.size(), "song", "songs"));
            b.artists.add(new Group(songs.get(0).track.artist, sub, tracks(songs), new ArrayList<>(own.values())));
        }
        b.artists.sort(Comparator.comparing((Group g) -> g.title, names));
        return b;
    }

    private static List<Track> tracks(List<Song> songs) {
        List<Track> out = new ArrayList<>(songs.size());
        for (Song s : songs) out.add(s.track);
        return out;
    }

    /** The album artist, or the one artist of all its songs. */
    private static String artistOf(List<Song> songs) {
        if (!songs.get(0).albumArtist.isEmpty()) return songs.get(0).albumArtist;
        String artist = songs.get(0).track.artist;
        for (Song s : songs) if (!s.track.artist.equalsIgnoreCase(artist)) return "Various artists";
        return artist;
    }

    /** "The Comets" sorts under C. */
    static String sortName(String s) {
        return s.regionMatches(true, 0, "the ", 0, 4) && s.length() > 4 ? s.substring(4) : s;
    }

    /** The album or artist this song belongs to, or null. */
    Group albumOf(Track t) {
        for (Group g : albums) if (g.tracks.contains(t)) return g;
        return null;
    }

    Group artistOf(Track t) {
        for (Group g : artists) if (g.title.equalsIgnoreCase(t.artist)) return g;
        return null;
    }

    static Uri uri(Track t) {
        return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, t.mediaStoreId());
    }
}
