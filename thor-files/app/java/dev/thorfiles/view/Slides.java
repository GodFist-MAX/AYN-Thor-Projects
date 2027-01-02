package dev.thorfiles.view;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads what is written on the slides of a PowerPoint file, slide by slide, with its pictures and notes. */
final class Slides {
    /** A shape on a slide. They are shown from top to bottom, which the file doesn't promise. */
    private static final class Shape {
        final Doc.Cell cell = new Doc.Cell();
        long x = Long.MAX_VALUE, y = Long.MAX_VALUE;
        int order;
        boolean title;
    }

    /** Shapes whose tops are this close stand next to each other; in the unit of these files, about 0.8 cm. */
    private static final long ONE_LINE = 300_000;

    private final Zip zip;
    private final Doc doc;
    private final Doc.Writer out;
    private final Stop stop;
    private Map<String, Parts.Link> links;
    private List<Shape> shapes;

    private Slides(Zip zip, Doc doc, Stop stop) {
        this.zip = zip;
        this.doc = doc;
        this.stop = stop;
        out = new Doc.Writer(doc);
    }

    static void read(Zip zip, Doc doc, Stop stop) throws IOException {
        new Slides(zip, doc, stop).read();
    }

    private void read() throws IOException {
        String main = "ppt/presentation.xml";
        for (Parts.Link l : Parts.links(zip, "", stop).values()) if (l.type.equals("officeDocument") && !l.outside) main = l.to;
        Tags t = Parts.xml(zip, main, stop);
        if (t == null) throw Zip.damaged();
        Map<String, Parts.Link> parts = Parts.links(zip, main, stop);
        List<String> files = new ArrayList<>();
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k != Tags.OPEN || !t.name.equals("sldId")) continue;
            Parts.Link l = parts.get(t.get("r:id", ""));
            if (l != null && !l.outside && files.size() < 10_000) files.add(l.to);
        }
        doc.pictures = name -> {
            Zip.Entry e = zip.get(name);
            return e == null ? null : zip.bytes(e, Parts.MOST_PICTURE, Stop.NEVER);
        };
        int n = 0;
        for (String f : files) {
            stop.check();
            if (out.full()) break;
            Tags s = Parts.xml(zip, f, stop);
            if (s == null) continue;
            n++;
            out.page();
            out.anchor("#" + f);
            int first = doc.blocks.size();
            links = Parts.links(zip, f, stop);
            Map<String, Parts.Link> own = links;
            String title = slide(s, false);
            for (Parts.Link l : own.values()) {
                if (!l.type.equals("notesSlide")) continue;
                Tags notes = Parts.xml(zip, l.to, stop);
                if (notes == null) continue;
                links = Parts.links(zip, l.to, stop);
                slide(notes, true);
            }
            if (first == doc.blocks.size()) doc.blocks.add(new Doc.Block(Doc.Kind.TEXT));
            doc.chapters.add(new Doc.Chapter(n + (title.isEmpty() ? "" : ". " + title), 0, Math.min(first, doc.blocks.size() - 1)));
        }
        if (n == 0) throw Zip.damaged();
        Tags about = Parts.xml(zip, "docProps/core.xml", stop);
        if (about == null) return;
        for (int k; (k = about.next()) != Tags.END; ) {
            if (k != Tags.OPEN) continue;
            if (about.name.equals("title")) doc.title = Doc.oneLine(about.inner());
            else if (about.name.equals("creator")) doc.author = Doc.oneLine(about.inner());
        }
    }

    private static final class Group {
        long x, y, childX, childY, wide, high, childWide, childHigh;
        int depth;
    }

    /** Gives the title of the slide. */
    private String slide(Tags t, boolean notes) throws IOException {
        shapes = new ArrayList<>();
        Shape s = null;
        boolean skip = false, properties = false;
        int depth = 0, at = 0;
        List<Group> groups = new ArrayList<>();
        for (int k; (k = t.next()) != Tags.END && !out.full(); ) {
            if (k == Tags.CLOSE) {
                if (t.name.equals("grpSp") && !groups.isEmpty()) groups.remove(groups.size() - 1);
                if (s != null && (t.name.equals("sp") || t.name.equals("pic") || t.name.equals("graphicFrame") || t.name.equals("cxnSp")) && --depth == 0) {
                    plain();
                    out.close();
                    if (!skip && !s.cell.blocks.isEmpty()) shapes.add(s);
                    s = null;
                }
                continue;
            }
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "grpSp":
                    groups.add(new Group());
                    break;
                case "sp": case "pic": case "graphicFrame": case "cxnSp":
                    if (t.empty) break;
                    if (depth++ > 0) break;
                    s = new Shape();
                    s.order = at++;
                    skip = notes;
                    out.open(s.cell);
                    plain();
                    break;
                case "ph":
                    String type = t.get("type", "");
                    if (s == null) break;
                    if (notes) skip = !type.equals("body");
                    else if (type.equals("dt") || type.equals("ftr") || type.equals("sldNum") || type.equals("hdr")) skip = true;
                    s.title = type.equals("title") || type.equals("ctrTitle");
                    break;
                case "off":
                    if (s != null && s.x == Long.MAX_VALUE) {
                        s.x = t.number("x", 0);
                        s.y = t.number("y", 0);
                        for (int i = groups.size() - 1; i >= 0; i--) {
                            Group g = groups.get(i);
                            s.x = g.x + (long) ((double) (s.x - g.childX) * g.wide / Math.max(1, g.childWide));
                            s.y = g.y + (long) ((double) (s.y - g.childY) * g.high / Math.max(1, g.childHigh));
                        }
                    } else if (s == null && !groups.isEmpty()) {
                        groups.get(groups.size() - 1).x = t.number("x", 0);
                        groups.get(groups.size() - 1).y = t.number("y", 0);
                    }
                    break;
                case "ext":
                    if (s != null || groups.isEmpty() || t.get("cx") == null) break;
                    groups.get(groups.size() - 1).wide = t.number("cx", 0);
                    groups.get(groups.size() - 1).high = t.number("cy", 0);
                    break;
                case "chOff":
                    if (groups.isEmpty()) break;
                    groups.get(groups.size() - 1).childX = t.number("x", 0);
                    groups.get(groups.size() - 1).childY = t.number("y", 0);
                    break;
                case "chExt":
                    if (groups.isEmpty()) break;
                    groups.get(groups.size() - 1).childWide = t.number("cx", 0);
                    groups.get(groups.size() - 1).childHigh = t.number("cy", 0);
                    break;
                case "txBody":
                    if (s != null && !t.empty) text(t, "txBody", s.title);
                    break;
                case "tbl":
                    if (s != null && !t.empty) table(t);
                    break;
                case "blip":
                    Parts.Link l = links.get(t.get("r:embed", ""));
                    if (s == null || l == null || l.outside) break;
                    String e = l.to.substring(l.to.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
                    if (e.equals("wmf") || e.equals("emf")) doc.miss("Pictures in old Windows formats (WMF, EMF) aren't shown.");
                    else out.picture(l.to, 0, 0, "");
                    break;
                case "chart":
                    doc.miss("Charts aren't shown.");
                    break;
                case "relIds":
                    doc.miss("Diagrams (SmartArt) aren't shown.");
                    break;
                case "Fallback": case "extLst": case "timing": case "transition":
                    t.skip();
                    break;
                default:
            }
        }
        if (s != null) out.close();
        // Shapes without a place of their own have it from the layout: the title is at the top, the rest follows.
        shapes.sort(Comparator.comparingInt((Shape x) -> x.title ? 0 : x.y == Long.MAX_VALUE ? 1 : 2).thenComparingLong(x -> x.y == Long.MAX_VALUE ? 0 : x.y / ONE_LINE).thenComparingLong(x -> x.x).thenComparingInt(x -> x.order));
        String title = "";
        if (notes && !shapes.isEmpty()) out.rule();
        for (Shape x : shapes) {
            if (x.title && title.isEmpty()) title = Doc.oneLine(all(x.cell));
            for (Doc.Block b : x.cell.blocks) {
                if (notes) b.quotes = 1;
                if (doc.blocks.size() < Doc.MOST_BLOCKS) doc.blocks.add(b);
            }
        }
        return title;
    }

    private static String all(Doc.Cell c) {
        StringBuilder s = new StringBuilder();
        for (Doc.Block b : c.blocks) s.append(b.text).append(' ');
        return s.toString();
    }

    private void plain() {
        out.kind = Doc.Kind.TEXT;
        out.level = 0;
        out.indent = 0;
        out.marker = null;
        out.align = Doc.Align.START;
        out.style = 0;
        out.color = 0;
        out.link = -1;
    }

    private void text(Tags t, String until, boolean title) throws IOException {
        int[] numbers = new int[9];
        boolean run = false;
        int level = 0;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE) {
                if (t.name.equals(until)) break;
                if (t.name.equals("p")) {
                    if (out.empty()) out.marker = null;
                    out.end();
                    plain();
                }
                if (t.name.equals("r") || t.name.equals("fld")) {
                    out.style = 0;
                    out.color = 0;
                    out.link = -1;
                    run = false;
                }
                continue;
            }
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "p":
                    plain();
                    level = 0;
                    if (title) {
                        out.kind = Doc.Kind.HEADING;
                        out.level = 1;
                    }
                    break;
                case "pPr":
                    level = Math.max(0, Math.min(8, t.number("lvl", 0)));
                    out.indent = level;
                    String a = t.get("algn", "");
                    out.align = a.equals("ctr") ? Doc.Align.CENTER : a.equals("r") ? Doc.Align.END : Doc.Align.START;
                    if (level > 0) out.marker = Lists.point(level);
                    break;
                case "buNone":
                    out.marker = null;
                    break;
                case "buChar":
                    String c = t.get("char", "");
                    out.marker = c.isEmpty() || c.charAt(0) >= 0xE000 && c.charAt(0) < 0xF900 || c.equals("\u00A7") ? Lists.point(level) : c;
                    break;
                case "buAutoNum":
                    String how = t.get("type", "");
                    int n = numbers[level] = numbers[level] == 0 ? t.number("startAt", 1) : numbers[level] + 1;
                    for (int i = level + 1; i < 9; i++) numbers[i] = 0;
                    out.marker = Lists.number(n, how.startsWith("alphaLc") ? "lowerLetter" : how.startsWith("alphaUc") ? "upperLetter" : how.startsWith("romanLc") ? "lowerRoman" : how.startsWith("romanUc") ? "upperRoman" : "decimal") + (how.contains("Paren") ? ")" : ".");
                    break;
                case "r": case "fld":
                    run = true;
                    break;
                case "rPr":
                    if (!run) break;
                    String u = t.get("u", "none"), strike = t.get("strike", "noStrike");
                    int up = t.number("baseline", 0);
                    out.style = (!title && on(t.get("b")) ? Doc.BOLD : 0) | (on(t.get("i")) ? Doc.ITALIC : 0) | (u.equals("none") ? 0 : Doc.UNDERLINE) | (strike.equals("noStrike") ? 0 : Doc.STRIKE) | (up > 0 ? Doc.UP : up < 0 ? Doc.DOWN : 0);
                    break;
                case "srgbClr":
                    if (run) out.color = StyleSheet.color("#" + t.get("val", "").toLowerCase(Locale.ROOT));
                    break;
                case "hlinkClick":
                    Parts.Link l = links.get(t.get("r:id", ""));
                    if (l != null && (l.type.equals("slide") || Parts.follows(l.to))) out.link = doc.link(l.type.equals("slide") ? "#" + l.to : l.to);
                    break;
                case "t":
                    out.add(t.inner());
                    break;
                case "br":
                    out.add("\n");
                    break;
                case "endParaRPr":
                    t.skip();
                    break;
                default:
            }
        }
        out.end();
    }

    private static boolean on(String v) {
        return v != null && !v.equals("0") && !v.equals("false");
    }

    private void table(Tags t) throws IOException {
        Doc.Table table = new Doc.Table();
        List<Doc.Cell> row = new ArrayList<>();
        boolean head = false;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE) {
                if (t.name.equals("tbl")) break;
                if (t.name.equals("tr")) table.rows.add(row.toArray(new Doc.Cell[0]));
                continue;
            }
            if (k != Tags.OPEN) continue;
            if (t.name.equals("tblPr")) head = on(t.get("firstRow"));
            if (t.name.equals("tr")) row = new ArrayList<>();
            if (!t.name.equals("tc") || t.empty) continue;
            Doc.Cell c = new Doc.Cell();
            c.head = head && table.rows.isEmpty();
            c.wide = t.number("gridSpan", 1);
            c.high = t.number("rowSpan", 1);
            boolean goesOn = on(t.get("hMerge")) || on(t.get("vMerge"));
            out.open(c);
            text(t, "tc", false);
            out.close();
            if (!goesOn && row.size() < 1000) row.add(c);
        }
        plain();
        out.table(table);
    }
}
