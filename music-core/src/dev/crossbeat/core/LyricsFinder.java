package dev.crossbeat.core;

import android.content.Context;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/**
 * Finds the lyrics of a song, and keeps what it found and what the user changed.
 *
 * <p>It looks in this order: what the user picked by hand, an .lrc file next to the song, the song file's own tags,
 * LRCLIB (lrclib.net), and then the paired extensions. The first one with synced lyrics wins. Plain lyrics are the
 * result only when none has synced ones.
 *
 * <p>A screen with lyrics does this:
 * <pre>{@code
 * SongLyrics now = finder.kept(track);           // when a song starts: quick, and nothing leaves the device
 * SongLyrics now = finder.find(track, false,     // when its lyrics are on screen
 *         soFar -> show(soFar));                 // plain lyrics, while it looks for synced ones
 * }</pre>
 *
 * <p>Make one for the whole app. Every method is safe to call from any thread, and may wait for the disk, a server, or
 * another app: call them off the main thread. {@link #find}, {@link #search}, and {@link #undo} stop soon after their
 * thread is interrupted and throw {@link MusicException#CANCELLED}. Interrupt them when the song changes.
 *
 * <p>LRCLIB gets the title, artist, album, and length of a song that isn't found on the device, and nothing else. The
 * app needs the permissions INTERNET and, to read the lyrics of the device's songs, READ_MEDIA_AUDIO.
 */
public final class LyricsFinder {
    /** How far {@link #shift} goes in both directions. */
    public static final long MAX_SHIFT_MS = 10 * 60_000;

    /** @param extensions the app's own, or null to ask none */
    public LyricsFinder(Context context, Extensions extensions) {
    }

    /**
     * What is known about this song without asking a server or another app: the user's choice, the song's own file and
     * the one next to it, or an earlier answer. Null when nothing is known: then {@link #find} may find something.
     */
    public SongLyrics kept(Track track) {
        return null;
    }

    /**
     * Looks everywhere, and stops at the first synced lyrics. What was found before comes back without asking again,
     * also when that was nothing. So call it each time the lyrics of a song are shown.
     *
     * <p>Nothing leaves the device in the first three seconds after the first call for a song, {@link #kept} included.
     * A song that's skipped is never looked up.
     *
     * <p>When a source doesn't answer, that isn't thrown: it's the {@link SongLyrics#problem} of the result.
     *
     * @param again true when the user asks for another try: asks everyone again, right away
     * @param soFar gets plain lyrics that were found while the search for synced ones goes on, on the calling thread.
     *              Null when the app doesn't show them.
     * @return never null. {@link SongLyrics.State#NONE} when there are no lyrics.
     * @throws MusicException {@link MusicException#CANCELLED} and nothing else
     */
    public SongLyrics find(Track track, boolean again, Consumer<SongLyrics> soFar) throws MusicException {
        return new SongLyrics(SongLyrics.State.NONE, Collections.emptyList(), null, null, null, null, 0, false, null);
    }

    /**
     * The song that this track is, as {@link #find} looks for it: a video called "Artist - Title (Official Video)" is
     * taken apart, and a song from the device that comes without its title and artist gets those of the media library.
     * They are what the two fields of a search screen start with.
     */
    public Track songOf(Track track) {
        return track;
    }

    /**
     * Songs with lyrics at LRCLIB, for the user to pick one from. The best ones come first, at most 20.
     *
     * @param artist may be empty
     * @throws MusicException {@link MusicException#INVALID} for an empty title, {@link MusicException#SWITCHED_OFF}
     *         when the online search is off, {@link MusicException#OFFLINE}, {@link MusicException#TIMEOUT},
     *         {@link MusicException#RATE_LIMITED}, or {@link MusicException#BAD_RESPONSE} when LRCLIB doesn't answer
     *         as it should, and {@link MusicException#CANCELLED}
     */
    public List<LyricsMatch> search(String title, String artist) throws MusicException {
        return Collections.emptyList();
    }

    /** The user picked these lyrics for the song. They stay until {@link #undo}, also offline. The shift is 0 again. */
    public SongLyrics pick(Track track, LyricsMatch match) throws MusicException {
        return none(track);
    }

    /** The user says that this song has no lyrics. It stays so until {@link #undo} or {@link #pick}. */
    public SongLyrics none(Track track) throws MusicException {
        return find(track, false, null);
    }

    /**
     * Forgets what the user picked and shifted for this song, and gives what the search finds by itself. That is
     * usually kept from before. If it isn't, this looks for it as {@link #find} does.
     */
    public SongLyrics undo(Track track) throws MusicException {
        return find(track, false, null);
    }

    /**
     * Moves the lines of this song's lyrics, and keeps that. It belongs to these lyrics: others start at 0 again.
     *
     * @param shiftMs the whole shift and not a step. Above 0, the lines come later. 0 undoes it. Anything beyond
     *                {@link #MAX_SHIFT_MS} counts as that.
     */
    public SongLyrics shift(Track track, long shiftMs) throws MusicException {
        return find(track, false, null);
    }

    /** Whether songs are looked up at LRCLIB. True until the user switches it off. Paired extensions have their own switch. */
    public boolean online() {
        return true;
    }

    /** What was found before stays when it's switched off. */
    public void setOnline(boolean on) throws MusicException {
    }
}
