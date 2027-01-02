package dev.thorfiles.view;

import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Reads the text of an RTF file. */
final class Rtf {
    /** What a pair of braces can change, and what its end brings back. */
    private static final class State {
        int style, color, font, link = -1, skip = 1, paragraph;
        /** Text goes nowhere, into a field's order, into a picture, into the marker of an item. */
        int to;
        boolean hidden;
        Doc.Align align = Doc.Align.START;
        int indent, outline = -1;
        boolean table, page;

        State copy() {
            State s = new State();
            s.style = style;
            s.color = color;
            s.font = font;
            s.link = link;
            s.skip = skip;
            s.to = to;
            s.hidden = hidden;
            s.align = align;
            s.indent = indent;
            s.outline = outline;
            s.table = table;
            return s;
        }
    }

    private static final int TEXT = 0, NOWHERE = 1, FONTS = 2, COLORS = 3, ORDER = 4, PICTURE = 5, MARKER = 6, TITLE = 7, AUTHOR = 8, NOTE = 9, STYLES = 10;
    private static final int MOST_DEEP = 2000;
    private static final Set<String> SKIPPED = new HashSet<>(Arrays.asList("info", "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf", "generator", "listtable", "listoverridetable",
            "rsidtbl", "themedata", "colorschememapping", "datastore", "latentstyles", "xmlnstbl", "filetbl", "revtbl", "comment", "atnid", "atnauthor", "annotation", "nonshppict", "objdata", "bkmkend", "template", "private", "userprops",
            "shprslt", "ftnsep", "ftnsepc", "aftnsep", "aftnsepc", "mmathPr", "wgrffmtfilter", "pgdsctbl", "passwordhash", "xe", "tc"));

    private final byte[] b;
    private final Doc doc;
    private final Doc.Writer out;
    private final Stop stop;
    private int p;
    private final List<State> open = new ArrayList<>();
    private State s = new State();
    private Charset usual = windows(1252);
    private final Map<Integer, Charset> fonts = new HashMap<>();
    private final Set<Integer> mono = new HashSet<>();
    /** The styles that are headings, with their levels. */
    private final Map<Integer, Integer> styles = new HashMap<>();
    private final StringBuilder styleName = new StringBuilder(), fontName = new StringBuilder(), order = new StringBuilder(), marker = new StringBuilder(), title = new StringBuilder(), author = new StringBuilder();
    private final List<Integer> colors = new ArrayList<>();
    private int red, green, blue;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private boolean started;
    private final Map<String, byte[]> pictures = new HashMap<>();
    private ByteArrayOutputStream picture;
    private boolean shown;
    private int half = -1, pictureWidth, pictureHeight;
    private Doc.Table table;
    private List<Doc.Cell> row = new ArrayList<>();
    private Doc.Cell cell;

    private Rtf(byte[] b, Doc doc, Stop stop) {
        this.b = b;
        this.doc = doc;
        this.stop = stop;
        out = new Doc.Writer(doc);
    }

    static void read(byte[] b, Doc doc, Stop stop) throws IOException {
        if (b.length < 5 || b[0] != '{' || b[1] != '\\' || b[2] != 'r') throw Zip.damaged();
        Rtf r = new Rtf(b, doc, stop);
        doc.pictures = r.pictures::get;
        r.read();
        doc.title = Doc.oneLine(r.title.toString());
        doc.author = Doc.oneLine(r.author.toString());
        doc.chaptersFromHeadings();
    }

    private static Charset windows(int page) {
        for (String n : new String[]{"windows-" + page, "x-windows-" + page, "IBM" + page, "x-IBM" + page, page == 932 ? "Shift_JIS" : page == 936 ? "GBK" : page == 949 ? "EUC-KR" : page == 950 ? "Big5" : page == 10000 ? "x-MacRoman" : "windows-1252"}) {
            try {
                if (Charset.isSupported(n)) return Charset.forName(n);
            } catch (IllegalArgumentException e) {
                continue;
            }
        }
        return StandardCharsets.ISO_8859_1;
    }

    private void read() throws IOException {
        int n = 0;
        while (p < b.length && !out.full()) {
            if ((++n & 0xFFFF) == 0) stop.check();
            int c = b[p++] & 0xFF;
            switch (c) {
                case '{':
                    flush();
                    if (open.size() < MOST_DEEP) open.add(s);
                    else throw Zip.damaged();
                    s = s.copy();
                    break;
                case '}':
                    flush();
                    close();
                    break;
                case '\\':
                    control();
                    break;
                case '\r':
                case '\n':
                    break;
                default:
                    if (s.to == PICTURE) hex(c);
                    else pending.write(c);
            }
        }
        flush();
        out.end();
        endTable();
    }

    private void close() {
        State was = s;
        if (open.isEmpty()) {
            p = b.length;
            return;
        }
        s = open.remove(open.size() - 1);
        if (was.to == PICTURE && s.to != PICTURE) endPicture();
        if (was.to == FONTS && s.to == FONTS) font(was.font);
        if (was.to == STYLES && s.to == STYLES) {
            String name = styleName.toString().toLowerCase(Locale.ROOT);
            styleName.setLength(0);
            if (was.outline < 0 && name.matches("\\s*heading [1-9]\\s*;?")) was.outline = name.trim().charAt(8) - '1';
            if (was.outline >= 0) styles.put(was.paragraph, was.outline);
        }
        if (was.to == MARKER && s.to != MARKER) {
            String m = marker.toString().trim();
            if (!m.isEmpty()) out.marker = m.length() > 40 ? m.substring(0, 40) : m.charAt(0) >= 0xE000 && m.charAt(0) < 0xF900 || m.equals("\u00B7") || m.equals("o") ? "\u2022" : m;
            marker.setLength(0);
        }
        if (was.to == NOTE && s.to != NOTE) out.add("]");
        look();
    }

    private void font(int number) {
        if (Doc.mono(fontName.toString())) mono.add(number);
        fontName.setLength(0);
    }

    /** Turns the bytes so far into text. Two of them can be one letter, so they aren't looked at one by one. */
    private void flush() {
        if (pending.size() == 0) return;
        Charset c = fonts.getOrDefault(s.font, usual);
        String t = c.decode(ByteBuffer.wrap(pending.toByteArray())).toString();
        pending.reset();
        text(t);
    }

    private void text(String t) {
        switch (s.to) {
            case TEXT:
            case NOTE:
                if (s.hidden) return;
                begin();
                out.add(t);
                break;
            case FONTS:
                if (fontName.length() < 200) fontName.append(t);
                break;
            case STYLES:
                if (styleName.length() < 200) styleName.append(t);
                break;
            case COLORS:
                for (int i = 0; i < t.length(); i++) {
                    if (t.charAt(i) != ';') continue;
                    colors.add(StyleSheet.color(String.format(Locale.ROOT, "#%02x%02x%02x", red & 0xFF, green & 0xFF, blue & 0xFF)));
                    red = green = blue = 0;
                }
                break;
            case ORDER:
                if (order.length() < 10_000) order.append(t);
                break;
            case MARKER:
                if (marker.length() < 200) marker.append(t);
                break;
            case TITLE:
                if (title.length() < 1000) title.append(t);
                break;
            case AUTHOR:
                if (author.length() < 1000) author.append(t);
                break;
            default:
        }
    }

    /** The first text of a paragraph fixes what it is. */
    private void begin() {
        if (started) return;
        started = true;
        if (s.table && cell == null) {
            if (table == null) table = new Doc.Table();
            cell = new Doc.Cell();
            out.open(cell);
        } else if (!s.table && cell == null) {
            endTable();
        }
        out.align = s.align;
        out.kind = s.outline >= 0 && s.outline < 9 ? Doc.Kind.HEADING : Doc.Kind.TEXT;
        out.level = out.kind == Doc.Kind.HEADING ? Math.min(6, s.outline + 1) : 0;
        // The text of an item stands further in than its number, and that isn't a step of its own.
        out.indent = out.kind == Doc.Kind.HEADING ? 0 : Math.max(0, s.indent - (out.marker != null ? 1 : 0));
        look();
    }

    private void look() {
        out.style = s.style | (mono.contains(s.font) ? Doc.CODE : 0);
        if (out.kind == Doc.Kind.HEADING) out.style &= ~Doc.BOLD;
        out.color = s.color > 0 && s.color < colors.size() ? colors.get(s.color) : 0;
        out.link = s.link;
    }

    private void endParagraph() {
        flush();
        begin();
        out.endItem();
        started = false;
    }

    private void endTable() {
        if (table == null) return;
        out.end();
        if (!row.isEmpty()) {
            table.rows.add(row.toArray(new Doc.Cell[0]));
            row.clear();
        }
        out.align = Doc.Align.START;
        out.indent = 0;
        out.kind = Doc.Kind.TEXT;
        out.table(table);
        table = null;
    }

    private void control() throws IOException {
        if (p >= b.length) return;
        int c = b[p] & 0xFF;
        if (c == '\'') {
            p++;
            if (p + 2 > b.length) return;
            int v = Character.digit(b[p], 16) * 16 + Character.digit(b[p + 1], 16);
            p += 2;
            if (v >= 0) pending.write(v);
            return;
        }
        if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) {
            p++;
            if (c == '\\' || c == '{' || c == '}') {
                pending.write(c);
                return;
            }
            flush();
            if (c == '~') text("\u00A0");
            else if (c == '_') text("\u2011");
            else if (c == '*') s.to = s.to == TEXT ? NOWHERE : s.to;
            else if (c == '\n' || c == '\r') endParagraph();
            return;
        }
        int from = p;
        while (p < b.length && (b[p] >= 'a' && b[p] <= 'z' || b[p] >= 'A' && b[p] <= 'Z')) p++;
        String w = new String(b, from, Math.min(40, p - from), StandardCharsets.US_ASCII);
        boolean has = false, minus = false;
        long v = 0;
        if (p < b.length && b[p] == '-' && p + 1 < b.length && b[p + 1] >= '0' && b[p + 1] <= '9') {
            minus = true;
            p++;
        }
        while (p < b.length && b[p] >= '0' && b[p] <= '9') {
            v = Math.min(Integer.MAX_VALUE, v * 10 + b[p++] - '0');
            has = true;
        }
        if (p < b.length && b[p] == ' ') p++;
        flush();
        word(w, (int) (minus ? -v : v), has);
    }

    private void word(String w, int v, boolean has) throws IOException {
        boolean on = !has || v != 0;
        switch (w) {
            case "u":
                text(String.valueOf((char) v));
                // What follows is for programs that don't know this letter.
                for (int i = 0; i < s.skip && p < b.length; i++) {
                    int c = b[p];
                    if (c == '{' || c == '}') break;
                    if (c == '\\') {
                        if (p + 1 < b.length && b[p + 1] == '\'') p += 4;
                        else break;
                    } else if (c == '\r' || c == '\n') {
                        p++;
                        i--;
                    } else {
                        p++;
                    }
                }
                break;
            case "uc":
                s.skip = Math.max(0, Math.min(10, v));
                break;
            case "ansicpg":
                usual = windows(v);
                break;
            case "mac":
                usual = windows(10000);
                break;
            case "b":
                look(Doc.BOLD, on);
                break;
            case "i":
                look(Doc.ITALIC, on);
                break;
            case "ul": case "uld": case "uldb": case "ulw": case "ulwave": case "uldash":
                look(Doc.UNDERLINE, on);
                break;
            case "ulnone":
                look(Doc.UNDERLINE, false);
                break;
            case "strike": case "striked":
                look(Doc.STRIKE, on);
                break;
            case "super":
                look(Doc.UP, on);
                break;
            case "sub":
                look(Doc.DOWN, on);
                break;
            case "nosupersub":
                look(Doc.UP | Doc.DOWN, false);
                break;
            case "highlight":
                look(Doc.MARKED, v > 0);
                break;
            case "v":
                s.hidden = on;
                break;
            case "plain":
                s.style = 0;
                s.color = 0;
                s.hidden = false;
                look();
                break;
            case "cf":
                s.color = v;
                look();
                break;
            case "f":
                s.font = v;
                if (s.to != FONTS) look();
                break;
            case "fcharset":
                if (s.to == FONTS) fonts.put(s.font, charset(v));
                break;
            case "red":
                red = v;
                break;
            case "green":
                green = v;
                break;
            case "blue":
                blue = v;
                break;
            case "pard":
                s.align = Doc.Align.START;
                s.indent = 0;
                s.outline = -1;
                s.table = false;
                break;
            case "ql": case "qj":
                s.align = Doc.Align.START;
                break;
            case "qc":
                s.align = Doc.Align.CENTER;
                break;
            case "qr":
                s.align = Doc.Align.END;
                break;
            case "li":
                s.indent = Math.max(0, Math.min(6, (v + 360) / 720));
                break;
            case "outlinelevel":
                s.outline = v;
                break;
            case "par":
                if (s.to == TEXT) endParagraph();
                else if (s.to == NOTE) text(" ");
                break;
            case "line":
                text("\n");
                break;
            case "tab":
                text("\t");
                break;
            case "page":
                if (s.to == TEXT && cell == null) {
                    out.page();
                    started = false;
                }
                break;
            case "emdash":
                text("\u2014");
                break;
            case "endash":
                text("\u2013");
                break;
            case "bullet":
                text("\u2022");
                break;
            case "lquote":
                text("\u2018");
                break;
            case "rquote":
                text("\u2019");
                break;
            case "ldblquote":
                text("\u201C");
                break;
            case "rdblquote":
                text("\u201D");
                break;
            case "intbl":
                s.table = true;
                break;
            case "cell":
                if (s.to != TEXT) break;
                s.table = true;
                begin();
                if (cell != null) {
                    out.close();
                    if (row.size() < 1000) row.add(cell);
                    cell = null;
                }
                started = false;
                break;
            case "row":
                if (table != null && !row.isEmpty()) {
                    table.rows.add(row.toArray(new Doc.Cell[0]));
                    row.clear();
                }
                started = false;
                break;
            case "stylesheet":
                s.to = STYLES;
                break;
            case "s":
                s.paragraph = v;
                if (s.to != STYLES && s.outline < 0) s.outline = styles.getOrDefault(v, -1);
                break;
            case "fonttbl":
                s.to = FONTS;
                break;
            case "colortbl":
                s.to = COLORS;
                break;
            case "fldinst":
                s.to = ORDER;
                order.setLength(0);
                break;
            case "fldrslt":
                s.to = TEXT;
                String o = order.toString();
                int a = o.indexOf("HYPERLINK"), q = o.indexOf('"', Math.max(0, a)), e = o.indexOf('"', q + 1);
                if (a >= 0 && q > 0 && e > q) {
                    String to = o.substring(q + 1, e);
                    if (o.contains("\\l")) s.link = doc.link("#" + to);
                    else if (Parts.follows(to)) s.link = doc.link(to);
                }
                look();
                break;
            case "bkmkstart":
                s.to = NOWHERE;
                int end = p;
                while (end < b.length && b[end] != '}' && end - p < 200) end++;
                out.anchor("#" + new String(b, p, end - p, StandardCharsets.ISO_8859_1).trim());
                break;
            case "pict":
                if (s.to == TEXT || s.to == NOWHERE) {
                    s.to = PICTURE;
                    picture = new ByteArrayOutputStream();
                    shown = false;
                    half = -1;
                    pictureWidth = pictureHeight = 0;
                }
                break;
            case "shppict":
                s.to = TEXT;
                break;
            case "pngblip": case "jpegblip":
                shown = true;
                break;
            case "picwgoal":
                pictureWidth = v / 15;
                break;
            case "pichgoal":
                pictureHeight = v / 15;
                break;
            case "bin":
                int n = Math.max(0, Math.min(v, b.length - p));
                if (s.to == PICTURE && picture != null) picture.write(b, p, n);
                p += n;
                break;
            case "pntext": case "listtext":
                s.to = MARKER;
                marker.setLength(0);
                break;
            case "title":
                if (s.to == NOWHERE) s.to = TITLE;
                break;
            case "author":
                if (s.to == NOWHERE) s.to = AUTHOR;
                break;
            case "footnote":
                s.to = NOTE;
                text(" [");
                break;
            case "shptxt":
                s.to = TEXT;
                break;
            default:
                if (SKIPPED.contains(w)) s.to = NOWHERE;
        }
    }

    private void look(int bit, boolean on) {
        s.style = on ? s.style | bit : s.style & ~bit;
        look();
    }

    private static Charset charset(int v) {
        switch (v) {
            case 77:
                return windows(10000);
            case 128:
                return windows(932);
            case 129:
                return windows(949);
            case 134:
                return windows(936);
            case 136:
                return windows(950);
            case 161:
                return windows(1253);
            case 162:
                return windows(1254);
            case 163:
                return windows(1258);
            case 177:
                return windows(1255);
            case 178:
                return windows(1256);
            case 186:
                return windows(1257);
            case 204:
                return windows(1251);
            case 222:
                return windows(874);
            case 238:
                return windows(1250);
            default:
                return windows(1252);
        }
    }

    private void hex(int c) {
        int v = Character.digit(c, 16);
        if (v < 0 || picture == null) return;
        if (half < 0) {
            half = v;
        } else {
            picture.write(half << 4 | v);
            half = -1;
        }
    }

    private void endPicture() {
        if (picture == null) return;
        if (shown && picture.size() > 0) {
            begin();
            String name = "inside-" + pictures.size();
            pictures.put(name, picture.toByteArray());
            out.picture(name, pictureWidth, pictureHeight, "");
        } else if (picture.size() > 0) {
            doc.miss("Pictures in old Windows formats (WMF, EMF) aren't shown.");
        }
        picture = null;
    }
}
