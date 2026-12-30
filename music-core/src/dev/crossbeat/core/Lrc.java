package dev.crossbeat.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads lyrics from a text: LRC, which has a time before each line, or plain lines. LRC has no standard, so this takes
 * what players commonly write: several times before a line that repeats, an offset for the whole file, and times
 * before single words, which are left out.
 */
final class Lrc {
    static final int MAX_LINES = 2000, MAX_LINE = 500;
    private static final long MAX_MS = 24L * 60 * 60 * 1000;
    private static final Pattern BREAK = Pattern.compile("\r\n?|[\n\u0085\u2028\u2029]");
    /** mm:ss, mm:ss.xx, mm:ss.xxx, or mm:ss:xx. */
    private static final String CLOCK = "\\s*(\\d{1,4}):(\\d{1,2})(?:[.:,](\\d{1,3}))?\\s*";
    private static final Pattern TIME = Pattern.compile("\\[" + CLOCK + "]");
    private static final Pattern WORD_TIME = Pattern.compile("<" + CLOCK + ">|\\[" + CLOCK + "]");
    /** What LRC files say about themselves, such as [ar:Artist]. A singer in [Chorus: Name] isn't one. */
    private static final Pattern HEADER = Pattern.compile("(?i)\\[\\s*(ti|ar|al|au|lr|by|re|ve|la|id|tool|length|offset|#)\\s*:(.*)]\\s*");
    private static final Pattern OFFSET = Pattern.compile("\\s*([+-]?)\\s*(\\d{1,7})\\s*");

    private Lrc() {
    }

    /** The lines with their times, sorted, or without times when it has none. Empty when there's nothing to sing. */
    static List<LyricsLine> lines(String text) {
        List<LyricsLine> synced = synced(text);
        return synced.isEmpty() ? plain(text) : synced;
    }

    /** The lines of whichever text has times, else the plain ones. */
    static List<LyricsLine> lines(Lyrics l) {
        for (String text : new String[]{l.syncedLyrics, l.plainLyrics}) {
            List<LyricsLine> synced = synced(text);
            if (!synced.isEmpty()) return synced;
        }
        List<LyricsLine> plain = plain(l.plainLyrics);
        return plain.isEmpty() ? plain(l.syncedLyrics) : plain;
    }

    /** The same for all lines that begin together, whatever they say. A shift fits these and no others. */
    static String times(List<LyricsLine> lines) {
        long[] starts = new long[lines.size()];
        for (int i = 0; i < starts.length; i++) starts[i] = lines.get(i).startMs;
        return starts.length + ":" + Arrays.hashCode(starts);
    }

    /** The words of a text with times. */
    static String withoutTimes(String text) {
        StringBuilder b = new StringBuilder();
        for (LyricsLine line : lines(text)) b.append(line.text).append('\n');
        return b.toString();
    }

    static boolean isSynced(String text) {
        return !synced(text).isEmpty();
    }

    private static List<LyricsLine> synced(String text) {
        if (text == null || text.indexOf('[') < 0) return Collections.emptyList();
        List<LyricsLine> out = new ArrayList<>();
        long offset = 0;
        for (String line : split(text)) {
            Matcher time = TIME.matcher(line);
            int end = 0;
            List<Long> starts = new ArrayList<>();
            while (time.find() && line.substring(end, time.start()).trim().isEmpty()) {
                starts.add(ms(time));
                end = time.end();
            }
            if (starts.isEmpty()) {
                Matcher header = HEADER.matcher(line.trim());
                if (header.matches() && header.group(1).equalsIgnoreCase("offset")) offset = offset(header.group(2));
                continue;
            }
            String words = clean(WORD_TIME.matcher(line.substring(end)).replaceAll(" "));
            for (long start : starts) if (out.size() < MAX_LINES && start <= MAX_MS) out.add(new LyricsLine(start, words));
        }
        boolean words = false, times = false;
        for (LyricsLine l : out) {
            words |= !l.text.isEmpty();
            times |= l.startMs != out.get(0).startMs;
        }
        // Some tools put the same time before every line when they have none.
        if (!words || !times && out.size() > 1) return Collections.emptyList();
        // Above 0, the file's offset makes its lines come sooner.
        if (offset != 0) for (int i = 0; i < out.size(); i++) out.set(i, new LyricsLine(Math.max(0, out.get(i).startMs - offset), out.get(i).text));
        out.sort((a, b) -> Long.compare(a.startMs, b.startMs));
        return out;
    }

    /** One break at most between two verses, and none around the whole. */
    private static List<LyricsLine> plain(String text) {
        List<LyricsLine> out = new ArrayList<>();
        if (text == null) return out;
        boolean gap = false;
        for (String line : split(text)) {
            if (out.size() >= MAX_LINES) break;
            if (HEADER.matcher(line.trim()).matches()) continue;
            String words = clean(WORD_TIME.matcher(line).replaceAll(" "));
            if (words.isEmpty()) {
                gap = !out.isEmpty();
                continue;
            }
            if (gap) out.add(new LyricsLine(-1, ""));
            gap = false;
            out.add(new LyricsLine(-1, words));
        }
        return out;
    }

    /** A byte order mark isn't a part of the first line. */
    private static String[] split(String text) {
        return BREAK.split(text.startsWith("\ufeff") ? text.substring(1) : text);
    }

    private static String clean(String line) {
        return Json.line(line, MAX_LINE);
    }

    private static long ms(Matcher time) {
        String part = time.group(3);
        long ms = part == null ? 0 : Long.parseLong((part + "00").substring(0, 3));
        return (Long.parseLong(time.group(1)) * 60 + Long.parseLong(time.group(2))) * 1000 + ms;
    }

    private static long offset(String value) {
        Matcher m = OFFSET.matcher(value);
        if (!m.matches()) return 0;
        long ms = Long.parseLong(m.group(2));
        return m.group(1).equals("-") ? -ms : ms;
    }

    /** The language when the letters belong to one alone, or null. See {@link SongLyrics#language}. */
    static String language(List<LyricsLine> lines) {
        int all = 0, kana = 0, han = 0, hangul = 0, thai = 0, greek = 0, hebrew = 0;
        for (LyricsLine line : lines) {
            for (int i = 0, c; i < line.text.length(); i += Character.charCount(c)) {
                c = line.text.codePointAt(i);
                if (!Character.isLetter(c)) continue;
                all++;
                switch (Character.UnicodeScript.of(c)) {
                    case HIRAGANA:
                    case KATAKANA:
                        kana++;
                        break;
                    case HAN:
                        han++;
                        break;
                    case HANGUL:
                        hangul++;
                        break;
                    case THAI:
                        thai++;
                        break;
                    case GREEK:
                        greek++;
                        break;
                    case HEBREW:
                        hebrew++;
                        break;
                    default:
                        break;
                }
            }
        }
        // Chinese songs have a kana now and then, and Japanese ones have at least the endings in them.
        String cjk = kana * 10 >= kana + han ? "ja" : "zh";
        String[] names = {cjk, "ko", "th", "el", "he"};
        int[] counts = {kana + han, hangul, thai, greek, hebrew};
        int most = 0;
        for (int i = 1; i < counts.length; i++) if (counts[i] > counts[most]) most = i;
        // The rest is often English. One line in another language doesn't make it a song in that language.
        return counts[most] > 0 && counts[most] * 5 >= all ? names[most] : null;
    }
}
