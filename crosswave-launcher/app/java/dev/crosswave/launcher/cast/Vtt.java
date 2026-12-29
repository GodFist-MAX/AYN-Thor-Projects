package dev.crosswave.launcher.cast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Subtitles as WebVTT, the only text format the Default Media Receiver shows. Lines keep italics, bold and underline,
 * and ASS lines placed in the top half of the picture show at the top. Karaoke effects and drawings are left out, and
 * a sign drawn again on every frame (motion tracking) or on several layers becomes one cue.
 */
public final class Vtt {
    /** What an ASS track's header says about where its lines go: its height and the styles aligned to the top. */
    public static final class AssInfo {
        int playResY = 288;
        final Set<String> topStyles = new HashSet<>();

        public static AssInfo parse(String header) {
            AssInfo a = new AssInfo();
            if (header == null) return a;
            int resX = 0, resY = 0, alignAt = -1;
            boolean legacy = false;
            for (String raw : header.split("\r?\n")) {
                String l = raw.trim();
                if (l.startsWith("[")) {
                    legacy = l.equalsIgnoreCase("[V4 Styles]");
                    alignAt = -1;
                    continue;
                }
                int colon = l.indexOf(':');
                if (colon < 0) continue;
                String k = l.substring(0, colon).trim(), v = l.substring(colon + 1).trim();
                if (k.equalsIgnoreCase("PlayResX")) {
                    resX = number(v);
                } else if (k.equalsIgnoreCase("PlayResY")) {
                    resY = number(v);
                } else if (k.equalsIgnoreCase("Format")) {
                    String[] cols = v.split(",");
                    for (int i = 0; i < cols.length; i++) if (cols[i].trim().equalsIgnoreCase("Alignment")) alignAt = i;
                } else if (k.equalsIgnoreCase("Style") && alignAt >= 0) {
                    String[] f = v.split(",");
                    if (f.length <= alignAt) continue;
                    int al = number(f[alignAt].trim());
                    // SSA numbers its top row 5-7; ASS uses the keypad, 7-9.
                    if (legacy ? al >= 5 && al <= 7 : al >= 7) a.topStyles.add(f[0].trim());
                }
            }
            a.playResY = resY > 0 ? resY : resX > 0 ? resX * 3 / 4 : 288;
            return a;
        }
    }

    private static final class Cue {
        final long start;
        long end;
        final String text, settings;
        /** Its height on the picture, so lines shown together keep their order from the top. */
        final double y;

        Cue(long start, long end, String text, String settings, double y) {
            this.start = start;
            this.end = end;
            this.text = text;
            this.settings = settings;
            this.y = y;
        }
    }

    // Android's regex engine (ICU) wants a literal } escaped, unlike desktop Java's.
    private static final Pattern ASS_TAG = Pattern.compile("\\\\([ibu])([01])"), DRAWING = Pattern.compile("\\\\p[1-9]"),
            KEEP = Pattern.compile("(?i)</?(i|b|u)>"), BRACES = Pattern.compile("\\{\\\\[^\\}]*\\}"),
            BLANK_LINES = Pattern.compile("\n{2,}"), EMPTY_TAG = Pattern.compile("<([ibu])></\\1>"),
            MARKUP = Pattern.compile("</?[ibu]>"), AN = Pattern.compile("\\\\an([1-9])"),
            POS = Pattern.compile("\\\\(?:pos|move)\\(\\s*[-\\d.]+\\s*,\\s*([-\\d.]+)");
    /** Repeats of a line this close after it are the same cue. */
    private static final long JOIN_MS = 100;
    private static final String TOP = "line:8%";

    private final List<Cue> cues = new ArrayList<>();
    private final Map<String, Cue> latest = new HashMap<>();

    public void add(long startMs, long endMs, String text) {
        add(startMs, endMs, text, "", Double.MAX_VALUE);
    }

    /** One ASS event as Matroska keeps it: ReadOrder, Layer, Style, Name, MarginL, MarginR, MarginV, Effect, Text. */
    public void addAss(long startMs, long endMs, String event, AssInfo info) {
        String[] f = new String[9];
        int at = 0;
        for (int i = 0; i < 8; i++) {
            int c = event.indexOf(',', at);
            if (c < 0) return;
            f[i] = event.substring(at, c);
            at = c + 1;
        }
        f[8] = event.substring(at);
        // Karaoke templates and other generated effects say so in Effect ("fx"); their pieces aren't lines.
        if (!f[7].trim().isEmpty()) return;
        String text = f[8], shown = ass(text);
        if (shown.isEmpty()) return;
        String tags = tags(text);
        Matcher pos = POS.matcher(tags), an = AN.matcher(tags);
        boolean placed = pos.find(), top;
        String plainText = MARKUP.matcher(shown).replaceAll("").trim();
        // A placed syllable or letter is a karaoke piece the template didn't mark.
        if (placed && plainText.length() <= 2 || noise(plainText)) return;
        if (info == null) info = new AssInfo();
        double y;
        if (placed) {
            y = parse(pos.group(1));
            top = y < info.playResY * 0.45;
        } else {
            if (an.find()) {
                top = an.group(1).charAt(0) >= '7';
            } else {
                String style = f[2].trim();
                top = info.topStyles.contains(style.startsWith("*") ? style.substring(1) : style);
            }
            y = top ? 0 : info.playResY;
        }
        add(startMs, endMs, shown, top ? TOP : "", y);
    }

    private void add(long startMs, long endMs, String text, String settings, double y) {
        if (text == null) return;
        String t = BLANK_LINES.matcher(text).replaceAll("\n").trim();
        if (t.isEmpty() || endMs <= startMs) return;
        String key = settings + '\n' + t;
        Cue last = latest.get(key);
        if (last != null && startMs >= last.start && startMs <= last.end + JOIN_MS) {
            last.end = Math.max(last.end, endMs);
            return;
        }
        Cue c = new Cue(startMs, endMs, t, settings, y);
        cues.add(c);
        latest.put(key, c);
    }

    public boolean isEmpty() {
        return cues.isEmpty();
    }

    @Override public String toString() {
        List<Cue> sorted = new ArrayList<>(cues);
        sorted.sort((p, q) -> p.start != q.start ? Long.compare(p.start, q.start) : Double.compare(p.y, q.y));
        StringBuilder b = new StringBuilder("WEBVTT\n\n");
        for (Cue c : sorted) {
            b.append(time(c.start)).append(" --> ").append(time(c.end));
            if (!c.settings.isEmpty()) b.append(' ').append(c.settings);
            b.append('\n').append(c.text).append("\n\n");
        }
        return b.toString();
    }

    /** An ASS line's text (the part after its last field): \N breaks lines, {\i1}…{\i0} becomes <i>…</i>. */
    public static String ass(String text) {
        StringBuilder o = new StringBuilder();
        boolean[] on = new boolean[3]; // i, b, u
        int k = 0, n = text.length();
        while (k < n) {
            char c = text.charAt(k);
            if (c == '{') {
                int e = text.indexOf('}', k);
                if (e < 0) break;
                String tags = text.substring(k + 1, e);
                if (DRAWING.matcher(tags).find()) return "";
                if (tags.contains("\\r")) closeAll(o, on);
                Matcher m = ASS_TAG.matcher(tags);
                while (m.find()) {
                    int which = "ibu".indexOf(m.group(1));
                    boolean want = "1".equals(m.group(2));
                    if (want == on[which]) continue;
                    on[which] = want;
                    o.append(want ? "<" : "</").append("ibu".charAt(which)).append('>');
                }
                k = e + 1;
                continue;
            }
            if (c == '\\' && k + 1 < n) {
                char d = text.charAt(k + 1);
                if (d == 'N' || d == 'n') {
                    o.append('\n');
                    k += 2;
                    continue;
                }
                if (d == 'h') {
                    o.append(' ');
                    k += 2;
                    continue;
                }
            }
            escape(o, c);
            k++;
        }
        closeAll(o, on);
        return EMPTY_TAG.matcher(o).replaceAll("");
    }

    /** SubRip or WebVTT text: <i>, <b> and <u> stay, other markup is escaped. */
    public static String plain(String text) {
        StringBuilder o = new StringBuilder();
        Matcher m = KEEP.matcher(text);
        int at = 0;
        while (m.find()) {
            for (int i = at; i < m.start(); i++) escape(o, text.charAt(i));
            o.append(m.group().toLowerCase(Locale.ROOT));
            at = m.end();
        }
        for (int i = at; i < text.length(); i++) escape(o, text.charAt(i));
        return BRACES.matcher(o).replaceAll("");
    }

    /** One random-looking run of letters and digits: texture fonts draw grain or patterns with such text. */
    private static boolean noise(String s) {
        if (s.length() < 8) return false;
        boolean digit = false, upper = false, lower = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) return false;
            if (Character.isDigit(c)) digit = true;
            else if (Character.isUpperCase(c)) upper = true;
            else if (Character.isLowerCase(c)) lower = true;
        }
        return digit && upper && lower;
    }

    /** The override blocks of an ASS line, run together. */
    private static String tags(String text) {
        StringBuilder t = new StringBuilder();
        int k = 0;
        while ((k = text.indexOf('{', k)) >= 0) {
            int e = text.indexOf('}', k);
            if (e < 0) break;
            t.append(text, k + 1, e);
            k = e + 1;
        }
        return t.toString();
    }

    private static void closeAll(StringBuilder o, boolean[] on) {
        for (int i = 2; i >= 0; i--) if (on[i]) {
            o.append("</").append("ibu".charAt(i)).append('>');
            on[i] = false;
        }
    }

    private static void escape(StringBuilder o, char c) {
        if (c == '&') o.append("&amp;");
        else if (c == '<') o.append("&lt;");
        else if (c == '>') o.append("&gt;");
        else if (c != '\r') o.append(c);
    }

    private static int number(String s) {
        try {
            return (int) Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double parse(String s) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String time(long ms) {
        long h = ms / 3600000, m = ms / 60000 % 60, s = ms / 1000 % 60;
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", h, m, s, ms % 1000);
    }
}
