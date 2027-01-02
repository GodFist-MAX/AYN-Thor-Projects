package dev.thorfiles.view;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Reads the text of a Word document: its paragraphs, lists, tables, pictures and notes, without the page around them. */
final class Docx {
    private static final class Style {
        String based;
        /** Looks that are turned on and off, and which of them the style says anything about. */
        int on, off;
        int outline = -1, number = -1, level;
        Doc.Align align;
        int color;
        boolean quote, seen;
    }

    private static final class Level {
        String format = "decimal", text = "%1.";
        int start = 1;
    }

    /** How far lists of one kind have counted. Lists that share it go on from each other. */
    private static final class Count {
        final int[] at = new int[9];
        final boolean[] used = new boolean[9];
    }

    private static final class Numbers {
        final Level[] levels = new Level[9];
        /** The levels that start again when this list is used for the first time. */
        final boolean[] again = new boolean[9];
        Count count = new Count();
        /** The style whose list this is, if it is only named here. */
        String style;
    }

    /** The paragraph that is being read. A text box starts a new one in the middle of it. */
    private static final class Para {
        Style style;
        int number = -1, level, outline = -1, indent;
        boolean numbered, started, page;
        Doc.Align align;
        boolean hidden;
    }

    private static final class Table {
        final Doc.Table table = new Doc.Table();
        List<Doc.Cell> row = new ArrayList<>();
        final Map<Integer, Doc.Cell> above = new HashMap<>();
        int column;
        boolean head, goesOn;
        Doc.Cell cell;
        Para outer;
    }

    private final Zip zip;
    private final Doc doc;
    private final Doc.Writer out;
    private final Stop stop;
    private final Map<String, Style> styles = new HashMap<>();
    private final Map<Integer, Numbers> numbers = new HashMap<>();
    private Map<String, Parts.Link> links = new HashMap<>();
    private final List<Table> tables = new ArrayList<>();
    private final List<Para> outer = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private Para para = new Para();
    /** The looks of the run, and whether a formula moves it up or down. */
    private int on, color, raised;
    private boolean run;
    private String usual;
    /** Inside of a field: what it does, and whether its result has started. */
    private final List<StringBuilder> fields = new ArrayList<>();
    private final List<Boolean> results = new ArrayList<>();
    private final List<Integer> fieldLinks = new ArrayList<>();

    private Docx(Zip zip, Doc doc, Stop stop) {
        this.zip = zip;
        this.doc = doc;
        this.stop = stop;
        out = new Doc.Writer(doc);
    }

    static void read(Zip zip, Doc doc, Stop stop) throws IOException {
        new Docx(zip, doc, stop).read();
    }

    private void read() throws IOException {
        String main = "word/document.xml";
        for (Parts.Link l : Parts.links(zip, "", stop).values()) if (l.type.equals("officeDocument") && !l.outside) main = l.to;
        if (zip.get(main) == null) throw Zip.damaged();
        String folder = main.substring(0, main.lastIndexOf('/') + 1);
        styles(Parts.xml(zip, folder + "styles.xml", stop));
        numbers(Parts.xml(zip, folder + "numbering.xml", stop));
        links = Parts.links(zip, main, stop);
        doc.pictures = name -> {
            Zip.Entry e = zip.get(name);
            return e == null ? null : zip.bytes(e, Parts.MOST_PICTURE, Stop.NEVER);
        };
        body(Parts.xml(zip, main, stop), null);
        if (!notes.isEmpty()) notes(folder);
        about(Parts.xml(zip, "docProps/core.xml", stop));
        doc.chaptersFromHeadings();
    }

    private void about(Tags t) throws IOException {
        if (t == null) return;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k != Tags.OPEN) continue;
            if (t.name.equals("title")) doc.title = Doc.oneLine(t.inner());
            else if (t.name.equals("creator")) doc.author = Doc.oneLine(t.inner());
        }
    }

    // ---------- styles and numbers ----------

    private void styles(Tags t) throws IOException {
        if (t == null) return;
        Style s = null;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE && t.name.equals("style")) s = null;
            if (k != Tags.OPEN) continue;
            if (t.name.equals("style")) {
                s = new Style();
                String id = t.get("styleId", "");
                styles.put(id, s);
                if ("paragraph".equals(t.get("type")) && on(t.get("default", "0"))) usual = id;
            }
            if (s == null) continue;
            switch (t.name) {
                case "name":
                    String n = t.get("val", "").toLowerCase(Locale.ROOT);
                    if (n.startsWith("heading ") && n.length() == 9 && Character.isDigit(n.charAt(8))) s.outline = n.charAt(8) - '1';
                    if (n.equals("title")) s.outline = 0;
                    if (n.equals("quote") || n.equals("intense quote") || n.equals("block text")) s.quote = true;
                    break;
                case "basedOn":
                    s.based = t.get("val");
                    break;
                case "outlineLvl":
                    s.outline = t.number("val", 9);
                    break;
                case "numId":
                    s.number = t.number("val", -1);
                    break;
                case "ilvl":
                    s.level = t.number("val", 0);
                    break;
                case "jc":
                    s.align = align(t.get("val", ""));
                    break;
                default:
                    look(t, s);
            }
        }
        for (Style x : styles.values()) settle(x, 0);
    }

    /** Takes over what the style that this one is based on says. */
    private void settle(Style s, int depth) {
        if (s.seen) return;
        s.seen = true;
        Style b = s.based == null ? null : styles.get(s.based);
        if (b == null || depth > 50) return;
        settle(b, depth + 1);
        s.on = s.on | b.on & ~s.off;
        s.off = s.off | b.off & ~s.on;
        if (s.outline < 0) s.outline = b.outline;
        if (s.number < 0) {
            s.number = b.number;
            s.level = Math.max(s.level, b.level);
        }
        if (s.align == null) s.align = b.align;
        if (s.color == 0) s.color = b.color;
        s.quote |= b.quote;
    }

    private static boolean on(String v) {
        return v == null || !v.equals("0") && !v.equals("false") && !v.equals("off") && !v.equals("none");
    }

    private static Doc.Align align(String v) {
        return v.equals("center") ? Doc.Align.CENTER : v.equals("right") || v.equals("end") ? Doc.Align.END : Doc.Align.START;
    }

    private static final int HIDDEN = 1 << 20, CAPITALS = 1 << 21;

    /** One property of a run. */
    private static void look(Tags t, Style s) {
        String v = t.get("val");
        switch (t.name) {
            case "b":
                set(s, Doc.BOLD, on(v));
                break;
            case "i":
                set(s, Doc.ITALIC, on(v));
                break;
            case "u":
                set(s, Doc.UNDERLINE, v != null && on(v));
                break;
            case "strike":
            case "dstrike":
                set(s, Doc.STRIKE, on(v));
                break;
            case "vertAlign":
                set(s, Doc.UP, "superscript".equals(v));
                set(s, Doc.DOWN, "subscript".equals(v));
                break;
            case "highlight":
                set(s, Doc.MARKED, on(v));
                break;
            case "vanish":
                set(s, HIDDEN, on(v));
                break;
            case "caps":
                set(s, CAPITALS, on(v));
                break;
            case "color":
                s.color = v == null || v.equals("auto") ? 0 : StyleSheet.color("#" + v.toLowerCase(Locale.ROOT));
                break;
            case "rFonts":
                if (Doc.mono(t.get("ascii", ""))) set(s, Doc.CODE, true);
                break;
            default:
        }
    }

    private static void set(Style s, int bit, boolean on) {
        if (on) {
            s.on |= bit;
            s.off &= ~bit;
        } else {
            s.off |= bit;
            s.on &= ~bit;
        }
    }

    private void numbers(Tags t) throws IOException {
        if (t == null) return;
        Map<Integer, Numbers> kinds = new HashMap<>();
        Numbers kind = null;
        Level level = null;
        Numbers one = null;
        int over = -1;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE) {
                if (t.name.equals("abstractNum")) kind = null;
                if (t.name.equals("num")) one = null;
                if (t.name.equals("lvlOverride")) over = -1;
                continue;
            }
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "abstractNum":
                    kinds.put(t.number("abstractNumId", -1), kind = new Numbers());
                    break;
                case "numStyleLink":
                    if (kind != null) kind.style = t.get("val");
                    break;
                case "num":
                    numbers.put(t.number("numId", -1), one = new Numbers());
                    break;
                case "abstractNumId":
                    Numbers from = one == null ? null : kinds.get(t.number("val", -1));
                    if (from == null) break;
                    System.arraycopy(from.levels, 0, one.levels, 0, 9);
                    one.count = from.count;
                    one.style = from.style;
                    break;
                case "lvlOverride":
                    over = t.number("ilvl", -1);
                    break;
                case "startOverride":
                    if (one != null && over >= 0 && over < 9) {
                        Level l = new Level();
                        if (one.levels[over] != null) {
                            l.format = one.levels[over].format;
                            l.text = one.levels[over].text;
                        }
                        l.start = t.number("val", 1);
                        one.levels[over] = l;
                        one.again[over] = true;
                    }
                    break;
                case "lvl":
                    int n = t.number("ilvl", 0);
                    level = new Level();
                    if (n >= 0 && n < 9 && kind != null) kind.levels[n] = level;
                    else if (n >= 0 && n < 9 && one != null) one.levels[n] = level;
                    break;
                case "start":
                    if (level != null) level.start = t.number("val", 1);
                    break;
                case "numFmt":
                    if (level != null) level.format = t.get("val", "decimal");
                    break;
                case "lvlText":
                    if (level != null) level.text = t.get("val", "");
                    break;
                default:
            }
        }
        for (Numbers n : numbers.values()) {
            Style s = n.style == null ? null : styles.get(n.style);
            Numbers of = s == null ? null : numbers.get(s.number);
            if (of == null || of == n) continue;
            System.arraycopy(of.levels, 0, n.levels, 0, 9);
            n.count = of.count;
        }
    }

    private String marker(int number, int level) {
        Numbers list = numbers.get(number);
        if (list == null) return null;
        Level l = list.levels[level];
        if (l == null) return null;
        if (l.format.equals("bullet")) {
            char c = l.text.isEmpty() ? 0 : l.text.charAt(0);
            // Signs from fonts such as Wingdings have numbers that mean nothing here.
            return c == 0 || c == ' ' ? null : c == 'o' || c == '\u00A7' || c >= 0xE000 && c < 0xF900 ? Lists.point(level) : String.valueOf(c);
        }
        Count n = list.count;
        if (list.again[level]) {
            n.used[level] = false;
            list.again[level] = false;
        }
        n.at[level] = n.used[level] ? n.at[level] + 1 : l.start;
        n.used[level] = true;
        for (int i = level + 1; i < 9; i++) n.used[i] = false;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.text.length(); i++) {
            char c = l.text.charAt(i);
            if (c == '%' && i + 1 < l.text.length() && l.text.charAt(i + 1) >= '1' && l.text.charAt(i + 1) <= '9') {
                int k = l.text.charAt(++i) - '1';
                Level x = list.levels[k];
                b.append(Lists.number(n.used[k] ? n.at[k] : x == null ? 1 : x.start, x == null ? "decimal" : x.format));
            } else {
                b.append(c);
            }
        }
        String s = b.toString().trim();
        return s.isEmpty() ? null : s.length() > 40 ? s.substring(0, 40) : s;
    }

    // ---------- the text ----------

    /** until: the tag whose end is the end of what is read, or null for everything. */
    private void body(Tags t, String until) throws IOException {
        Style own = null;
        int n = 0;
        for (int k; (k = t.next()) != Tags.END && !out.full(); ) {
            if ((++n & 1023) == 0) stop.check();
            if (k == Tags.CLOSE) {
                if (t.name.equals(until)) break;
                close(t);
                if (t.name.equals("rPr")) {
                    if (own != null) apply(own);
                    own = null;
                }
                continue;
            }
            if (k != Tags.OPEN) continue;
            if (own != null) {
                if (t.name.equals("rStyle")) {
                    Style s = styles.get(t.get("val", ""));
                    if (s != null) apply(s);
                } else {
                    look(t, own);
                }
                continue;
            }
            if (t.name.equals("rPr") && !t.empty) {
                // The looks inside of the paragraph's own properties are those of its invisible end.
                if (!para.started) {
                    t.skip();
                    continue;
                }
                own = new Style();
                continue;
            }
            open(t);
        }
        out.end();
    }

    private void apply(Style s) {
        on = on & ~s.off | s.on;
        if (s.color != 0) color = s.color;
    }

    private void open(Tags t) throws IOException {
        switch (t.name) {
            case "p":
                if (t.prefix.equals("a")) break;
                out.end();
                para = new Para();
                para.style = styles.getOrDefault(usual, new Style());
                run = false;
                if (t.empty) close(t);
                break;
            case "pStyle":
                para.style = styles.getOrDefault(t.get("val", ""), para.style);
                break;
            case "numId":
                para.number = t.number("val", 0);
                para.numbered = true;
                break;
            case "ilvl":
                para.level = t.number("val", 0);
                break;
            case "jc":
                para.align = align(t.get("val", ""));
                break;
            case "ind":
                para.indent = Math.max(0, Math.min(6, (t.number("left", t.number("start", 0)) + 360) / 720));
                break;
            case "outlineLvl":
                para.outline = t.number("val", 9);
                break;
            case "pageBreakBefore":
                para.page = on(t.get("val"));
                break;
            case "r":
                start();
                run = true;
                on = para.style == null ? 0 : para.style.on;
                color = para.style == null ? 0 : para.style.color;
                break;
            case "t":
                start();
                text(t.inner());
                break;
            case "tab":
                if (run) text("\t");
                break;
            case "br":
                if ("page".equals(t.get("type"))) {
                    if (tables.isEmpty()) out.page();
                } else {
                    text("\n");
                }
                break;
            case "cr":
                text("\n");
                break;
            case "noBreakHyphen":
                text("\u2011");
                break;
            case "sym":
                int c;
                try {
                    c = Integer.parseInt(t.get("char", "0"), 16);
                } catch (NumberFormatException e) {
                    c = 0;
                }
                text(c >= 0xE000 && c < 0xF900 || c == 0 ? "\u25AA" : String.valueOf((char) c));
                break;
            case "drawing":
            case "pict":
            case "object":
                start();
                picture(t);
                break;
            case "hyperlink":
                start();
                Parts.Link l = links.get(t.get("r:id", ""));
                String anchor = t.get("w:anchor");
                out.link = l != null && Parts.follows(l.to) ? doc.link(l.to) : anchor != null ? doc.link("#" + anchor) : -1;
                break;
            case "bookmarkStart":
                String name = t.get("name");
                if (name != null) out.anchor("#" + name);
                break;
            case "footnoteReference":
            case "endnoteReference":
                notes.add((t.name.startsWith("e") ? "e" : "f") + t.get("id", ""));
                int style = out.style;
                out.style = Doc.UP;
                out.link = doc.link("#note-" + notes.size());
                out.add(String.valueOf(notes.size()));
                out.link = -1;
                out.style = style;
                break;
            case "fldChar":
                field(t.get("fldCharType", ""));
                break;
            case "fldSimple":
                break;
            case "instrText":
                String in = t.inner();
                if (!fields.isEmpty() && fields.get(fields.size() - 1).length() < 10_000) fields.get(fields.size() - 1).append(in);
                break;
            case "tbl":
                out.end();
                if (tables.size() > 5) {
                    t.skip();
                    break;
                }
                Table tb = new Table();
                tb.outer = para;
                tables.add(tb);
                break;
            case "tr":
                if (!tables.isEmpty()) {
                    Table x = tables.get(tables.size() - 1);
                    x.row = new ArrayList<>();
                    x.column = 0;
                    x.head = false;
                }
                break;
            case "tblHeader":
                if (!tables.isEmpty()) tables.get(tables.size() - 1).head = on(t.get("val"));
                break;
            case "tc":
                if (!tables.isEmpty()) {
                    Table x = tables.get(tables.size() - 1);
                    x.cell = new Doc.Cell();
                    x.goesOn = false;
                    plain();
                    out.open(x.cell);
                }
                break;
            case "gridSpan":
                if (!tables.isEmpty() && tables.get(tables.size() - 1).cell != null) tables.get(tables.size() - 1).cell.wide = Math.max(1, Math.min(200, t.number("val", 1)));
                break;
            case "vMerge":
                if (!tables.isEmpty()) tables.get(tables.size() - 1).goesOn = !"restart".equals(t.get("val"));
                break;
            case "txbxContent":
                out.end();
                outer.add(para);
                para = new Para();
                break;
            case "num":
                // Of a fraction in a formula.
                out.add("(");
                break;
            case "den":
                out.add("(");
                break;
            case "deg":
                break;
            case "rad":
                out.add("\u221A");
                break;
            case "sup":
                raised |= Doc.UP;
                break;
            case "sub":
                raised |= Doc.DOWN;
                break;
            case "Fallback": case "del": case "moveFrom": case "sectPr": case "sdtPr": case "tblPrEx": case "rPrChange": case "pPrChange": case "tblPrChange": case "tcPrChange": case "trPrChange": case "sectPrChange": case "numPrChange":
                t.skip();
                break;
            case "commentReference": case "annotationRef":
                doc.miss("Comments aren't shown.");
                break;
            case "chart":
                doc.miss("Charts aren't shown.");
                break;
            default:
        }
    }

    private void close(Tags t) throws IOException {
        switch (t.name) {
            case "p":
                if (t.prefix.equals("a")) break;
                start();
                out.endItem();
                plain();
                out.link = -1;
                break;
            case "pPr":
                start();
                break;
            case "r":
                out.style = 0;
                out.color = 0;
                break;
            case "hyperlink":
                out.link = -1;
                break;
            case "tc":
                if (tables.isEmpty() || tables.get(tables.size() - 1).cell == null) break;
                Table x = tables.get(tables.size() - 1);
                out.close();
                Doc.Cell above = x.goesOn ? x.above.get(x.column) : null;
                if (above != null) {
                    above.high++;
                } else {
                    x.cell.head = x.head;
                    if (x.row.size() < 1000) x.row.add(x.cell);
                    x.above.put(x.column, x.cell);
                }
                x.column += x.cell.wide;
                x.cell = null;
                break;
            case "tr":
                if (!tables.isEmpty()) {
                    Table r = tables.get(tables.size() - 1);
                    r.table.rows.add(r.row.toArray(new Doc.Cell[0]));
                    if (r.head) for (Doc.Cell c : r.row) c.head = true;
                }
                break;
            case "tbl":
                if (tables.isEmpty()) break;
                Table done = tables.remove(tables.size() - 1);
                plain();
                out.table(done.table);
                para = done.outer;
                break;
            case "txbxContent":
                out.end();
                if (!outer.isEmpty()) para = outer.remove(outer.size() - 1);
                break;
            case "num":
                out.add(")/");
                break;
            case "den":
                out.add(")");
                break;
            case "sup":
                raised &= ~Doc.UP;
                break;
            case "sub":
                raised &= ~Doc.DOWN;
                break;
            default:
        }
    }

    private void plain() {
        out.kind = Doc.Kind.TEXT;
        out.level = 0;
        out.indent = 0;
        out.quotes = 0;
        out.align = Doc.Align.START;
        out.marker = null;
        out.style = 0;
        out.color = 0;
    }

    /** All properties of the paragraph are known: what follows is its text. */
    private void start() {
        if (para.started) return;
        para.started = true;
        Style s = para.style == null ? new Style() : para.style;
        plain();
        int outline = para.outline >= 0 ? para.outline : s.outline;
        if (outline >= 0 && outline < 9) {
            out.kind = Doc.Kind.HEADING;
            out.level = Math.min(6, outline + 1);
        }
        out.align = para.align != null ? para.align : s.align != null ? s.align : Doc.Align.START;
        out.quotes = s.quote ? 1 : 0;
        int number = para.numbered ? para.number : s.number, level = Math.max(0, Math.min(8, para.numbered ? para.level : s.level));
        if (number > 0) {
            out.marker = marker(number, level);
            if (out.kind != Doc.Kind.HEADING) out.indent = level;
        } else if (out.kind != Doc.Kind.HEADING) {
            out.indent = para.indent;
        }
        if (para.page && tables.isEmpty()) out.page();
    }

    private void text(String s) {
        if ((on & HIDDEN) != 0) return;
        for (int i = 0; i < fields.size(); i++) if (!results.get(i)) return;
        if ((on & CAPITALS) != 0) s = s.toUpperCase(Locale.getDefault());
        out.style = on & ~(HIDDEN | CAPITALS) | raised;
        // A heading is large and bold anyway.
        if (out.kind == Doc.Kind.HEADING) out.style &= ~Doc.BOLD;
        out.color = color;
        out.add(s);
    }

    private void field(String what) {
        if (what.equals("begin")) {
            fields.add(new StringBuilder());
            results.add(false);
            fieldLinks.add(out.link);
        } else if (!fields.isEmpty()) {
            int i = fields.size() - 1;
            if (what.equals("separate")) {
                results.set(i, true);
                String s = fields.get(i).toString().trim();
                if (s.toUpperCase(Locale.ROOT).startsWith("HYPERLINK")) {
                    int a = s.indexOf('"'), b = s.indexOf('"', a + 1);
                    String to = a > 0 && b > a ? s.substring(a + 1, b) : "";
                    if (s.contains("\\l")) out.link = doc.link("#" + to);
                    else if (Parts.follows(to)) out.link = doc.link(to);
                }
            } else if (what.equals("end")) {
                out.link = fieldLinks.remove(i);
                fields.remove(i);
                results.remove(i);
            }
        }
    }

    private static final Set<String> SHOWN = new HashSet<>(Arrays.asList("png", "jpg", "jpeg", "gif", "bmp", "webp", "svg", "heic"));

    private void picture(Tags t) throws IOException {
        String what = t.name, name = null, shows = "";
        int w = 0, h = 0;
        boolean unknown = false;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE && t.name.equals(what)) break;
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "extent":
                    w = t.number("cx", 0) / 9525;
                    h = t.number("cy", 0) / 9525;
                    break;
                case "docPr":
                    shows = t.get("descr", "");
                    break;
                case "blip":
                case "imagedata":
                    Parts.Link l = links.get(t.get("r:embed", t.get("r:id", "")));
                    if (l == null || l.outside) break;
                    String e = l.to.substring(l.to.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
                    if (SHOWN.contains(e)) name = l.to;
                    else unknown = true;
                    break;
                case "txbxContent":
                    // Text in a shape.
                    int on = this.on, color = this.color;
                    outer.add(para);
                    para = new Para();
                    body(t, "txbxContent");
                    para = outer.remove(outer.size() - 1);
                    this.on = on;
                    this.color = color;
                    break;
                case "Fallback":
                    if (name != null || !unknown) t.skip();
                    break;
                case "chart":
                    doc.miss("Charts aren't shown.");
                    break;
                default:
            }
        }
        if (name != null) out.picture(name, w, h, Doc.oneLine(shows));
        else if (unknown) doc.miss("Pictures in old Windows formats (WMF, EMF) aren't shown.");
    }

    private void notes(String folder) throws IOException {
        out.end();
        plain();
        out.rule();
        Map<String, Integer> wanted = new HashMap<>();
        for (int i = 0; i < notes.size(); i++) wanted.putIfAbsent(notes.get(i), i + 1);
        for (String file : new String[]{"footnotes", "endnotes"}) {
            String part = folder + file + ".xml";
            Tags t = Parts.xml(zip, part, stop);
            if (t == null) continue;
            links = Parts.links(zip, part, stop);
            for (int k; (k = t.next()) != Tags.END && !out.full(); ) {
                if (k != Tags.OPEN || !t.name.equals("footnote") && !t.name.equals("endnote") || t.empty) continue;
                Integer n = wanted.get(t.name.charAt(0) + t.get("id", ""));
                if (n == null) {
                    t.skip();
                    continue;
                }
                String until = t.name;
                plain();
                out.anchor("#note-" + n);
                int first = doc.blocks.size();
                body(t, until);
                if (first >= doc.blocks.size()) continue;
                doc.blocks.get(first).marker = n + ".";
                Doc.trimStart(doc.blocks.get(first));
            }
        }
    }
}
