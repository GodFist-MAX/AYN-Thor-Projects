package dev.crosswave.launcher;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;

/**
 * Text subtitles for the native player: the file's subtitle tracks, the chosen track's ASS/SSA script
 * (canvas size and styles) and its lines by time. SubRip, WebVTT and MP4 text become ASS lines in a plain
 * style, so SubtitleRenderer draws them all the same way. Plain Java, so it can be tested off the device.
 */
final class Subs {
    private Subs() {
    }

    /** A text subtitle track of the file: FFmpeg's stream index, codec name and tags, and the ASS header. */
    static final class Track {
        final int stream;
        final String codec, lang, title;
        final boolean isDefault, forced;
        final byte[] header;

        Track(int stream, String codec, String lang, String title, boolean isDefault, boolean forced, byte[] header) {
            this.stream = stream;
            this.codec = codec == null ? "" : codec;
            this.lang = lang == null ? "" : lang;
            this.title = title == null ? "" : title.trim();
            this.isDefault = isDefault;
            this.forced = forced;
            this.header = header;
        }

        /** Like "English · TokuSHOUTsu", or just "Japanese closed captions" when the title names the language. */
        String label() {
            String l = language(lang), s;
            if (title.isEmpty()) s = l.isEmpty() ? "Track " + stream : l;
            else if (l.isEmpty() || title.toLowerCase(Locale.ROOT).contains(l.toLowerCase(Locale.ROOT))) s = title;
            else s = l + " · " + title;
            return forced ? s + " (Forced)" : s;
        }

        /** What choosing this track carries over to the next video: its language and title. */
        String key() {
            return iso3(lang) + "|" + title;
        }
    }

    static String language(String code) {
        if (code == null || code.isEmpty() || code.equalsIgnoreCase("und")) return "";
        String d = locale(code).getDisplayLanguage();
        return d.isEmpty() || d.equalsIgnoreCase(code) ? code.toUpperCase(Locale.ROOT) : d;
    }

    static String iso3(String code) {
        if (code == null || code.isEmpty()) return "";
        try {
            return locale(code).getISO3Language();
        } catch (MissingResourceException e) {
            return code.toLowerCase(Locale.ROOT);
        }
    }

    private static Locale locale(String code) {
        return code.indexOf('-') > 0 ? Locale.forLanguageTag(code) : new Locale(code);
    }

    /**
     * The track to show: the choice carried over from the last video when this file has it ("off" for none),
     * else a forced or default track, preferring the device's language. -1 for none.
     */
    static int pick(List<Track> tracks, String choice) {
        if ("off".equals(choice)) return -1;
        if (choice != null) {
            String lang = choice.substring(0, Math.max(0, choice.indexOf('|')));
            Track same = null;
            for (Track t : tracks) {
                if (t.key().equals(choice)) return t.stream;
                if (same == null && !lang.isEmpty() && iso3(t.lang).equals(lang)) same = t;
            }
            if (same != null) return same.stream;
        }
        String mine = iso3(Locale.getDefault().getLanguage());
        int best = -1, bestScore = 0;
        for (Track t : tracks) {
            int score = (t.forced ? 8 : 0) + (t.isDefault ? 4 : 0);
            if (score == 0) continue;
            if (iso3(t.lang).equals(mine)) score += 2;
            if (score > bestScore) {
                best = t.stream;
                bestScore = score;
            }
        }
        return best;
    }

    static Track find(List<Track> tracks, int stream) {
        for (Track t : tracks) if (t.stream == stream) return t;
        return null;
    }

    /** An ASS style. Colors are ARGB. */
    static final class Style {
        String name = "Default", font = "Arial";
        float size = 20;
        int primary = 0xFFFFFFFF, secondary = 0xFFFF0000, outline = 0xFF000000, back = 0xFF000000;
        boolean bold, italic, underline, strike;
        float scaleX = 100, scaleY = 100, spacing, angle;
        int borderStyle = 1;
        float outlineW = 2, shadow = 2;
        int align = 2;
        int marginL = 10, marginR = 10, marginV = 10;
    }

    /** One subtitle line. Times are in microseconds; margins of 0 mean the style's. */
    static final class Event {
        final long start, end;
        final int layer, order;
        final Style style;
        final int marginL, marginR, marginV;
        /** ASS text: override blocks in braces, \N line breaks. */
        final String text;

        Event(long start, long end, int layer, int order, Style style, int marginL, int marginR, int marginV, String text) {
            this.start = start;
            this.end = end;
            this.layer = layer;
            this.order = order;
            this.style = style;
            this.marginL = marginL;
            this.marginR = marginR;
            this.marginV = marginV;
            this.text = text;
        }
    }

    /** A track's script: canvas size, wrapping and styles. SubRip and the other plain formats get one plain style on a 1920x1080 canvas. */
    static final class Script {
        final String codec;
        final boolean ass;
        int resX, resY, wrap;
        boolean scaledBorder;
        private final Map<String, Style> styles = new HashMap<>(), lower = new HashMap<>();
        private Style first;

        private Script(String codec) {
            this.codec = codec;
            ass = codec.equals("ass") || codec.equals("ssa");
        }

        static Script of(Track t) {
            if (t == null) return null;
            Script s = new Script(t.codec);
            if (s.ass && t.header != null) {
                s.read(new String(t.header, StandardCharsets.UTF_8));
            } else {
                s.resX = 1920;
                s.resY = 1080;
                s.scaledBorder = true;
                s.add(plainStyle());
            }
            // Missing canvas sizes, as libass fills them in.
            if (s.resX <= 0 && s.resY <= 0) {
                s.resX = 384;
                s.resY = 288;
            } else if (s.resY <= 0) {
                s.resY = s.resX == 1280 ? 1024 : Math.max(1, s.resX * 3 / 4);
            } else if (s.resX <= 0) {
                s.resX = s.resY == 1024 ? 1280 : Math.max(1, s.resY * 4 / 3);
            }
            if (s.first == null) s.add(new Style());
            return s;
        }

        private static Style plainStyle() {
            Style s = new Style();
            s.font = "sans-serif";
            s.size = 64;
            s.outlineW = 3.5f;
            s.shadow = 1.5f;
            s.back = 0xA0000000;
            s.marginL = s.marginR = 96;
            s.marginV = 54;
            return s;
        }

        private void add(Style st) {
            if (first == null) first = st;
            styles.put(st.name, st);
            lower.put(st.name.toLowerCase(Locale.ROOT), st);
        }

        Style style(String name) {
            Style s = null;
            if (name != null) {
                String n = name.trim();
                if (n.startsWith("*")) n = n.substring(1);
                s = styles.get(n);
                if (s == null) s = lower.get(n.toLowerCase(Locale.ROOT));
            }
            if (s == null) s = styles.get("Default");
            return s != null ? s : first;
        }

        private void read(String text) {
            String section = "";
            String[] format = null;
            boolean v4plus = true;
            for (String raw : text.split("\r?\n")) {
                String line = raw.trim();
                if (!line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                if (line.isEmpty() || line.startsWith(";")) continue;
                if (line.startsWith("[")) {
                    section = line.toLowerCase(Locale.ROOT);
                    format = null;
                    v4plus = !section.equals("[v4 styles]");
                    continue;
                }
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT), val = line.substring(colon + 1).trim();
                if (section.equals("[script info]")) {
                    switch (key) {
                        case "playresx": resX = num(val); break;
                        case "playresy": resY = num(val); break;
                        case "wrapstyle": wrap = Math.max(0, Math.min(3, num(val))); break;
                        case "scaledborderandshadow": scaledBorder = val.equalsIgnoreCase("yes") || val.equals("1"); break;
                        default: break;
                    }
                } else if (section.startsWith("[v4")) {
                    if (key.equals("format")) {
                        format = val.split(",");
                        for (int i = 0; i < format.length; i++) format[i] = format[i].trim().toLowerCase(Locale.ROOT);
                    } else if (key.equals("style") && format != null) {
                        add(style(format, split(val, format.length), v4plus));
                    }
                }
            }
        }

        private static Style style(String[] format, String[] f, boolean v4plus) {
            Style st = new Style();
            for (int i = 0; i < format.length && i < f.length; i++) {
                String v = f[i].trim();
                switch (format[i]) {
                    case "name": st.name = v; break;
                    case "fontname": st.font = v; break;
                    case "fontsize": st.size = flt(v, st.size); break;
                    case "primarycolour": st.primary = color(v, st.primary); break;
                    case "secondarycolour": st.secondary = color(v, st.secondary); break;
                    case "outlinecolour": case "tertiarycolour": st.outline = color(v, st.outline); break;
                    case "backcolour": st.back = color(v, st.back); break;
                    case "bold": st.bold = bold(v); break;
                    case "italic": st.italic = num(v) != 0; break;
                    case "underline": st.underline = num(v) != 0; break;
                    case "strikeout": st.strike = num(v) != 0; break;
                    case "scalex": st.scaleX = flt(v, 100); break;
                    case "scaley": st.scaleY = flt(v, 100); break;
                    case "spacing": st.spacing = flt(v, 0); break;
                    case "angle": st.angle = flt(v, 0); break;
                    case "borderstyle": st.borderStyle = num(v); break;
                    case "outline": st.outlineW = Math.max(0, flt(v, 2)); break;
                    case "shadow": st.shadow = Math.max(0, flt(v, 2)); break;
                    case "alignment": {
                        int a = num(v);
                        st.align = v4plus ? (a >= 1 && a <= 9 ? a : 2) : fromLegacy(a);
                        break;
                    }
                    case "marginl": st.marginL = num(v); break;
                    case "marginr": st.marginR = num(v); break;
                    case "marginv": st.marginV = num(v); break;
                    default: break;
                }
            }
            return st;
        }

        /** A line from one packet: Matroska's ASS block ("ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text") or plain text. */
        Event event(long start, long dur, byte[] b, int off, int len) {
            long end = dur > 0 ? start + dur : start + 4_000_000L;
            if (codec.equals("mov_text")) {
                if (len < 2) return null;
                int n = Math.min(len - 2, ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF));
                return plain(start, end, new String(b, off + 2, n, StandardCharsets.UTF_8));
            }
            String s = new String(b, off, len, StandardCharsets.UTF_8);
            if (!ass) return plain(start, end, s);
            if (s.startsWith("Dialogue:")) {
                // Older muxers kept whole script lines: Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text.
                String[] f = split(s.substring(9).trim(), 10);
                if (f.length < 10) return null;
                return new Event(start, end, num(f[0]), -1, style(f[3]), num(f[5]), num(f[6]), num(f[7]), f[9]);
            }
            String[] f = split(s, 9);
            if (f.length < 9) return plain(start, end, s);
            return new Event(start, end, num(f[1]), num(f[0]), style(f[2]), num(f[4]), num(f[5]), num(f[6]), f[8]);
        }

        private Event plain(long start, long end, String s) {
            String t = markup(s);
            return t.trim().isEmpty() ? null : new Event(start, end, 0, -1, first, 0, 0, 0, t);
        }
    }

    /** SubRip/WebVTT text to ASS text: <i> <b> <u> <s> and <font color> become override tags; other tags are dropped. */
    static String markup(String s) {
        String t = s.replace("\r\n", "\n").replace('\r', '\n').trim();
        StringBuilder b = new StringBuilder(t.length() + 16);
        for (int i = 0; i < t.length(); ) {
            char ch = t.charAt(i);
            if (ch == '<') {
                int close = t.indexOf('>', i);
                if (close > i) {
                    b.append(htmlTag(t.substring(i + 1, close).trim().toLowerCase(Locale.ROOT)));
                    i = close + 1;
                    continue;
                }
            } else if (ch == '&') {
                int semi = t.indexOf(';', i);
                if (semi > i && semi - i <= 6) {
                    String e = t.substring(i + 1, semi);
                    String r = e.equals("amp") ? "&" : e.equals("lt") ? "<" : e.equals("gt") ? ">"
                            : e.equals("nbsp") ? "\\h" : e.equals("lrm") || e.equals("rlm") ? "" : null;
                    if (r != null) {
                        b.append(r);
                        i = semi + 1;
                        continue;
                    }
                }
            } else if (ch == '\n') {
                b.append("\\N");
                i++;
                continue;
            }
            b.append(ch);
            i++;
        }
        return b.toString();
    }

    private static String htmlTag(String tag) {
        switch (tag) {
            case "i": return "{\\i1}";
            case "/i": return "{\\i0}";
            case "b": return "{\\b1}";
            case "/b": return "{\\b0}";
            case "u": return "{\\u1}";
            case "/u": return "{\\u0}";
            case "s": return "{\\s1}";
            case "/s": return "{\\s0}";
            case "/font": return "{\\c}";
            default: break;
        }
        if (tag.startsWith("font")) {
            int at = tag.indexOf("color");
            if (at >= 0) {
                String v = tag.substring(at + 5).replaceAll("^[\\s=\"']+", "");
                int end = 0;
                while (end < v.length() && (Character.isLetterOrDigit(v.charAt(end)) || v.charAt(end) == '#')) end++;
                int rgb = htmlColor(v.substring(0, end));
                if (rgb >= 0) return String.format(Locale.ROOT, "{\\c&H%02X%02X%02X&}", rgb & 0xFF, (rgb >> 8) & 0xFF, (rgb >> 16) & 0xFF);
            }
        }
        return "";
    }

    private static int htmlColor(String v) {
        if (v.startsWith("#")) v = v.substring(1);
        try {
            if (v.length() == 6) return Integer.parseInt(v, 16);
            if (v.length() == 3) {
                int r = Integer.parseInt(v.substring(0, 1), 16), g = Integer.parseInt(v.substring(1, 2), 16), b = Integer.parseInt(v.substring(2, 3), 16);
                return (r * 17 << 16) | (g * 17 << 8) | b * 17;
            }
        } catch (NumberFormatException ignored) {
        }
        switch (v) {
            case "white": return 0xFFFFFF;
            case "yellow": return 0xFFFF00;
            case "red": return 0xFF0000;
            case "green": case "lime": return 0x00FF00;
            case "blue": return 0x0000FF;
            case "cyan": case "aqua": return 0x00FFFF;
            case "magenta": case "fuchsia": return 0xFF00FF;
            case "black": return 0x000000;
            case "gray": case "grey": return 0x808080;
            default: return -1;
        }
    }

    /** SSA v4 alignment (1-3 bottom, +4 top, +8 middle) to the numpad layout ASS uses. */
    static int fromLegacy(int a) {
        int h = a & 3;
        if (h == 0) h = 2;
        int v = (a & 4) != 0 ? 2 : (a & 8) != 0 ? 1 : 0;
        return h + 3 * v;
    }

    /** "&HAABBGGRR" (alpha 00 is opaque), or a decimal number as SSA writes them, to ARGB. */
    static int color(String v, int def) {
        long n = hexOrNumber(v);
        if (n < 0) return def;
        int a = 255 - (int) ((n >>> 24) & 0xFF);
        return (a << 24) | (int) ((n & 0xFF) << 16) | (int) (n & 0xFF00) | (int) ((n >> 16) & 0xFF);
    }

    /** An override color "&HBBGGRR&" as 0xRRGGBB, or -1. */
    static int rgb(String v) {
        long n = hexOrNumber(v);
        if (n < 0) return -1;
        return (int) (((n & 0xFF) << 16) | (n & 0xFF00) | ((n >> 16) & 0xFF));
    }

    /** An override alpha "&HAA&" as opacity 0-255, or -1. */
    static int alpha(String v) {
        long n = hexOrNumber(v);
        return n < 0 ? -1 : 255 - (int) (n & 0xFF);
    }

    private static long hexOrNumber(String v) {
        String s = v.trim();
        boolean hex = false;
        if (s.startsWith("&")) s = s.substring(1);
        if (s.startsWith("H") || s.startsWith("h")) {
            s = s.substring(1);
            hex = true;
        } else if (s.startsWith("0x") || s.startsWith("0X")) {
            s = s.substring(2);
            hex = true;
        }
        int end = 0;
        while (end < s.length() && (hex ? Character.digit(s.charAt(end), 16) >= 0 : Character.isDigit(s.charAt(end)) || (end == 0 && s.charAt(0) == '-'))) end++;
        if (end == 0) return -1;
        try {
            long n = Long.parseLong(s.substring(0, end), hex ? 16 : 10);
            return n & 0xFFFFFFFFL;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static boolean bold(String v) {
        int n = num(v);
        return n == 1 || n == -1 || n >= 600;
    }

    /** Splits on commas into at most n fields; the last keeps any further commas. */
    static String[] split(String s, int n) {
        String[] out = new String[n];
        int at = 0, k = 0;
        while (k < n - 1) {
            int c = s.indexOf(',', at);
            if (c < 0) break;
            out[k++] = s.substring(at, c);
            at = c + 1;
        }
        out[k++] = s.substring(at);
        return k == n ? out : Arrays.copyOf(out, k);
    }

    /** A leading integer, ignoring spaces and any fraction; 0 when there is none. */
    static int num(String v) {
        return (int) flt(v, 0);
    }

    static float flt(String v, float def) {
        String s = v.trim();
        int end = 0;
        boolean dot = false;
        while (end < s.length()) {
            char ch = s.charAt(end);
            if (Character.isDigit(ch) || (end == 0 && (ch == '-' || ch == '+'))) end++;
            else if (ch == '.' && !dot) {
                dot = true;
                end++;
            } else break;
        }
        try {
            return end == 0 ? def : Float.parseFloat(s.substring(0, end));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /**
     * The chosen track's lines read so far, by start time. The sound thread adds them as it reads the file and
     * keeps them across seeks; the screen asks for the ones showing at a moment.
     */
    static final class Store {
        private static final Comparator<Event> DRAW_ORDER = (a, b) -> a.layer != b.layer ? Integer.compare(a.layer, b.layer)
                : a.start != b.start ? Long.compare(a.start, b.start) : Integer.compare(a.order, b.order);
        private final ArrayList<Event> events = new ArrayList<>();
        private Script script;
        private int stream = -1;
        private long longest;

        /** Starts over for a track (null for none). */
        synchronized void reset(Track t) {
            events.clear();
            script = Script.of(t);
            stream = t == null ? -1 : t.stream;
            longest = 0;
        }

        synchronized int stream() {
            return stream;
        }

        synchronized Script script() {
            return script;
        }

        synchronized int size() {
            return events.size();
        }

        /** Packets from FfAudio.takeSubs() for a stream; ignored unless it's this store's track. */
        synchronized void add(int from, byte[] records) {
            if (records == null || script == null || from != stream) return;
            ByteBuffer b = ByteBuffer.wrap(records).order(ByteOrder.nativeOrder());
            while (b.remaining() >= 20) {
                long start = b.getLong(), dur = b.getLong();
                int n = b.getInt();
                if (n < 0 || n > b.remaining()) break;
                Event e = script.event(start, dur, records, b.position(), n);
                b.position(b.position() + n);
                if (e != null && e.end > e.start) insert(e);
            }
        }

        private void insert(Event e) {
            int i = after(e.start);
            for (int k = i - 1; k >= 0 && events.get(k).start == e.start; k--) {
                Event o = events.get(k);
                if (o.order == e.order && o.text.equals(e.text)) return;
            }
            events.add(i, e);
            longest = Math.max(longest, e.end - e.start);
        }

        /** The index of the first line starting after t. */
        private int after(long t) {
            int lo = 0, hi = events.size();
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (events.get(mid).start <= t) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }

        /** The lines showing at t (us), in drawing order: layer, then start, then read order. */
        synchronized void at(long t, List<Event> out) {
            out.clear();
            for (int k = after(t) - 1; k >= 0; k--) {
                Event e = events.get(k);
                if (e.start < t - longest) break;
                if (e.end > t) out.add(e);
            }
            if (out.size() > 1) out.sort(DRAW_ORDER);
        }
    }
}
