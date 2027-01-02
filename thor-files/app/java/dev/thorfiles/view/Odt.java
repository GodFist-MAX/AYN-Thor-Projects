package dev.thorfiles.view;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads the text of OpenDocument files: letters, and what is written on slides. */
final class Odt {
    private static final class Style {
        String based;
        int on, off, color, outline;
        Doc.Align align;
        String list;
        boolean page, hidden, title, seen;
    }

    private static final class Level {
        String format = "", before = "", after = "", point;
        int start = 1, shown = 1;
    }

    private static final class ListAt {
        String style, id, before;
        int number;
        boolean started;
    }

    private final Zip zip;
    private final Doc doc;
    private final Doc.Writer out;
    private final Stop stop;
    /** By the family and the name. */
    private final Map<String, Style> styles = new HashMap<>();
    private final Map<String, Level[]> lists = new HashMap<>();
    private final Map<String, byte[]> inside = new HashMap<>();
    private final List<List<Doc.Block>> notes = new ArrayList<>();
    private final List<ListAt> list = new ArrayList<>();
    private final Map<String, int[]> counted = new HashMap<>();
    private int tables, slides;
    private String marker;

    private Odt(Zip zip, Doc doc, Stop stop) {
        this.zip = zip;
        this.doc = doc;
        this.stop = stop;
        out = new Doc.Writer(doc);
    }

    static void read(Zip zip, Doc doc, Stop stop) throws IOException {
        locks(zip, stop);
        Odt o = new Odt(zip, doc, stop);
        doc.pictures = name -> {
            byte[] b = o.inside.get(name);
            if (b != null) return b;
            Zip.Entry e = zip.get(name);
            return e == null ? null : zip.bytes(e, Parts.MOST_PICTURE, Stop.NEVER);
        };
        o.part(Parts.xml(zip, "styles.xml", stop), false);
        Tags t = Parts.xml(zip, "content.xml", stop);
        if (t == null) throw Zip.damaged();
        o.part(t, true);
        o.part(Parts.xml(zip, "meta.xml", stop), false);
        o.end();
    }

    /** Locked files can be unpacked, but what comes out is noise. */
    static void locks(Zip zip, Stop stop) throws IOException {
        Tags t = Parts.xml(zip, "META-INF/manifest.xml", stop);
        if (t == null) return;
        for (int k; (k = t.next()) != Tags.END; ) if (k == Tags.OPEN && t.name.equals("encryption-data")) throw new SourceException(SourceException.Kind.LOCKED, "This document is locked with a password.");
    }

    /** A document that is one XML file. */
    static void flat(Reader in, Doc doc, Stop stop) throws IOException {
        Odt o = new Odt(null, doc, stop);
        doc.pictures = o.inside::get;
        o.part(new Tags(in, false), true);
        o.end();
    }

    private void end() {
        out.end();
        plain();
        if (!notes.isEmpty()) {
            out.rule();
            for (int i = 0; i < notes.size(); i++) {
                doc.anchors.put("#note-" + (i + 1), doc.blocks.size());
                List<Doc.Block> n = notes.get(i);
                if (!n.isEmpty()) {
                    n.get(0).marker = i + 1 + ".";
                    Doc.trimStart(n.get(0));
                }
                doc.blocks.addAll(n);
            }
        }
        if (doc.chapters.isEmpty()) doc.chaptersFromHeadings();
    }

    private void part(Tags t, boolean body) throws IOException {
        if (t == null) return;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "style":
                case "default-style":
                    if (t.prefix.equals("style")) style(t);
                    break;
                case "list-style":
                    listStyle(t);
                    break;
                case "title":
                    if (t.prefix.equals("dc")) doc.title = Doc.oneLine(t.inner());
                    break;
                case "creator": case "initial-creator":
                    String who = Doc.oneLine(t.inner());
                    if (!who.isEmpty()) doc.author = who;
                    break;
                case "master-styles":
                    t.skip();
                    break;
                case "body":
                    if (!body) {
                        t.skip();
                        break;
                    }
                    for (Style s : styles.values()) settle(s, 0);
                    text(t, "body");
                    return;
                default:
            }
        }
    }

    private void style(Tags t) throws IOException {
        Style s = new Style();
        String family = t.get("family", "");
        if (t.name.equals("style")) styles.put(family + " " + t.get("style:name", ""), s);
        String based = t.get("parent-style-name");
        if (based != null) s.based = family + " " + based;
        s.outline = t.number("default-outline-level", 0);
        s.list = t.get("list-style-name");
        s.title = family.equals("paragraph") && "Title".equals(t.get("style:name"));
        if (t.empty) return;
        String until = t.name;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE && t.name.equals(until)) return;
            if (k != Tags.OPEN) continue;
            if (t.name.equals("text-properties")) {
                flag(s, Doc.BOLD, t.get("fo:font-weight"), "bold", "700");
                flag(s, Doc.ITALIC, t.get("fo:font-style"), "italic", "oblique");
                String v = t.get("text-underline-style");
                if (v != null) set(s, Doc.UNDERLINE, !v.equals("none"));
                v = t.get("text-line-through-style");
                if (v != null) set(s, Doc.STRIKE, !v.equals("none"));
                v = t.get("text-position");
                if (v != null) {
                    set(s, Doc.UP, v.startsWith("super") || v.matches("[1-9].*") && !v.startsWith("0"));
                    set(s, Doc.DOWN, v.startsWith("sub") || v.startsWith("-"));
                }
                v = t.get("fo:background-color");
                if (v != null) set(s, Doc.MARKED, !v.equals("transparent"));
                if (Doc.mono(t.get("style:font-name", t.get("fo:font-family", "")))) set(s, Doc.CODE, true);
                v = t.get("fo:color");
                if (v != null) s.color = StyleSheet.color(v.toLowerCase(Locale.ROOT));
                s.hidden = "none".equals(t.get("text:display"));
            } else if (t.name.equals("paragraph-properties")) {
                String v = t.get("text-align");
                if (v != null) s.align = v.equals("center") ? Doc.Align.CENTER : v.equals("end") || v.equals("right") ? Doc.Align.END : Doc.Align.START;
                s.page = "page".equals(t.get("break-before"));
            }
        }
    }

    private static void flag(Style s, int bit, String v, String on, String too) {
        if (v != null) set(s, bit, v.equals(on) || v.equals(too));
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

    private void settle(Style s, int depth) {
        if (s.seen) return;
        s.seen = true;
        Style b = s.based == null ? null : styles.get(s.based);
        if (b == null || depth > 50) return;
        settle(b, depth + 1);
        s.on = s.on | b.on & ~s.off;
        s.off = s.off | b.off & ~s.on;
        if (s.align == null) s.align = b.align;
        if (s.color == 0) s.color = b.color;
        if (s.outline == 0) s.outline = b.outline;
        if (s.list == null) s.list = b.list;
        s.hidden |= b.hidden;
        s.title |= b.title;
    }

    private void listStyle(Tags t) throws IOException {
        Level[] all = new Level[10];
        lists.put(t.get("style:name", ""), all);
        if (t.empty) return;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE && t.name.equals("list-style")) return;
            if (k != Tags.OPEN || !t.name.startsWith("list-level-style")) continue;
            int n = t.number("text:level", 0) - 1;
            if (n < 0 || n > 9) continue;
            Level l = all[n] = new Level();
            if (t.name.endsWith("bullet")) {
                String p = t.get("bullet-char", "");
                char c = p.isEmpty() ? 0 : p.charAt(0);
                l.point = c == 0 || c >= 0xE000 && c < 0xF900 || c == 'o' ? Lists.point(n) : p;
            } else {
                l.format = t.get("num-format", "");
                l.before = t.get("num-prefix", "");
                l.after = t.get("num-suffix", "");
                l.start = t.number("start-value", 1);
                l.shown = t.number("display-levels", 1);
            }
        }
    }

    private static String format(String f) {
        switch (f) {
            case "a":
                return "lowerLetter";
            case "A":
                return "upperLetter";
            case "i":
                return "lowerRoman";
            case "I":
                return "upperRoman";
            case "":
                return "none";
            default:
                return "decimal";
        }
    }

    private void plain() {
        out.kind = Doc.Kind.TEXT;
        out.level = 0;
        out.indent = 0;
        out.align = Doc.Align.START;
        out.style = 0;
        out.color = 0;
        out.link = -1;
    }

    private static final class Look {
        int style, color, link;
        String tag;
    }

    /** Reads up to the end of the tag until, which is open. */
    private void text(Tags t, String until) throws IOException {
        List<Look> open = new ArrayList<>();
        int depth = 1, n = 0;
        boolean in = false;
        for (int k; (k = t.next()) != Tags.END && !out.full(); ) {
            if ((++n & 1023) == 0) stop.check();
            if (k == Tags.TEXT) {
                if (!in) continue;
                // At the start of a paragraph a space means nothing, but it does at the start of a line.
                if (out.broken() && !t.text.isEmpty() && t.text.charAt(0) <= ' ') out.add(" ");
                out.flow(t.text);
                continue;
            }
            if (k == Tags.CLOSE) {
                if (t.name.equals(until) && --depth == 0) return;
                if (t.name.equals("span") || t.name.equals("a") || t.name.equals("ruby-text")) {
                    if (!open.isEmpty()) {
                        Look l = open.remove(open.size() - 1);
                        out.style = l.style;
                        out.color = l.color;
                        out.link = l.link;
                    }
                } else if (t.name.equals("p") || t.name.equals("h")) {
                    out.end();
                    in = false;
                    open.clear();
                    plain();
                } else if (t.name.equals("list") && !list.isEmpty()) {
                    list.remove(list.size() - 1);
                    marker = null;
                } else if (t.name.equals("list-item") && marker != null) {
                    out.marker = marker;
                    out.indent = list.size() - 1;
                    out.endItem();
                    marker = null;
                    plain();
                }
                continue;
            }
            if (t.name.equals(until) && !t.empty) depth++;
            switch (t.name) {
                case "p":
                case "h":
                    out.end();
                    paragraph(t);
                    in = !t.empty;
                    if (t.empty) plain();
                    break;
                case "span":
                case "a":
                    Look l = new Look();
                    l.style = out.style;
                    l.color = out.color;
                    l.link = out.link;
                    if (!t.empty) open.add(l);
                    if (t.name.equals("a")) {
                        String to = t.get("href", "");
                        if (to.startsWith("#")) out.link = doc.link(to);
                        else if (Parts.follows(to)) out.link = doc.link(to);
                    } else {
                        look(styles.get("text " + t.get("style-name", "")));
                    }
                    break;
                case "s":
                    out.add(" ".repeat(Math.max(1, Math.min(200, t.number("c", 1)))));
                    break;
                case "tab":
                    out.add("\t");
                    break;
                case "line-break":
                    out.add("\n");
                    break;
                case "bookmark":
                case "bookmark-start":
                case "reference-mark":
                case "reference-mark-start":
                    out.anchor("#" + t.get("name", ""));
                    break;
                case "list":
                    ListAt at = new ListAt();
                    at.style = t.get("style-name");
                    if (at.style == null && !list.isEmpty()) at.style = list.get(list.size() - 1).style;
                    if (t.empty) break;
                    at.id = t.get("xml:id");
                    at.before = t.get("continue-list");
                    // A list that goes on counts from where the other one ended, or the last one of its style.
                    int[] before = at.before != null ? counted.get("#" + at.before) : "true".equals(t.get("continue-numbering")) ? counted.get(at.style) : null;
                    if (before != null && list.isEmpty()) {
                        at.number = before[0];
                        at.started = true;
                    }
                    list.add(at);
                    break;
                case "list-item":
                    item(t);
                    break;
                case "table":
                    if (!t.prefix.equals("table") || t.empty) break;
                    table(t);
                    break;
                case "frame":
                    frame(t);
                    break;
                case "note":
                    note(t);
                    break;
                case "page":
                    if (!t.prefix.equals("draw")) break;
                    slide(t);
                    break;
                case "annotation":
                    doc.miss("Comments aren't shown.");
                    t.skip();
                    break;
                case "notes":
                    int first = doc.blocks.size();
                    if (!t.empty) text(t, "notes");
                    out.end();
                    for (int i = first; i < doc.blocks.size(); i++) doc.blocks.get(i).quotes = 1;
                    if (first < doc.blocks.size() && tables == 0) doc.blocks.add(first, new Doc.Block(Doc.Kind.RULE));
                    break;
                case "tracked-changes": case "forms": case "sequence-decls": case "variable-decls": case "user-field-decls": case "annotation-end": case "ruby-text": case "desc": case "event-listeners": case "page-thumbnail":
                    t.skip();
                    break;
                default:
            }
        }
    }

    private void look(Style s) {
        if (s == null) return;
        out.style = out.style & ~s.off | s.on;
        if (s.color != 0) out.color = s.color;
    }

    private void paragraph(Tags t) {
        plain();
        Style s = styles.get("paragraph " + t.get("style-name", ""));
        boolean heading = t.name.equals("h");
        int level = heading ? t.number("outline-level", 1) : 0;
        if (s != null && s.title) {
            heading = true;
            level = 1;
        }
        if (s != null) {
            if (s.align != null) out.align = s.align;
            if (s.page && tables == 0) out.page();
            look(s);
        }
        if (heading) {
            out.kind = Doc.Kind.HEADING;
            out.level = Math.max(1, Math.min(6, level));
            out.style &= ~Doc.BOLD;
        } else {
            out.indent = Math.max(0, list.size() - 1);
        }
        out.marker = marker;
        marker = null;
    }

    private void item(Tags t) {
        if (list.isEmpty()) return;
        int depth = list.size() - 1;
        ListAt at = list.get(depth);
        Level[] all = at.style == null ? null : lists.get(at.style);
        Level l = all == null || depth > 9 ? null : all[depth];
        int start = t.number("start-value", -1);
        if (start >= 0) at.number = start;
        else if (at.started) at.number++;
        else at.number = l == null ? 1 : l.start;
        at.started = true;
        int[] so = {at.number};
        if (depth == 0) {
            counted.put(at.style, so);
            if (at.id != null) counted.put("#" + at.id, so);
            if (at.before != null) counted.put("#" + at.before, so);
        }
        if (l == null || l.point != null) {
            marker = l == null ? Lists.point(depth) : l.point;
            return;
        }
        StringBuilder b = new StringBuilder(l.before);
        for (int i = Math.max(0, depth + 1 - l.shown); i <= depth; i++) {
            Level x = all[i];
            String s = x == null || x.point != null ? "" : Lists.number(list.get(i).number, format(x.format));
            if (!s.isEmpty() && b.length() > l.before.length()) b.append('.');
            b.append(s);
        }
        b.append(l.after);
        marker = b.toString().trim().isEmpty() ? null : b.toString().trim();
    }

    private void table(Tags t) throws IOException {
        out.end();
        if (tables > 5) {
            t.skip();
            return;
        }
        tables++;
        List<ListAt> around = new ArrayList<>(list);
        list.clear();
        Doc.Table table = new Doc.Table();
        List<Doc.Cell> row = new ArrayList<>();
        boolean head = false;
        int cells = 0;
        for (int k; (k = t.next()) != Tags.END && !out.full(); ) {
            if (k == Tags.CLOSE) {
                if (t.name.equals("table")) break;
                if (t.name.equals("table-header-rows")) head = false;
                if (t.name.equals("table-row")) table.rows.add(row.toArray(new Doc.Cell[0]));
                continue;
            }
            if (k != Tags.OPEN) continue;
            if (t.name.equals("table-header-rows")) head = true;
            if (t.name.equals("table-row")) row = new ArrayList<>();
            if (!t.name.equals("table-cell")) continue;
            Doc.Cell c = new Doc.Cell();
            c.head = head;
            c.wide = t.number("number-columns-spanned", 1);
            c.high = t.number("number-rows-spanned", 1);
            int times = Math.max(1, Math.min(50, t.number("number-columns-repeated", 1)));
            if (!t.empty) {
                out.open(c);
                text(t, "table-cell");
                out.close();
            }
            for (int i = 0; i < times && row.size() < 1000 && cells++ < 500_000; i++) row.add(c);
        }
        tables--;
        list.addAll(around);
        plain();
        // The same cell can't stand in two columns.
        for (Doc.Cell[] r : table.rows) for (int i = 1; i < r.length; i++) if (r[i] == r[i - 1]) r[i] = copy(r[i]);
        out.table(table);
    }

    private static Doc.Cell copy(Doc.Cell c) {
        Doc.Cell n = new Doc.Cell();
        n.blocks.addAll(c.blocks);
        n.head = c.head;
        n.wide = c.wide;
        n.high = c.high;
        return n;
    }

    /** A picture, or a box with text in it. */
    private void frame(Tags t) throws IOException {
        int w = Parts.length(t.get("svg:width")), h = Parts.length(t.get("svg:height"));
        String title = t.get("presentation:class", ""), name = null, shows = "";
        if (t.empty) return;
        boolean unknown = false;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE && t.name.equals("frame")) break;
            if (k != Tags.OPEN) continue;
            if (t.name.equals("image")) {
                String to = t.get("href", "");
                String ending = to.substring(to.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
                if (!to.isEmpty() && !Parts.outside(to)) {
                    if (ending.equals("svm") || ending.equals("wmf") || ending.equals("emf")) unknown = true;
                    else if (name == null) name = Parts.inside(to);
                }
            } else if (t.name.equals("binary-data")) {
                String s = t.inner().replaceAll("\\s+", "");
                if (name == null && s.length() < Parts.MOST_PICTURE) {
                    try {
                        name = "inside-" + inside.size();
                        inside.put(name, Base64.getDecoder().decode(s));
                    } catch (IllegalArgumentException e) {
                        name = null;
                    }
                }
            } else if (t.name.equals("desc") || t.name.equals("title")) {
                shows = Doc.oneLine(t.inner());
            } else if (t.name.equals("text-box") && !t.empty) {
                int style = out.style, color = out.color, link = out.link;
                boolean again = !out.empty();
                out.end();
                List<ListAt> around = new ArrayList<>(list);
                list.clear();
                int first = doc.blocks.size();
                text(t, "text-box");
                if (title.equals("title") && first < doc.blocks.size()) {
                    Doc.Block b = doc.blocks.get(first);
                    b.kind = Doc.Kind.HEADING;
                    b.level = 1;
                }
                list.addAll(around);
                if (again) {
                    out.style = style;
                    out.color = color;
                    out.link = link;
                }
            } else if (t.name.equals("object") && !t.empty) {
                t.skip();
            }
        }
        if (name != null) out.picture(name, w, h, shows);
        else if (unknown) doc.miss("Pictures in old Windows formats (WMF, EMF) aren't shown.");
    }

    private void note(Tags t) throws IOException {
        if (t.empty) return;
        List<Doc.Block> n = new ArrayList<>();
        notes.add(n);
        int number = notes.size(), style = out.style, color = out.color;
        int link = out.link;
        out.style = Doc.UP;
        out.link = doc.link("#note-" + number);
        out.add(String.valueOf(number));
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE && t.name.equals("note")) break;
            if (k != Tags.OPEN) continue;
            if (t.name.equals("note-citation")) {
                t.skip();
            } else if (t.name.equals("note-body") && !t.empty) {
                // The note is written on the side, so the paragraph around it goes on behind it.
                Odt side = new Odt(zip, doc, stop);
                side.styles.putAll(styles);
                side.lists.putAll(lists);
                side.tables = 1;
                Doc.Cell c = new Doc.Cell();
                side.out.open(c);
                side.text(t, "note-body");
                side.out.close();
                n.addAll(c.blocks);
                inside.putAll(side.inside);
            }
        }
        out.style = style;
        out.color = color;
        out.link = link;
    }

    private void slide(Tags t) throws IOException {
        slides++;
        out.page();
        out.anchor("#" + t.get("draw:name", ""));
        int first = doc.blocks.size();
        if (!t.empty) text(t, "page");
        out.end();
        String title = "";
        for (int i = first; i < doc.blocks.size() && title.isEmpty(); i++) if (doc.blocks.get(i).kind == Doc.Kind.HEADING) title = Doc.oneLine(doc.blocks.get(i).text);
        doc.chapters.add(new Doc.Chapter(slides + (title.isEmpty() ? "" : ". " + title), 0, Math.max(0, Math.min(first, doc.blocks.size() - 1))));
    }
}
