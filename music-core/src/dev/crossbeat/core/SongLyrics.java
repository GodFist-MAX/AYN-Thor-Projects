package dev.crossbeat.core;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * What is known about a song's lyrics: the lines, where they come from, and what the user changed. It never changes
 * itself. {@link LyricsFinder} gives a new one after each change.
 *
 * <p>What a screen shows:
 * <ul>
 * <li>While {@link LyricsFinder#find} runs, it's searching. Plain lyrics that it reports so far can be shown already.
 * <li>{@link State#SYNCED} and {@link State#PLAIN}: the lines.
 * <li>{@link State#INSTRUMENTAL}: the song has no lyrics.
 * <li>{@link State#NONE} with a {@link #problem}: nobody knows yet, because a source didn't answer. Show the problem's
 *     message and offer another try.
 * <li>{@link State#NONE} without one: no lyrics found, or the user said that there are none ({@link #chosen}). Offer
 *     a search and another try.
 * </ul>
 */
public final class SongLyrics {
    public enum State {
        /** Every line has a time. */
        SYNCED,
        /** The lines have no times. */
        PLAIN,
        INSTRUMENTAL, NONE
    }

    public enum Source {
        /** An .lrc file next to the song. */
        FILE,
        /** The song file's own tags. */
        TAGS, LRCLIB, EXTENSION
    }

    public final State state;
    /** In the order they are sung. Never null; empty when the state is neither SYNCED nor PLAIN. */
    public final List<LyricsLine> lines;
    /** Or null when nobody has lyrics. */
    public final Source source;
    /** To show: LRCLIB, the .lrc file's name, "The file's tags", or an extension's name. Null like {@link #source}. */
    public final String sourceName;
    /** What LRCLIB calls the song that these lyrics belong to, so the user can tell a wrong match. Null for other sources. */
    public final LyricsMatch match;
    /**
     * The language as far as the letters tell, as a BCP 47 code such as ja, ko, or zh, or null when several languages
     * share them. Set it as the text's language: Chinese and Japanese draw the same characters differently.
     */
    public final String language;
    /** What the user moved the lines by, in milliseconds. Above 0, they come later. */
    public final long shiftMs;
    /** The user picked these lyrics by hand, or said that the song has none. */
    public final boolean chosen;
    /**
     * Why a source that could have better lyrics couldn't be asked, or null. It can come with lyrics from another
     * source: then they are fine to show, and another try may find synced ones.
     */
    public final MusicException problem;

    SongLyrics(State state, List<LyricsLine> lines, Source source, String sourceName, LyricsMatch match, String language,
               long shiftMs, boolean chosen, MusicException problem) {
        this.state = state;
        this.lines = Collections.unmodifiableList(new ArrayList<>(lines));
        this.source = source;
        this.sourceName = sourceName;
        this.match = match;
        this.language = language;
        this.shiftMs = shiftMs;
        this.chosen = chosen;
        this.problem = problem;
    }

    /**
     * Lyrics from a text, for an app's own tests and previews. The finder makes all others.
     *
     * @param text LRC with a time before each line, or plain lines
     */
    public static SongLyrics of(String text, String sourceName) {
        List<LyricsLine> lines = Lrc.lines(text);
        return new SongLyrics(stateOf(lines), lines, lines.isEmpty() ? null : Source.FILE, lines.isEmpty() ? null : sourceName, null,
                Lrc.language(lines), 0, false, null);
    }

    static State stateOf(List<LyricsLine> lines) {
        return lines.isEmpty() ? State.NONE : lines.get(0).startMs < 0 ? State.PLAIN : State.SYNCED;
    }

    SongLyrics with(MusicException problem) {
        return new SongLyrics(state, lines, source, sourceName, match, language, shiftMs, chosen, problem);
    }

    /**
     * The line that is sung at this position of the song, as an index into {@link #lines}. -1 before the first line
     * and in plain lyrics. The shift counts. Of several lines that begin together it's the first.
     */
    public int lineAt(long positionMs) {
        int line = after(positionMs) - 1;
        while (line > 0 && lines.get(line - 1).startMs == lines.get(line).startMs) line--;
        return line;
    }

    /**
     * The position at which {@link #lineAt} changes next, or -1 when it stays as it is until the end. A screen waits
     * that long before it looks again, and starts over when the user seeks, pauses, or changes the shift.
     */
    public long nextChangeAt(long positionMs) {
        int next = after(positionMs);
        return state != State.SYNCED || next == lines.size() ? -1 : lines.get(next).startMs + shiftMs;
    }

    /** The position to seek to for a line, with the shift. -1 in plain lyrics. */
    public long startOf(int line) {
        return state != State.SYNCED ? -1 : Math.max(0, lines.get(line).startMs + shiftMs);
    }

    /** The first line that begins after this position, or the number of lines. 0 in plain lyrics. */
    private int after(long positionMs) {
        if (state != State.SYNCED) return 0;
        long at = positionMs - shiftMs;
        int low = 0, high = lines.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (lines.get(mid).startMs <= at) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    /**
     * The same fields, with state and source in lower case and the lines as {@code {"startMs":…,"text":…}}. The lines'
     * times come without {@link #shiftMs}: a page adds it itself, so that the lines move while the user changes it.
     * The match has no lyrics in it, and the problem is {@code {"code":…,"message":…}}.
     */
    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "state", state.name().toLowerCase(Locale.ROOT));
        Json.put(o, "lines", LyricsLine.toJson(lines));
        Json.put(o, "source", source == null ? null : source.name().toLowerCase(Locale.ROOT));
        Json.put(o, "sourceName", sourceName);
        Json.put(o, "match", match == null ? null : match.withoutLyrics());
        Json.put(o, "language", language);
        Json.put(o, "shiftMs", shiftMs);
        Json.put(o, "chosen", chosen);
        Json.put(o, "problem", problem == null ? null : problem.toJson().opt("error"));
        return o;
    }
}
