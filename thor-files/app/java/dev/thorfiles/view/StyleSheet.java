package dev.thorfiles.view;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** The little of CSS that changes what a text says: slanted, bold, in the middle, hidden. */
final class StyleSheet {
    static final class Look {
        /** Looks that it turns on and off, as in {@link Doc}. */
        int on, off;
        Doc.Align align;
        Boolean hidden, kept, upper;
        int color;
        boolean page;

        void add(Look l) {
            if (l == null) return;
            on = on & ~l.off | l.on;
            off = off & ~l.on | l.off;
            if (l.align != null) align = l.align;
            if (l.hidden != null) hidden = l.hidden;
            if (l.kept != null) kept = l.kept;
            if (l.upper != null) upper = l.upper;
            if (l.color != 0) color = l.color;
            page |= l.page;
        }
    }

    private static final int MOST = 20_000;
    private final Map<String, Look> rules = new HashMap<>();

    /** Rules for one tag, one class or one id count. Those for something inside something else are left out. */
    void add(String css) {
        css = css.replaceAll("(?s)/\\*.*?\\*/", " ");
        int i = 0, n = css.length();
        while (i < n && rules.size() < MOST) {
            int open = css.indexOf('{', i);
            if (open < 0) return;
            String who = css.substring(i, open).trim();
            int semi = who.lastIndexOf(';');
            if (semi >= 0) who = who.substring(semi + 1).trim();
            if (who.startsWith("@")) {
                // What is for screens in general counts, the rest doesn't.
                if (who.startsWith("@media") && (who.contains("screen") || who.contains("all")) && !who.contains("(")) {
                    i = open + 1;
                    continue;
                }
                int depth = 1;
                i = open + 1;
                while (i < n && depth > 0) {
                    char c = css.charAt(i++);
                    if (c == '{') depth++;
                    if (c == '}') depth--;
                }
                continue;
            }
            int close = css.indexOf('}', open);
            if (close < 0) close = n;
            Look l = look(css.substring(open + 1, close));
            for (String s : who.split(",")) {
                s = s.trim();
                if (s.startsWith("}")) s = s.substring(1).trim();
                if (s.isEmpty() || !s.matches("[\\w.#-]+")) continue;
                rules.computeIfAbsent(key(s), k -> new Look()).add(l);
            }
            i = close + 1;
        }
    }

    private static String key(String s) {
        int d = s.indexOf('.');
        if (d < 0) d = s.indexOf('#');
        return d < 0 ? s.toLowerCase(Locale.ROOT) : s.substring(0, d).toLowerCase(Locale.ROOT) + s.substring(d);
    }

    /** How a tag looks; null if nothing is said about it. */
    Look of(String tag, String classes, String id, String own) {
        if (rules.isEmpty() && own == null) return null;
        Look l = new Look();
        l.add(rules.get(tag));
        if (classes != null && !rules.isEmpty()) {
            for (String c : classes.trim().split("\\s+")) {
                l.add(rules.get("." + c));
                l.add(rules.get(tag + "." + c));
            }
        }
        if (id != null) {
            l.add(rules.get("#" + id));
            l.add(rules.get(tag + "#" + id));
        }
        if (own != null) l.add(look(own));
        return l;
    }

    static Look look(String css) {
        Look l = new Look();
        for (String s : css.split(";")) {
            int c = s.indexOf(':');
            if (c < 0) continue;
            String what = s.substring(0, c).trim().toLowerCase(Locale.ROOT), v = s.substring(c + 1).replace("!important", "").trim().toLowerCase(Locale.ROOT);
            switch (what) {
                case "font-weight":
                    set(l, Doc.BOLD, v.startsWith("bold") || v.matches("[6-9]00"));
                    break;
                case "font-style":
                    set(l, Doc.ITALIC, v.startsWith("italic") || v.startsWith("oblique"));
                    break;
                case "text-decoration":
                case "text-decoration-line":
                    if (v.contains("underline")) set(l, Doc.UNDERLINE, true);
                    if (v.contains("line-through")) set(l, Doc.STRIKE, true);
                    if (v.startsWith("none")) {
                        set(l, Doc.UNDERLINE, false);
                        set(l, Doc.STRIKE, false);
                    }
                    break;
                case "vertical-align":
                    if (v.equals("super")) set(l, Doc.UP, true);
                    if (v.equals("sub")) set(l, Doc.DOWN, true);
                    break;
                case "text-align":
                    l.align = v.equals("center") || v.equals("-webkit-center") ? Doc.Align.CENTER : v.equals("right") || v.equals("end") ? Doc.Align.END : Doc.Align.START;
                    break;
                case "font-family":
                    if (Doc.mono(v)) set(l, Doc.CODE, true);
                    break;
                case "font":
                    if (v.contains("italic")) set(l, Doc.ITALIC, true);
                    if (v.contains("bold")) set(l, Doc.BOLD, true);
                    break;
                case "display":
                    l.hidden = v.equals("none");
                    break;
                case "visibility":
                    if (v.equals("hidden")) l.hidden = true;
                    break;
                case "white-space":
                    l.kept = v.startsWith("pre") && !v.equals("pre-line") || v.equals("break-spaces");
                    break;
                case "text-transform":
                    l.upper = v.equals("uppercase");
                    break;
                case "color":
                    l.color = color(v);
                    break;
                case "page-break-before":
                case "break-before":
                    l.page = v.equals("always") || v.equals("page");
                    break;
                default:
            }
        }
        return l;
    }

    private static void set(Look l, int bit, boolean on) {
        if (on) {
            l.on |= bit;
            l.off &= ~bit;
        } else {
            l.off |= bit;
            l.on &= ~bit;
        }
    }

    private static final String[] NAMES = {"black", "000000", "white", "ffffff", "red", "ff0000", "green", "008000", "blue", "0000ff", "yellow", "ffff00", "gray", "808080", "grey", "808080", "silver", "c0c0c0", "maroon", "800000",
            "purple", "800080", "fuchsia", "ff00ff", "magenta", "ff00ff", "lime", "00ff00", "olive", "808000", "navy", "000080", "teal", "008080", "aqua", "00ffff", "cyan", "00ffff", "orange", "ffa500", "brown", "a52a2a",
            "crimson", "dc143c", "darkred", "8b0000", "darkblue", "00008b", "darkgreen", "006400", "gold", "ffd700", "pink", "ffc0cb"};

    /** With full cover; 0 if it isn't known, or if it is the usual black or white. */
    static int color(String v) {
        int c = -1;
        if (v.matches("#[0-9a-f]{3,8}")) {
            String h = v.substring(1);
            if (h.length() == 3 || h.length() == 4) h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
            if (h.length() >= 6) c = Integer.parseInt(h.substring(0, 6), 16);
        } else if (v.startsWith("rgb")) {
            String[] p = v.replaceAll("[^0-9.,% ]", "").trim().split("[ ,]+");
            if (p.length >= 3) c = part(p[0]) << 16 | part(p[1]) << 8 | part(p[2]);
        } else {
            for (int i = 0; i < NAMES.length; i += 2) if (v.equals(NAMES[i])) c = Integer.parseInt(NAMES[i + 1], 16);
        }
        if (c < 0) return 0;
        int r = c >> 16, g = c >> 8 & 0xFF, b = c & 0xFF;
        int most = Math.max(r, Math.max(g, b)), least = Math.min(r, Math.min(g, b));
        // Shades of gray only say that the text is the usual one, on a page whose color isn't shown.
        return most - least < 24 ? 0 : 0xFF000000 | c;
    }

    private static int part(String s) {
        int v = Tags.parse(s.replace("%", ""), 0);
        return Math.max(0, Math.min(255, s.endsWith("%") ? v * 255 / 100 : v));
    }
}
