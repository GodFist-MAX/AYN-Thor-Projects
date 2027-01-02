package dev.thorfiles.view;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.Set;

/** The lines that belong to a film or a song, with their times. Reads SRT, WebVTT, ASS and SSA, and LRC for songs. */
public final class Subtitles {
    public static final int BOLD = 1, ITALIC = 2, UNDERLINE = 4;

    public static final class Cue {
        /** Milliseconds. */
        public final long from, to;
        public final String text;
        /** Four numbers for each part that looks different: start, end, style, and the color or 0 for the usual one. */
        public final int[] styles;
        /** Shown at the top of the picture, because something else is at the bottom. */
        public final boolean top;

        Cue(long from, long to, String text, int[] styles, boolean top) {
            this.from = from;
            this.to = to;
            this.text = text;
            this.styles = styles;
            this.top = top;
        }
    }

    /** Files that are larger than this are no subtitles. */
    public static final int MOST_BYTES = 20 << 20;
    private static final int MOST_CUES = 100_000, MOST_TEXT = 2000;
    private static final Set<String> ENDINGS = new HashSet<>(Arrays.asList("srt", "vtt", "ass", "ssa"));

    private final Cue[] cues;
    /** The latest end among all cues up to each one. */
    private final long[] ends;

    private Subtitles(List<Cue> all) {
        all.sort((a, b) -> Long.compare(a.from, b.from));
        cues = all.toArray(new Cue[0]);
        ends = new long[cues.length];
        for (int i = 0; i < cues.length; i++) ends[i] = Math.max(cues[i].to, i > 0 ? ends[i - 1] : 0);
    }

    public int count() {
        return cues.length;
    }

    public Cue get(int i) {
        return cues[i];
    }

    /** What is shown at a time, in the order of the file. */
    public List<Cue> at(long ms) {
        List<Cue> out = new ArrayList<>(2);
        for (int i = last(ms); i >= 0 && ends[i] > ms && out.size() < 8; i--) if (cues[i].to > ms) out.add(cues[i]);
        Collections.reverse(out);
        return out;
    }

    /** The last one that started at or before a time; -1 if there is none. */
    public int last(long ms) {
        int lo = 0, hi = cues.length;
        while (lo < hi) {
            int mid = lo + hi >>> 1;
            if (cues[mid].from <= ms) lo = mid + 1;
            else hi = mid;
        }
        return lo - 1;
    }

    // ---------- finding the file ----------

    public static boolean isSubtitle(String name) {
        return ENDINGS.contains(FilePath.ending(name));
    }

    /** A file next to a film, and what to call it in the list. */
    public static final class Match {
        public final FileItem file;
        public final String label;
        final int rank;

        Match(FileItem file, String label, int rank) {
            this.file = file;
            this.label = label;
            this.rank = rank;
        }
    }

    /**
     * The subtitles that belong to a film, the best ones first. beside is what is in the film's folder, inside what is in
     * a folder for subtitles there.
     */
    public static List<Match> match(String film, List<FileItem> beside, List<FileItem> inside, String language) {
        String stem = FilePath.stem(film).toLowerCase(Locale.ROOT);
        int films = 0;
        for (FileItem f : beside) if (!f.folder && FileKind.of(f.name) == FileKind.VIDEO) films++;
        List<Match> out = new ArrayList<>();
        for (int k = 0; k < 2; k++) {
            for (FileItem f : k == 0 ? beside : inside) {
                if (f.folder || !isSubtitle(f.name)) continue;
                String s = FilePath.stem(f.name), low = s.toLowerCase(Locale.ROOT);
                String rest;
                if (low.startsWith(stem)) rest = s.substring(stem.length());
                else if (k == 1 && films < 2) rest = s;
                else continue;
                if (!rest.isEmpty() && low.startsWith(stem) && Character.isLetterOrDigit(rest.charAt(0))) continue;
                String lang = null;
                boolean forced = false, deaf = false;
                for (String w : rest.split("[^\\p{L}\\p{N}]+")) {
                    String l = w.toLowerCase(Locale.ROOT);
                    if (l.equals("forced")) forced = true;
                    else if (l.equals("sdh") || l.equals("cc")) deaf = true;
                    else if (lang == null) lang = language(l);
                }
                String label = lang == null ? f.name : Locale.forLanguageTag(lang).getDisplayLanguage() + (forced ? " (forced)" : deaf ? " (with sounds)" : "") + " · " + FilePath.ending(f.name).toUpperCase(Locale.ROOT);
                int rank = rest.isEmpty() ? 0 : lang != null && lang.equals(language) ? 1 : lang == null ? 2 : 3;
                out.add(new Match(f, label, rank * 4 + (forced ? 2 : 0) + k));
            }
        }
        out.sort((a, b) -> a.rank != b.rank ? a.rank - b.rank : a.file.name.compareToIgnoreCase(b.file.name));
        return out;
    }

    /** Names of folders that hold subtitles. */
    public static boolean isFolder(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.equals("subs") || n.equals("sub") || n.equals("subtitles") || n.equals("subtitle");
    }

    private static Map<String, String> languages;

    /** "en" for en, eng and english; null if it is no language. */
    private static synchronized String language(String word) {
        if (languages == null) {
            languages = new HashMap<>();
            for (String code : Locale.getISOLanguages()) {
                if (code.length() != 2) continue;
                Locale l = new Locale(code);
                languages.put(code, code);
                try {
                    languages.putIfAbsent(l.getISO3Language(), code);
                } catch (MissingResourceException e) {
                    continue;
                }
                languages.putIfAbsent(l.getDisplayLanguage(Locale.ENGLISH).toLowerCase(Locale.ROOT), code);
            }
            String[] old = {"ger", "de", "fre", "fr", "dut", "nl", "cze", "cs", "chi", "zh", "gre", "el", "rum", "ro", "slo", "sk", "per", "fa", "ice", "is", "chs", "zh", "cht", "zh", "pob", "pt", "jp", "ja", "deutsch", "de", "vf", "fr"};
            for (int i = 0; i < old.length; i += 2) languages.put(old[i], old[i + 1]);
        }
        return word.length() < 2 ? null : languages.get(word);
    }

    // ---------- reading ----------

    /** Null if there is nothing to show in the text. */
    public static Subtitles parse(String text, String ending) {
        String[] lines = text.replace("\uFEFF", "").split("\r\n|\r|\n", -1);
        List<Cue> out;
        if (ending.equals("lrc")) out = lrc(lines);
        else if (ending.equals("ass") || ending.equals("ssa") || text.startsWith("[Script Info]")) out = ass(lines);
        else out = srt(lines);
        return out.isEmpty() ? null : new Subtitles(out);
    }

    /** SRT and WebVTT. What counts are the lines with an arrow between two times; everything else may be missing or wrong. */
    private static List<Cue> srt(String[] lines) {
        List<Cue> out = new ArrayList<>();
        long[] t = new long[2];
        int i = 0;
        while (i < lines.length && !times(lines[i], t)) i++;
        while (i < lines.length && out.size() < MOST_CUES) {
            long from = t[0], to = t[1];
            boolean top = lines[i].contains("line:0") || lines[i].matches(".*line:[0-3]?\\d%.*");
            int k = i + 1;
            while (k < lines.length && !times(lines[k], t)) k++;
            int end = k;
            // The number of the next one, or its name in WebVTT.
            if (k < lines.length && end - 1 > i && !lines[end - 1].trim().isEmpty() && (number(lines[end - 1]) || end - 2 > i && lines[end - 2].trim().isEmpty())) end--;
            while (end > i + 1 && lines[end - 1].trim().isEmpty()) end--;
            StringBuilder b = new StringBuilder();
            for (int n = i + 1; n < end && b.length() < MOST_TEXT * 4; n++) {
                String l = lines[n].trim();
                if (l.isEmpty()) continue;
                // Notes and styles of WebVTT stand alone between two empty lines.
                if (n > i + 1 && lines[n - 1].trim().isEmpty() && (l.startsWith("NOTE") || l.equals("STYLE") || l.equals("REGION"))) break;
                if (b.length() > 0) b.append('\n');
                b.append(l);
            }
            add(out, from, to, tags(b.toString(), top));
            i = k;
        }
        return out;
    }

    private static boolean number(String s) {
        s = s.trim();
        if (s.isEmpty() || s.length() > 9) return false;
        for (int i = 0; i < s.length(); i++) if (!Character.isDigit(s.charAt(i))) return false;
        return true;
    }

    private static boolean times(String line, long[] out) {
        int a = line.indexOf("-->");
        if (a < 0) a = line.indexOf("->");
        if (a < 0 || a > 40) return false;
        long from = time(line.substring(0, a).trim());
        String rest = line.substring(line.indexOf('>', a) + 1).trim();
        int n = 0;
        while (n < rest.length() && (Character.isDigit(rest.charAt(n)) || ":.,".indexOf(rest.charAt(n)) >= 0 || rest.charAt(n) == ' ' && n + 1 < rest.length() && ":.,".indexOf(rest.charAt(n - 1)) >= 0)) n++;
        long to = time(rest.substring(0, n));
        if (from < 0) return false;
        out[0] = from;
        out[1] = to < 0 ? from : to;
        return true;
    }

    /** "01:02:03,456", "2:03.4", "1:2:3:456"; -1 if it is no time. */
    static long time(String s) {
        long[] part = new long[4];
        int n = 0, digits = 0, last = 0;
        boolean dot = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                if (++digits > 9) return -1;
                part[n] = part[n] * 10 + c - '0';
                last = digits;
            } else if (c == ':' || c == '.' || c == ',' || c == ';') {
                if (digits == 0 || ++n > 3) return -1;
                if (dot) return -1;
                dot = c == '.' || c == ',' || n == 3;
                digits = 0;
            } else if (c != ' ') {
                return -1;
            }
        }
        if (digits == 0 || n == 0) return -1;
        long ms = 0;
        if (dot) {
            ms = part[n];
            for (int i = last; i < 3; i++) ms *= 10;
            for (int i = last; i > 3; i--) ms /= 10;
            n--;
        }
        long s1 = 0;
        for (int i = 0; i <= n; i++) s1 = s1 * 60 + part[i];
        return s1 * 1000 + ms;
    }

    private static void add(List<Cue> out, long from, long to, Look l) {
        if (l == null) return;
        // Some files have no end, or one before the start.
        if (to <= from) to = from + Math.min(7000, 1500 + l.text.length() * 60L);
        out.add(new Cue(from, to, l.text, l.styles, l.top));
    }

    private static final class Look {
        String text;
        int[] styles;
        boolean top;
    }

    /** Takes out the marks for bold, slanted and colored text, and everything else that isn't text. */
    private static Look tags(String s, boolean top) {
        StringBuilder b = new StringBuilder();
        List<Integer> spans = new ArrayList<>();
        int style = 0, color = 0, from = 0;
        List<Integer> colors = new ArrayList<>();
        for (int i = 0; i < s.length() && b.length() < MOST_TEXT; ) {
            char c = s.charAt(i);
            int next = style, nextColor = color;
            if (c == '<') {
                int e = s.indexOf('>', i);
                boolean tag = e > 0 && i + 1 < s.length() && (Character.isLetterOrDigit(s.charAt(i + 1)) || s.charAt(i + 1) == '/');
                if (!tag) {
                    b.append(c);
                    i++;
                    continue;
                }
                String t = s.substring(i + 1, e).trim().toLowerCase(Locale.ROOT);
                i = e + 1;
                boolean off = t.startsWith("/");
                if (off) t = t.substring(1);
                int w = 0;
                while (w < t.length() && Character.isLetter(t.charAt(w))) w++;
                String name = t.substring(0, w);
                int bit = name.equals("b") ? BOLD : name.equals("i") || name.equals("em") ? ITALIC : name.equals("u") ? UNDERLINE : 0;
                next = off ? style & ~bit : style | bit;
                if (name.equals("font")) {
                    if (off) {
                        nextColor = colors.isEmpty() ? 0 : colors.remove(colors.size() - 1);
                    } else {
                        colors.add(color);
                        int q = t.indexOf("color");
                        if (q >= 0) nextColor = color(t.substring(q + 5).replaceAll("[=\"'\\s]", ""));
                    }
                }
            } else if (c == '{' && i + 1 < s.length() && s.charAt(i + 1) == '\\') {
                int e = s.indexOf('}', i);
                if (e < 0) e = s.length() - 1;
                String t = s.substring(i + 1, e);
                i = e + 1;
                for (String o : t.split("\\\\")) {
                    if (o.startsWith("an") && o.length() > 2) top = o.charAt(2) >= '7' && o.charAt(2) <= '9';
                    else if (o.equals("i1")) next |= ITALIC;
                    else if (o.equals("i0")) next &= ~ITALIC;
                    else if (o.equals("b1") || o.equals("b700")) next |= BOLD;
                    else if (o.equals("b0")) next &= ~BOLD;
                    else if (o.equals("u1")) next |= UNDERLINE;
                    else if (o.equals("u0")) next &= ~UNDERLINE;
                    else if (o.startsWith("c&H") || o.startsWith("1c&H")) nextColor = assColor(o.substring(o.indexOf('H') + 1));
                    else if (o.equals("c") || o.startsWith("r")) nextColor = 0;
                }
            } else if (c == '&') {
                int e = s.indexOf(';', i);
                String t = e > 0 && e - i < 9 ? s.substring(i + 1, e) : "";
                String r = t.equals("amp") ? "&" : t.equals("lt") ? "<" : t.equals("gt") ? ">" : t.equals("nbsp") ? "\u00A0" : t.equals("quot") ? "\"" : t.equals("apos") || t.equals("#39") ? "'" : t.equals("lrm") || t.equals("rlm") ? "" : null;
                b.append(r == null ? "&" : r);
                i = r == null ? i + 1 : e + 1;
                continue;
            } else {
                if (c >= ' ' || c == '\n') b.append(c);
                else if (c == '\t') b.append(' ');
                i++;
                continue;
            }
            if (next != style || nextColor != color) {
                span(spans, from, b.length(), style, color);
                from = b.length();
                style = next;
                color = nextColor;
            }
        }
        span(spans, from, b.length(), style, color);
        Look l = new Look();
        l.text = b.toString();
        if (l.text.trim().isEmpty()) return null;
        l.styles = new int[spans.size()];
        for (int i = 0; i < l.styles.length; i++) l.styles[i] = spans.get(i);
        l.top = top;
        return l;
    }

    private static void span(List<Integer> out, int from, int to, int style, int color) {
        if (from < to && (style != 0 || color != 0)) Collections.addAll(out, from, to, style, color);
    }

    private static final String[] NAMES = {"white", "ffffff", "yellow", "ffff00", "red", "ff0000", "green", "008000", "lime", "00ff00", "blue", "0000ff", "cyan", "00ffff", "aqua", "00ffff", "magenta", "ff00ff", "fuchsia", "ff00ff",
            "orange", "ffa500", "gray", "808080", "grey", "808080", "silver", "c0c0c0", "black", "000000", "pink", "ffc0cb", "purple", "800080"};

    private static int color(String s) {
        for (int i = 0; i < NAMES.length; i += 2) if (s.startsWith(NAMES[i])) s = NAMES[i + 1];
        int n = s.startsWith("#") ? 1 : 0, e = n;
        while (e < s.length() && Character.digit(s.charAt(e), 16) >= 0) e++;
        String h = s.substring(n, e);
        if (h.length() == 8) h = h.substring(2);
        return h.length() == 6 ? 0xFF000000 | Integer.parseInt(h, 16) : 0;
    }

    /** ASS has blue first. */
    private static int assColor(String s) {
        int e = 0;
        while (e < s.length() && e < 8 && Character.digit(s.charAt(e), 16) >= 0) e++;
        if (e == 0) return 0;
        int v = (int) Long.parseLong(s.substring(0, e), 16);
        return 0xFF000000 | (v & 0xFF) << 16 | v & 0xFF00 | v >> 16 & 0xFF;
    }

    private static List<Cue> ass(String[] lines) {
        List<Cue> out = new ArrayList<>();
        Map<String, String> styles = new HashMap<>();
        String[] events = {"layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text"}, looks = null;
        String section = "";
        for (String line : lines) {
            String l = line.trim();
            if (l.startsWith("[")) {
                section = l.toLowerCase(Locale.ROOT);
                continue;
            }
            int colon = l.indexOf(':');
            if (colon < 0) continue;
            String what = l.substring(0, colon).trim(), rest = l.substring(colon + 1).trim();
            if (what.equals("Format")) {
                String[] f = rest.toLowerCase(Locale.ROOT).split("\\s*,\\s*");
                if (section.contains("styles")) looks = f;
                else events = f;
            } else if (what.equals("Style") && looks != null) {
                String[] v = rest.split(",", -1);
                StringBuilder b = new StringBuilder();
                String name = "";
                for (int i = 0; i < v.length && i < looks.length; i++) {
                    String x = v[i].trim();
                    if (looks[i].equals("name")) name = x;
                    else if (looks[i].equals("bold") && !x.equals("0")) b.append("\\b1");
                    else if (looks[i].equals("italic") && !x.equals("0")) b.append("\\i1");
                    else if (looks[i].equals("alignment") && x.length() == 1 && x.compareTo("7") >= 0) b.append("\\an8");
                }
                styles.put(name, b.length() == 0 ? "" : "{" + b + "}");
            } else if (what.equals("Dialogue") && out.size() < MOST_CUES) {
                String[] v = rest.split(",", events.length);
                if (v.length < events.length) continue;
                long from = -1, to = -1;
                String text = "", style = "";
                for (int i = 0; i < events.length; i++) {
                    if (events[i].equals("start")) from = time(v[i].trim());
                    else if (events[i].equals("end")) to = time(v[i].trim());
                    else if (events[i].equals("style")) style = v[i].trim();
                    else if (events[i].equals("text")) text = v[i];
                }
                // Drawings are numbers and not text.
                if (from < 0 || text.matches(".*\\\\p[1-9].*")) continue;
                add(out, from, to, tags(styles.getOrDefault(style, "") + text.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ").replace("<", "&lt;"), false));
            }
        }
        return out;
    }

    private static List<Cue> lrc(String[] lines) {
        List<Cue> starts = new ArrayList<>();
        long shift = 0;
        for (String l : lines) {
            l = l.trim();
            if (l.startsWith("[offset:")) {
                String n = l.substring(8).replaceAll("[^-0-9]", "");
                if (n.matches("-?\\d{1,7}")) shift = Long.parseLong(n);
                continue;
            }
            List<Long> at = new ArrayList<>();
            while (l.startsWith("[")) {
                int e = l.indexOf(']');
                long t = e < 0 ? -1 : time(l.substring(1, e));
                if (t < 0) break;
                at.add(t);
                l = l.substring(e + 1).trim();
            }
            String text = l.replaceAll("<\\d+:\\d+[.:]\\d+>", "").trim();
            if (starts.size() < MOST_CUES) for (long t : at) starts.add(new Cue(Math.max(0, t - shift), 0, text.substring(0, Math.min(text.length(), MOST_TEXT)), new int[0], false));
        }
        starts.sort((a, b) -> Long.compare(a.from, b.from));
        List<Cue> out = new ArrayList<>();
        for (int i = 0; i < starts.size(); i++) {
            Cue c = starts.get(i);
            long to = i + 1 < starts.size() ? starts.get(i + 1).from : c.from + 10_000;
            if (!c.text.isEmpty() && to > c.from) out.add(new Cue(c.from, to, c.text, c.styles, false));
        }
        return out;
    }
}
