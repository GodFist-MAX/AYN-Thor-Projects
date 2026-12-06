package dev.anideck.app;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloaded subtitle files (ASS/SSA, SubRip, WebVTT) as Matroska text tracks, and which of a source's tracks
 * to show by default: the one in the subtitle language that has all the dialogue, not a signs-only track.
 */
final class SubText {
    private static final Pattern TIME = Pattern.compile("(?:(\\d+):)?(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})");
    private static final Pattern PARTIAL = Pattern.compile("(?i).*\\b(forced|signs?|songs?)\\b.*");
    private static final String ASS_FORMAT = "Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text";
    private static Map<String, String> languageNames;

    private SubText() {
    }

    /** The cues of a subtitle file, or null when it isn't one of the formats above or has no lines. */
    static Mkv.TextTrack read(byte[] data) {
        String text = decode(data);
        String head = text.trim();
        Mkv.TextTrack t;
        if (head.startsWith("WEBVTT")) t = cues(text, true);
        else if (head.startsWith("[Script Info]") || head.contains("[V4+ Styles]") || head.contains("[V4 Styles]")) t = ass(text);
        else if (text.contains("-->")) t = cues(text, false);
        else return null;
        return t.cues.isEmpty() ? null : t;
    }

    /** Text from a subtitle file: UTF-8 or UTF-16 with a byte order mark, else UTF-8, else Windows-1252. */
    static String decode(byte[] d) {
        if (d.length >= 2 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xFE) return new String(d, 2, d.length - 2, StandardCharsets.UTF_16LE);
        if (d.length >= 2 && (d[0] & 0xFF) == 0xFE && (d[1] & 0xFF) == 0xFF) return new String(d, 2, d.length - 2, StandardCharsets.UTF_16BE);
        int off = d.length >= 3 && (d[0] & 0xFF) == 0xEF && (d[1] & 0xFF) == 0xBB && (d[2] & 0xFF) == 0xBF ? 3 : 0;
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(d, off, d.length - off)).toString();
        } catch (CharacterCodingException e) {
            return new String(d, off, d.length - off, Charset.forName("windows-1252"));
        }
    }

    // ---- ASS / SSA ----

    /**
     * S_TEXT/ASS: the header keeps [Script Info], the styles and the [Events] Format line; each Dialogue line
     * becomes "ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text" with its times on the block.
     */
    private static Mkv.TextTrack ass(String text) {
        StringBuilder head = new StringBuilder();
        String format = null;
        List<String> dialogue = new ArrayList<>();
        boolean keep = false, events = false;
        for (String raw : text.split("\r\n|\r|\n")) {
            String line = raw.trim();
            if (line.startsWith("[") && line.endsWith("]")) {
                String section = line.toLowerCase(Locale.ROOT);
                events = section.equals("[events]");
                // Embedded fonts and pictures, and editors' notes, aren't needed to show the lines.
                keep = !events && (section.equals("[script info]") || section.startsWith("[v4"));
                if (keep) head.append(head.length() > 0 ? "\n" : "").append(line).append('\n');
                continue;
            }
            if (events) {
                if (line.regionMatches(true, 0, "Format:", 0, 7)) format = line.substring(7).trim();
                else if (line.regionMatches(true, 0, "Dialogue:", 0, 9)) dialogue.add(line.substring(9).trim());
            } else if (keep && !line.isEmpty()) {
                head.append(line).append('\n');
            }
        }
        if (format == null || !format.toLowerCase(Locale.ROOT).contains("start")) format = ASS_FORMAT;
        head.append("\n[Events]\nFormat: ").append(format).append('\n');
        String[] names = format.split(",");
        for (int i = 0; i < names.length; i++) names[i] = names[i].trim().toLowerCase(Locale.ROOT);
        int start = indexOf(names, "start"), end = indexOf(names, "end"), textAt = indexOf(names, "text");
        if (textAt < 0) textAt = names.length - 1;
        Mkv.TextTrack t = new Mkv.TextTrack();
        t.codec = "S_TEXT/ASS";
        t.header = head.toString().getBytes(StandardCharsets.UTF_8);
        int order = 0;
        for (String d : dialogue) {
            String[] f = d.split(",", names.length);
            int readOrder = order++;
            if (f.length < names.length || start < 0 || end < 0) continue;
            long s = assTime(f[start]), e = assTime(f[end]);
            if (s < 0 || e <= s) continue;
            String block = readOrder + "," + number(field(f, names, "layer", "marked")) + "," + field(f, names, "style") + ","
                    + field(f, names, "name", "actor") + "," + number(field(f, names, "marginl")) + "," + number(field(f, names, "marginr"))
                    + "," + number(field(f, names, "marginv")) + "," + field(f, names, "effect") + "," + f[textAt];
            t.cues.add(new Mkv.Cue(s, e - s, block.getBytes(StandardCharsets.UTF_8)));
        }
        t.cues.sort(Comparator.comparingLong(c -> c.startUs));
        return t;
    }

    private static int indexOf(String[] names, String name) {
        for (int i = 0; i < names.length; i++) if (names[i].equals(name)) return i;
        return -1;
    }

    private static String field(String[] f, String[] names, String... wanted) {
        for (String w : wanted) {
            int i = indexOf(names, w);
            if (i >= 0 && i < f.length) return f[i].trim();
        }
        return "";
    }

    /** A layer or margin; SSA writes the layer as "Marked=0". */
    private static String number(String s) {
        String v = s.startsWith("Marked=") ? s.substring(7) : s;
        return v.matches("-?\\d+") ? v : "0";
    }

    /** "0:01:02.34" in microseconds, or -1. */
    private static long assTime(String s) {
        String[] p = s.trim().split(":");
        if (p.length != 3) return -1;
        try {
            double sec = (Long.parseLong(p[0].trim()) * 60 + Long.parseLong(p[1].trim())) * 60 + Double.parseDouble(p[2].trim());
            return sec < 0 ? -1 : Math.round(sec * 1_000_000);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---- SubRip / WebVTT ----

    /** S_TEXT/UTF8: each cue's lines; WebVTT's settings and markup other than i, b and u are dropped. */
    private static Mkv.TextTrack cues(String text, boolean vtt) {
        Mkv.TextTrack t = new Mkv.TextTrack();
        t.codec = "S_TEXT/UTF8";
        String[] lines = text.split("\r\n|\r|\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].contains("-->")) continue;
            long[] span = span(lines[i]);
            List<String> body = new ArrayList<>();
            int j = i + 1;
            for (; j < lines.length && !lines[j].trim().isEmpty() && !lines[j].contains("-->"); j++) body.add(lines[j].trim());
            // A cue number that ran into the next cue without a blank line.
            if (j < lines.length && lines[j].contains("-->") && !body.isEmpty() && body.get(body.size() - 1).matches("\\d+")) {
                body.remove(body.size() - 1);
            }
            i = j - 1;
            if (span == null) continue;
            StringBuilder b = new StringBuilder();
            for (String l : body) {
                String s = vtt ? vttText(l) : l;
                if (s.isEmpty()) continue;
                if (b.length() > 0) b.append('\n');
                b.append(s);
            }
            if (b.length() > 0) t.cues.add(new Mkv.Cue(span[0], span[1] - span[0], b.toString().getBytes(StandardCharsets.UTF_8)));
        }
        t.cues.sort(Comparator.comparingLong(c -> c.startUs));
        return t;
    }

    /** {start, end} in microseconds from "00:01:02,345 --> 00:01:04,000", or null. */
    private static long[] span(String line) {
        int arrow = line.indexOf("-->");
        long s = cueTime(line.substring(0, arrow)), e = cueTime(line.substring(arrow + 3));
        return s < 0 || e <= s ? null : new long[] {s, e};
    }

    private static long cueTime(String s) {
        Matcher m = TIME.matcher(s);
        if (!m.find()) return -1;
        long h = m.group(1) == null ? 0 : Long.parseLong(m.group(1));
        String frac = m.group(4);
        long ms = Long.parseLong(frac) * (frac.length() == 1 ? 100 : frac.length() == 2 ? 10 : 1);
        return ((h * 60 + Long.parseLong(m.group(2))) * 60 + Long.parseLong(m.group(3))) * 1_000_000 + ms * 1000;
    }

    private static String vttText(String s) {
        String t = s.replaceAll("<(/?)([ibu])(\\.[^>]*)?>", "<$1$2>").replaceAll("<(?!/?[ibu]>)[^>]*>", "");
        return t.replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", "\u00A0").replace("&lrm;", "\u200E")
                .replace("&rlm;", "\u200F").replace("&amp;", "&").trim();
    }

    // ---- languages ----

    /** The ISO 639-2 code Matroska wants for a track label like "English", "English - Forced", "en-US" or "spa"; "und" when unknown. */
    static String language(String label) {
        String c = code(label);
        if (c == null) return "und";
        String l = iso3(c);
        return l.length() == 3 ? l : "und";
    }

    /** Whether a track label is in a language (a code such as "en"). */
    static boolean speaks(String label, String want) {
        String c = code(label);
        return c != null && want != null && !want.isEmpty() && iso3(c).equals(iso3(want));
    }

    /** Forced, signs or songs: a track with only some of the lines. */
    static boolean partial(String label) {
        return label != null && PARTIAL.matcher(label).matches();
    }

    /** The track to show by default: the first in the language with all the dialogue, else the first in it; -1 for none. */
    static int pick(List<String> labels, String want) {
        int some = -1;
        for (int i = 0; i < labels.size(); i++) {
            if (!speaks(labels.get(i), want)) continue;
            if (!partial(labels.get(i))) return i;
            if (some < 0) some = i;
        }
        return some;
    }

    /** Track indexes with the default pick first, the rest in the source's order. */
    static List<Integer> order(List<String> labels, String want) {
        int first = pick(labels, want);
        List<Integer> out = new ArrayList<>();
        if (first >= 0) out.add(first);
        for (int i = 0; i < labels.size(); i++) if (i != first) out.add(i);
        return out;
    }

    /** A language code from a label: "English - Forced" gives "en", "es-419" gives "es"; null when it names none. */
    static String code(String label) {
        String n = label == null ? "" : label.toLowerCase(Locale.ROOT).trim();
        if (n.isEmpty()) return null;
        if (n.matches("[a-z]{2,3}([-_][a-z0-9]{2,8})*")) return n.split("[-_]")[0];
        String best = null;
        int bestLen = 0;
        for (Map.Entry<String, String> e : names().entrySet()) {
            String name = e.getKey();
            if (name.length() > bestLen && n.startsWith(name) && (n.length() == name.length() || !Character.isLetter(n.charAt(name.length())))) {
                best = e.getValue();
                bestLen = name.length();
            }
        }
        return best;
    }

    private static String iso3(String code) {
        try {
            return Locale.forLanguageTag(code.replace('_', '-')).getISO3Language();
        } catch (MissingResourceException e) {
            return code;
        }
    }

    /** English language names ("english", "spanish") to their codes. */
    private static synchronized Map<String, String> names() {
        if (languageNames == null) {
            Map<String, String> m = new HashMap<>();
            for (Locale l : Locale.getAvailableLocales()) {
                String code = l.getLanguage(), name = l.getDisplayLanguage(Locale.ENGLISH).toLowerCase(Locale.ROOT);
                if (!code.isEmpty() && !name.isEmpty() && !name.equals(code)) m.putIfAbsent(name, code);
            }
            languageNames = m;
        }
        return languageNames;
    }
}
