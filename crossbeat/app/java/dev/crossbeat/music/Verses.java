package dev.crossbeat.music;

import dev.crossbeat.core.LyricsLine;
import dev.crossbeat.core.SongLyrics;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A song's lyrics the way a screen shows them: its lines, the breaks that are long enough to wait through, and the
 * space between the verses of plain lyrics. The times are the lyrics' own, before the user's shift. Plain Java.
 */
final class Verses {
    enum Kind { LINE, REST, GAP }

    static final class Verse {
        final Kind kind;
        final String text;
        /** Its place among the song's lines, or -1 when it isn't one of them. */
        final int line;
        /** When it begins, or -1 in plain lyrics. */
        final long start;
        /** When something else is the current one. */
        private long end = Long.MAX_VALUE;

        private Verse(Kind kind, int line, long start, String text) {
            this.kind = kind;
            this.line = line;
            this.start = start;
            this.text = text;
        }
    }

    static final Verses NONE = new Verses(null);

    /** During a shorter break, the line before it stays the current one. */
    private static final long LEAST_REST = 4000;
    /** Some files write notes where nobody sings, instead of leaving the line empty. */
    private static final Pattern NOTES = Pattern.compile("[\\s\\u2669-\\u266C\\x{1F3B5}\\x{1F3B6}]*");

    final List<Verse> all = new ArrayList<>();
    final boolean synced;

    /** @param lyrics null for none */
    Verses(SongLyrics lyrics) {
        synced = lyrics != null && lyrics.state == SongLyrics.State.SYNCED;
        if (lyrics == null) return;
        // Since when nobody has sung, or -1. A song begins that way.
        long rest = 0;
        for (int i = 0; i < lyrics.lines.size(); i++) {
            LyricsLine l = lyrics.lines.get(i);
            if (NOTES.matcher(l.text).matches()) {
                if (rest < 0) rest = l.startMs < 0 ? 0 : l.startMs;
                continue;
            }
            if (synced ? rest >= 0 && l.startMs - rest >= LEAST_REST : rest >= 0 && !all.isEmpty()) {
                all.add(new Verse(synced ? Kind.REST : Kind.GAP, -1, synced ? rest : -1, ""));
            }
            rest = -1;
            all.add(new Verse(Kind.LINE, i, l.startMs, l.text));
        }
        for (int i = all.size() - 2; i >= 0; i--) {
            Verse v = all.get(i), next = all.get(i + 1);
            v.end = next.start > v.start ? next.start : next.end;
        }
    }

    /** The current one at this time, or -1 before the first and in plain lyrics. Of those that begin together it's the first. */
    int at(long ms) {
        int i = synced ? all.size() - 1 : -1;
        while (i >= 0 && all.get(i).start > ms) i--;
        while (i > 0 && all.get(i - 1).start == all.get(i).start) i--;
        return i;
    }

    /** When something else than this one is the current one. MAX_VALUE when that stays so until the end. */
    long until(int current) {
        return current >= 0 ? all.get(current).end : synced && !all.isEmpty() ? all.get(0).start : Long.MAX_VALUE;
    }

    /** Whether they are sung at the same time, such as two voices, or a line and its translation in the same file. */
    boolean together(int a, int b) {
        return synced && a >= 0 && b >= 0 && all.get(a).start == all.get(b).start;
    }

    /** The last one that is sung together with this one. */
    int last(int i) {
        while (i + 1 < all.size() && together(i, i + 1)) i++;
        return i;
    }

    /** How much of it has passed, 0 to 1. */
    float passed(int i, long ms) {
        Verse v = all.get(i);
        return Math.max(0, Math.min(1, (ms - v.start) / (float) (v.end - v.start)));
    }

    /** The nearest line before or after this one, or -1 when there's none. It passes the breaks. */
    int beside(int i, boolean after) {
        do i += after ? 1 : -1; while (i >= 0 && i < all.size() && all.get(i).kind != Kind.LINE);
        return i < all.size() ? i : -1;
    }
}
