package dev.thorfiles.view;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads a book in the FictionBook format, which is one XML file with its pictures inside. */
final class Fb2 {
    private final Tags t;
    private final Doc doc;
    private final Doc.Writer out;
    private final Stop stop;
    private final Map<String, String> pictures = new HashMap<>();

    private Fb2(Reader in, Doc doc, Stop stop) {
        t = new Tags(in, false);
        this.doc = doc;
        this.stop = stop;
        out = new Doc.Writer(doc);
    }

    static void read(Reader in, Doc doc, Stop stop) throws IOException {
        Fb2 f = new Fb2(in, doc, stop);
        doc.pictures = name -> {
            String s = f.pictures.get(name);
            if (s == null) return null;
            try {
                return Base64.getMimeDecoder().decode(s);
            } catch (IllegalArgumentException e) {
                return null;
            }
        };
        f.read();
    }

    private static final class Look {
        final int style, link;

        Look(int style, int link) {
            this.style = style;
            this.link = link;
        }
    }

    private void read() throws IOException {
        int depth = 0, title = 0, n = 0, tables = 0;
        boolean body = false, notes = false, about = false, poem = false;
        String cover = null;
        StringBuilder head = new StringBuilder();
        List<Look> open = new ArrayList<>();
        List<String> author = new ArrayList<>();
        Doc.Table table = null;
        List<Doc.Cell> row = null;
        for (int k; (k = t.next()) != Tags.END && !out.full(); ) {
            if ((++n & 1023) == 0) stop.check();
            if (k == Tags.TEXT) {
                if (!body) continue;
                if (title > 0) head.append(t.text);
                // Between the paragraphs there are only line breaks.
                if (!out.empty() || !t.text.trim().isEmpty()) out.flow(t.text);
                continue;
            }
            boolean opens = k == Tags.OPEN;
            switch (t.name) {
                case "title-info":
                    about = opens;
                    break;
                case "book-title":
                    if (opens && about) doc.title = Doc.oneLine(t.inner());
                    break;
                case "author":
                    if (!about || body) break;
                    if (opens) {
                        author.clear();
                    } else {
                        String who = Doc.oneLine(String.join(" ", author));
                        if (!who.isEmpty()) doc.author = doc.author.isEmpty() ? who : Doc.oneLine(doc.author + ", " + who);
                    }
                    break;
                case "first-name": case "middle-name": case "last-name": case "nickname":
                    if (opens && about && (!t.name.equals("nickname") || author.isEmpty())) author.add(t.inner().trim());
                    break;
                case "coverpage":
                    break;
                case "image":
                    if (!opens) break;
                    String href = t.get("href", "");
                    if (!href.startsWith("#")) break;
                    if (body) out.picture(href.substring(1), 0, 0, Doc.oneLine(t.get("alt", "")));
                    else if (about && cover == null) cover = href.substring(1);
                    break;
                case "body":
                    body = opens;
                    if (!opens) {
                        out.end();
                        break;
                    }
                    notes = "notes".equals(t.get("name")) || "comments".equals(t.get("name"));
                    if (cover != null) {
                        out.picture(cover, 0, 0, "");
                        out.end();
                        cover = null;
                    }
                    out.page();
                    depth = 0;
                    break;
                case "section":
                    if (!body) break;
                    out.end();
                    depth += opens ? 1 : -1;
                    if (opens && depth == 1 && !notes) out.page();
                    if (opens && t.get("id") != null) out.anchor("#" + t.get("id"));
                    break;
                case "title":
                    if (!body) break;
                    out.end();
                    if (opens && !t.empty) {
                        title++;
                        head.setLength(0);
                        out.kind = Doc.Kind.HEADING;
                        out.level = poem ? 6 : Math.max(1, Math.min(6, depth + 1));
                        out.align = Doc.Align.CENTER;
                    } else if (!opens) {
                        title = 0;
                        plain(poem);
                        String s = Doc.oneLine(head.toString());
                        if (!s.isEmpty() && !notes && !poem) doc.chapters.add(new Doc.Chapter(s, Math.max(0, depth - 1), Math.max(0, doc.blocks.size() - lines)));
                        lines = 0;
                    }
                    break;
                case "p": case "subtitle": case "v": case "text-author": case "date":
                    if (!body) break;
                    boolean any = !out.empty();
                    if (opens) {
                        out.end();
                        if (t.get("id") != null) out.anchor("#" + t.get("id"));
                        if (t.name.equals("subtitle")) {
                            out.style |= Doc.BOLD;
                            out.align = Doc.Align.CENTER;
                        }
                        if (t.name.equals("text-author")) {
                            out.style |= Doc.ITALIC;
                            out.align = Doc.Align.END;
                        }
                    } else {
                        out.end();
                        if (title > 0 && any) {
                            lines++;
                            head.append(' ');
                        }
                        open.clear();
                        out.link = -1;
                        out.style = 0;
                        if (title == 0) plain(poem);
                    }
                    break;
                case "empty-line":
                    if (body && opens) {
                        out.end();
                        out.add("\u00A0");
                        out.end();
                    }
                    break;
                case "epigraph": case "cite": case "annotation":
                    if (!body) break;
                    out.end();
                    out.quotes = Math.max(0, out.quotes + (opens ? 1 : -1));
                    break;
                case "poem":
                    if (!body) break;
                    out.end();
                    poem = opens;
                    plain(poem);
                    break;
                case "stanza":
                    if (!body || opens) break;
                    out.end();
                    out.add("\u00A0");
                    out.end();
                    break;
                case "strong":
                    look(open, opens, Doc.BOLD);
                    break;
                case "emphasis":
                    look(open, opens, Doc.ITALIC);
                    break;
                case "strikethrough":
                    look(open, opens, Doc.STRIKE);
                    break;
                case "sup":
                    look(open, opens, Doc.UP);
                    break;
                case "sub":
                    look(open, opens, Doc.DOWN);
                    break;
                case "code":
                    look(open, opens, Doc.CODE);
                    break;
                case "a":
                    String to = opens ? t.get("href", "") : "";
                    look(open, opens, opens && "note".equals(t.get("type")) ? Doc.UP : 0);
                    if (opens && (to.startsWith("#") || Parts.follows(to))) out.link = doc.link(to);
                    break;
                case "table":
                    if (!body) break;
                    out.end();
                    if (opens && tables++ == 0) table = new Doc.Table();
                    if (!opens && --tables == 0 && table != null) {
                        out.table(table);
                        table = null;
                    }
                    break;
                case "tr":
                    if (table == null) break;
                    if (opens) {
                        row = new ArrayList<>();
                    } else if (row != null && !row.isEmpty()) {
                        table.rows.add(row.toArray(new Doc.Cell[0]));
                        row = null;
                    }
                    break;
                case "td": case "th":
                    if (row == null || t.empty) break;
                    if (opens) {
                        Doc.Cell c = new Doc.Cell();
                        c.head = t.name.equals("th");
                        c.wide = t.number("colspan", 1);
                        c.high = t.number("rowspan", 1);
                        row.add(c);
                        out.open(c);
                        inCell = true;
                    } else if (inCell) {
                        out.close();
                        inCell = false;
                    }
                    break;
                case "binary":
                    if (!opens) break;
                    String id = t.get("id", ""), data = t.inner();
                    if (!id.isEmpty() && data.length() < Parts.MOST_PICTURE) pictures.putIfAbsent(id, data);
                    break;
                default:
            }
        }
        if (inCell) out.close();
        out.end();
        if (doc.blocks.isEmpty()) throw Zip.damaged();
        if (doc.chapters.isEmpty()) doc.chaptersFromHeadings();
    }

    /** How many blocks the title so far has. */
    private int lines;
    private boolean inCell;

    private void plain(boolean poem) {
        out.kind = Doc.Kind.TEXT;
        out.level = 0;
        out.align = Doc.Align.START;
        out.indent = poem ? 1 : 0;
    }

    private void look(List<Look> open, boolean opens, int style) {
        if (opens && !t.empty && open.size() < 1000) {
            open.add(new Look(out.style, out.link));
            out.style |= style;
        } else if (!opens && !open.isEmpty()) {
            Look l = open.remove(open.size() - 1);
            out.style = l.style;
            out.link = l.link;
        }
    }
}
