package dev.thorfiles.view;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads the text of a web page. Scripts, forms and everything from the internet stay out, so a page can only show what is
 * in the file and next to it.
 */
final class Html {
    /** Makes the address in a link or a picture one that the document understands; null if it leads nowhere. */
    interface Addresses {
        /** The name of a picture for {@link Doc.Pictures}. */
        String picture(String address);

        String link(String address);

        /** A style sheet, or null. */
        String sheet(String address) throws IOException;
    }

    private static final int MOST_DEEP = 400, MOST_TABLES = 4;
    private static final Set<String> BLOCKS = set("p div section article header footer main aside nav address figure figcaption center details summary fieldset legend form dl dt dd h1 h2 h3 h4 h5 h6 ul ol menu dir li blockquote "
            + "pre table caption body html hgroup search optgroup");
    /** They end with everything in them. */
    private static final Set<String> ROWS = set("tbody thead tfoot tr td th");
    private static final Set<String> SKIPPED = set("script style head template noembed noframes iframe object applet canvas select datalist textarea button audio video math-annotation annotation annotation-xml");

    private static Set<String> set(String words) {
        return new HashSet<>(Arrays.asList(words.split(" ")));
    }

    /** What an open tag changes, so that its end brings it back. */
    private static final class Frame {
        final String name;
        int style, color, link, level, indent, hang, quotes;
        /** The looks that the tag itself turned on. */
        int added;
        Doc.Kind kind;
        Doc.Align align;
        String language;
        boolean kept, upper, block;
        /** For a list: its next number, or -1 for points. */
        int number;
        boolean list;
        Doc.Table table;
        List<Doc.Cell> row;
        Doc.Cell cell;

        Frame(String name) {
            this.name = name;
        }
    }

    private final Doc.Writer out;
    private final Doc doc;
    private final Tags t;
    private final Addresses to;
    private final StyleSheet sheet;
    private final String anchors;
    private final List<Frame> open = new ArrayList<>();
    private final Stop stop;
    private boolean kept, upper;
    private int tables, ignored;
    private String title = "";

    /** anchors: what stands in front of the names that links in this page lead to. */
    Html(Reader in, Doc doc, Doc.Writer out, Addresses to, StyleSheet sheet, String anchors, Stop stop) {
        this.out = out;
        this.doc = doc;
        this.to = to;
        this.sheet = sheet;
        this.anchors = anchors;
        this.stop = stop;
        t = new Tags(in, true);
    }

    /** Gives the page's title, or "". */
    String read() throws IOException {
        int n = 0;
        for (int k; (k = t.next()) != Tags.END && !out.full(); ) {
            if ((++n & 255) == 0) stop.check();
            if (k == Tags.TEXT) text(t.text);
            else if (k == Tags.OPEN) open();
            else close(t.name);
        }
        while (!open.isEmpty()) pop();
        out.end();
        out.style = 0;
        out.color = 0;
        out.link = -1;
        return title;
    }

    private void text(String s) {
        if (upper) s = s.toUpperCase(Locale.ROOT);
        if (kept) {
            out.add(s.replace("\r\n", "\n").replace('\r', '\n'));
            return;
        }
        Frame f = top();
        // Spaces between rows and cells aren't text.
        if (f != null && f.table != null && s.trim().isEmpty()) return;
        out.flow(s);
    }

    private Frame top() {
        return open.isEmpty() ? null : open.get(open.size() - 1);
    }

    private void open() throws IOException {
        String n = t.name;
        if (n.equals("head")) {
            head();
            return;
        }
        if (n.equals("title")) {
            title = Doc.oneLine(t.inner());
            return;
        }
        if (SKIPPED.contains(n)) {
            if (n.equals("video") || n.equals("audio")) doc.miss("Films and sounds in the document aren't played here.");
            if (n.equals("style")) style();
            else t.skip();
            return;
        }
        if (n.equals("link")) {
            linked();
            return;
        }
        if (n.equals("svg") && !t.empty) {
            drawing();
            return;
        }
        String id = t.get("id");
        StyleSheet.Look l = sheet.of(n, t.get("class"), id, t.get("style"));
        if (l != null && Boolean.TRUE.equals(l.hidden) || t.get("hidden") != null) {
            out.anchor(id == null ? null : anchors + id);
            t.skip();
            return;
        }
        if (n.equals("br")) {
            out.add("\n");
            return;
        }
        if (n.equals("wbr")) {
            out.add("\u200B");
            return;
        }
        if (n.equals("hr")) {
            out.rule();
            return;
        }
        if (n.equals("img") || n.equals("image")) {
            picture();
            return;
        }
        if (n.equals("input")) {
            if ("checkbox".equals(t.get("type"))) out.add(t.get("checked") != null ? "\u2611 " : "\u2610 ");
            return;
        }
        if (t.empty) {
            if (id != null) out.anchor(anchors + id);
            return;
        }
        implied(n);
        if (open.size() >= MOST_DEEP) {
            ignored++;
            return;
        }
        Frame f = new Frame(n);
        f.style = out.style;
        f.color = out.color;
        f.link = out.link;
        f.level = out.level;
        f.indent = out.indent;
        f.hang = out.hang;
        f.quotes = out.quotes;
        f.kind = out.kind;
        f.align = out.align;
        f.language = out.language;
        f.kept = kept;
        f.upper = upper;
        f.block = BLOCKS.contains(n);
        if (f.block) out.end();
        if (l != null && l.page && tables == 0) out.page();
        if (id != null) out.anchor(anchors + id);
        open.add(f);
        String align = t.get("align");
        if (align != null) align(align);
        start(f);
        if (l != null) {
            out.style = out.style & ~l.off | l.on;
            if (l.align != null && f.block) out.align = l.align;
            if (l.color != 0) out.color = l.color;
            if (l.kept != null) kept = l.kept;
            if (l.upper != null) upper = l.upper;
        }
        f.added = out.style & ~f.style;
    }

    private void align(String a) {
        out.align = a.equalsIgnoreCase("center") || a.equalsIgnoreCase("middle") ? Doc.Align.CENTER : a.equalsIgnoreCase("right") ? Doc.Align.END : Doc.Align.START;
    }

    private void start(Frame f) {
        switch (f.name) {
            case "h1": case "h2": case "h3": case "h4": case "h5": case "h6":
                out.kind = Doc.Kind.HEADING;
                out.level = f.name.charAt(1) - '0';
                break;
            case "b": case "strong": case "dt": case "th": case "summary": case "caption":
                out.style |= Doc.BOLD;
                if (f.name.equals("th")) cell(f);
                if (f.name.equals("caption")) out.align = Doc.Align.CENTER;
                break;
            case "i": case "em": case "cite": case "var": case "dfn": case "address":
                out.style |= Doc.ITALIC;
                break;
            case "u": case "ins":
                out.style |= Doc.UNDERLINE;
                break;
            case "s": case "strike": case "del":
                out.style |= Doc.STRIKE;
                break;
            case "code": case "kbd": case "samp": case "tt":
                out.style |= Doc.CODE;
                if (out.kind == Doc.Kind.CODE && out.empty()) out.language = language(t.get("class"), out.language);
                break;
            case "sup":
                out.style |= Doc.UP;
                break;
            case "sub":
                out.style |= Doc.DOWN;
                break;
            case "small":
                out.style |= Doc.SMALL;
                break;
            case "big":
                out.style |= Doc.BIG;
                break;
            case "mark":
                out.style |= Doc.MARKED;
                break;
            case "font":
                int c = StyleSheet.color(t.get("color", "").trim().toLowerCase(Locale.ROOT));
                if (c != 0) out.color = c;
                break;
            case "center":
                out.align = Doc.Align.CENTER;
                break;
            case "figure": case "figcaption":
                if (f.name.equals("figcaption")) out.style |= Doc.SMALL;
                break;
            case "q":
                out.add("\u201C");
                break;
            case "rt": case "rp":
                if (f.name.equals("rt")) out.add("(");
                break;
            case "dd":
                out.indent++;
                break;
            case "blockquote":
                out.quotes++;
                break;
            case "pre": case "listing": case "xmp": case "plaintext":
                out.kind = Doc.Kind.CODE;
                out.language = language(t.get("class"), null);
                kept = true;
                break;
            case "ul": case "ol": case "menu": case "dir":
                f.list = true;
                f.number = f.name.equals("ol") ? t.number("start", 1) : -1;
                if (inList()) out.indent++;
                break;
            case "li":
                item();
                out.hang = 1;
                break;
            case "a":
                String href = t.get("href"), name = t.get("name");
                if (name != null) out.anchor(anchors + name);
                String at = href == null ? null : to.link(href.trim());
                if (at != null) out.link = doc.link(at);
                break;
            case "table":
                if (tables < MOST_TABLES) {
                    tables++;
                    f.table = new Doc.Table();
                    plain();
                }
                break;
            case "tr":
                Frame table = table();
                if (table != null) table.row = new ArrayList<>();
                break;
            case "td":
                cell(f);
                break;
            default:
        }
    }

    /** A table starts with text that isn't a heading, a quote or an item. */
    private void plain() {
        out.kind = Doc.Kind.TEXT;
        out.align = Doc.Align.START;
        out.indent = 0;
        out.hang = 0;
        out.quotes = 0;
    }

    private static String language(String classes, String otherwise) {
        if (classes == null) return otherwise;
        for (String c : classes.split("\\s+")) {
            if (c.startsWith("language-")) return c.substring(9);
            if (c.startsWith("lang-")) return c.substring(5);
        }
        return otherwise;
    }

    private boolean inList() {
        for (int i = open.size() - 2; i >= 0; i--) {
            Frame f = open.get(i);
            if (f.list) return true;
            if (f.cell != null) return false;
        }
        return false;
    }

    private void item() {
        for (int i = open.size() - 2; i >= 0; i--) {
            Frame f = open.get(i);
            if (!f.list) continue;
            if (f.number < 0) {
                out.marker = "\u2022\u25E6\u25AA".substring(Math.min(2, out.indent), Math.min(2, out.indent) + 1);
            } else {
                int v = t.number("value", f.number);
                out.marker = v + ".";
                f.number = v + 1;
            }
            return;
        }
        out.marker = "\u2022";
    }

    private Frame table() {
        for (int i = open.size() - 1; i >= 0; i--) if (open.get(i).table != null) return open.get(i);
        return null;
    }

    private void cell(Frame f) {
        Frame table = table();
        if (table == null) return;
        if (table.row == null) table.row = new ArrayList<>();
        Doc.Cell c = new Doc.Cell();
        c.head = f.name.equals("th");
        c.wide = t.number("colspan", 1);
        c.high = t.number("rowspan", 1);
        f.cell = c;
        if (table.row.size() < 1000) table.row.add(c);
        out.open(c);
    }

    /** Tags that end others without saying so. */
    private void implied(String n) {
        switch (n) {
            case "li":
                upTo("li", "ul ol menu dir");
                break;
            case "dt": case "dd":
                upTo("dt", "dl");
                upTo("dd", "dl");
                break;
            case "tr":
                upTo("tr", "table");
                break;
            case "td": case "th":
                upTo("td", "tr table");
                upTo("th", "tr table");
                break;
            case "thead": case "tbody": case "tfoot":
                upTo("tr", "table");
                break;
            case "rt": case "rp":
                upTo("rt", "ruby");
                upTo("rp", "ruby");
                break;
            default:
                if (BLOCKS.contains(n)) upTo("p", "td th table li div blockquote section article body");
        }
    }

    private void upTo(String name, String end) {
        for (int i = open.size() - 1; i >= 0; i--) {
            String n = open.get(i).name;
            if (n.equals(name)) {
                while (open.size() > i) pop();
                return;
            }
            if ((" " + end + " ").contains(" " + n + " ")) return;
        }
    }

    private void close(String n) {
        if (n.equals("p") && !isOpen("p") && !isOpen("pre")) {
            out.end();
            return;
        }
        if (ignored > 0 && !isOpen(n)) {
            ignored--;
            return;
        }
        boolean inside = false;
        for (int i = open.size() - 1; i >= 0; i--) {
            Frame f = open.get(i);
            if (f.name.equals(n)) {
                if (inside && !f.block && !ROWS.contains(n)) takeOut(i);
                else while (open.size() > i) pop();
                return;
            }
            inside |= f.block;
            // A stray end inside of a cell doesn't end the table around it.
            if (f.cell != null && !n.equals("table") && !n.equals("tr") && !n.equals("tbody")) return;
        }
    }

    /** "<b>a<p>b</b>c</p>": the paragraph goes on without being bold. */
    private void takeOut(int i) {
        Frame f = open.remove(i);
        for (int k = i; k < open.size(); k++) {
            Frame above = open.get(k);
            above.style &= ~f.added;
            above.link = f.link;
            above.color = f.color;
        }
        out.style &= ~f.added;
        out.link = f.link;
        out.color = f.color;
    }

    private boolean isOpen(String n) {
        for (Frame f : open) if (f.name.equals(n)) return true;
        return false;
    }

    private void pop() {
        Frame f = open.remove(open.size() - 1);
        if (f.name.equals("q")) out.add("\u201D");
        if (f.name.equals("rt")) out.add(")");
        if (f.cell != null) out.close();
        else if (f.name.equals("li")) out.endItem();
        else if (f.block || f.name.equals("tr")) out.end();
        if (f.name.equals("tr")) {
            Frame table = table();
            if (table != null && table.row != null && !table.row.isEmpty()) table.table.rows.add(table.row.toArray(new Doc.Cell[0]));
            if (table != null) table.row = null;
        }
        out.style = f.style;
        out.color = f.color;
        out.link = f.link;
        out.level = f.level;
        out.indent = f.indent;
        out.hang = f.hang;
        out.quotes = f.quotes;
        out.kind = f.kind;
        out.align = f.align;
        if (f.block) out.language = f.language;
        kept = f.kept;
        upper = f.upper;
        if (f.table != null) {
            tables--;
            if (f.row != null && !f.row.isEmpty()) f.table.rows.add(f.row.toArray(new Doc.Cell[0]));
            out.table(f.table);
        }
    }

    private void head() throws IOException {
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE && t.name.equals("head")) return;
            if (k != Tags.OPEN) continue;
            if (t.name.equals("title")) title = Doc.oneLine(t.inner());
            else if (t.name.equals("style")) style();
            else if (t.name.equals("link")) linked();
            else if (t.name.equals("script") || t.name.equals("noscript")) t.skip();
            else if (t.name.equals("body") || BLOCKS.contains(t.name)) {
                // The end of the head was forgotten.
                open();
                return;
            }
        }
    }

    /** Of a drawing inside of the page, only a picture in it is shown. Books have their covers that way. */
    private void drawing() throws IOException {
        int depth = 1;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.OPEN && t.name.equals("image")) picture();
            if (k == Tags.OPEN && t.name.equals("svg") && !t.empty) depth++;
            if (k == Tags.CLOSE && t.name.equals("svg") && --depth == 0) return;
        }
    }

    private void style() throws IOException {
        String type = t.get("type", "text/css"), s = t.inner();
        if (type.contains("css") || type.isEmpty()) sheet.add(s);
    }

    private void linked() throws IOException {
        String href = t.get("href");
        if (href == null || !t.get("rel", "").toLowerCase(Locale.ROOT).contains("stylesheet")) return;
        String s = to.sheet(href.trim());
        if (s != null) sheet.add(s);
    }

    private void picture() {
        String src = t.get("src");
        if (src == null || src.isEmpty()) src = t.get("href", t.get("data-src"));
        String shows = t.get("alt", t.get("title", ""));
        String name = src == null ? null : to.picture(src.trim());
        if (name == null) {
            if (!shows.trim().isEmpty()) out.flow("[" + shows.trim() + "]");
            if (src != null && Parts.outside(src) && !src.startsWith("data:")) doc.miss("Pictures from the internet aren't loaded.");
            return;
        }
        int w = size(t.get("width")), h = size(t.get("height"));
        out.picture(name, w, h, Doc.oneLine(shows));
    }

    /** In percent, a size depends on the screen, so it counts as not given. */
    private static int size(String s) {
        return s == null || s.contains("%") ? 0 : Math.max(0, Math.min(10_000, Tags.parse(s.replaceAll("[a-zA-Z ]+$", ""), 0)));
    }
}
