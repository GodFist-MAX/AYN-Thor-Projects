package dev.thorfiles.view;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads a book: its chapters one after the other, and the list of them. */
final class Epub {
    private static final int MOST_SHEET = 4 << 20;

    private static final class Item {
        String file, type = "", properties = "";
    }

    private final Zip zip;
    private final Doc doc;
    private final Stop stop;
    private final Map<String, Item> items = new HashMap<>();
    private final Map<String, String> sheets = new HashMap<>();
    private final List<String> order = new ArrayList<>();
    private String toc, cover;
    /** The files of the book that are read, each with the name that stands in front of its anchors. */
    private final Map<String, String> pages = new HashMap<>();

    private Epub(Zip zip, Doc doc, Stop stop) {
        this.zip = zip;
        this.doc = doc;
        this.stop = stop;
    }

    static void read(Zip zip, Doc doc, Stop stop) throws IOException {
        new Epub(zip, doc, stop).read();
    }

    /** The cover of a book, or null if it doesn't say which picture that is. */
    static Zip.Entry cover(Zip zip, Stop stop) throws IOException {
        Epub e = new Epub(zip, new Doc(), stop);
        e.list();
        Item i = e.cover();
        return i == null ? null : zip.get(i.file);
    }

    /** Reads which files the book has, and in which order. */
    private void list() throws IOException {
        String main = null;
        Tags t = Parts.xml(zip, "META-INF/container.xml", stop);
        if (t != null) for (int k; (k = t.next()) != Tags.END && main == null; ) if (k == Tags.OPEN && t.name.equals("rootfile")) main = Parts.inside(Parts.decoded(t.get("full-path", "")));
        if (main == null || zip.get(main) == null) {
            main = null;
            for (Zip.Entry e : zip.entries()) if (e.name.endsWith(".opf")) main = e.name;
        }
        if (main == null) throw Zip.damaged();
        t = Parts.xml(zip, main, stop);
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "title":
                    if (doc.title.isEmpty()) doc.title = Doc.oneLine(t.inner());
                    break;
                case "creator":
                    String who = Doc.oneLine(t.inner());
                    doc.author = doc.author.isEmpty() || who.isEmpty() ? doc.author + who : Doc.oneLine(doc.author + ", " + who);
                    break;
                case "meta":
                    if ("cover".equals(t.get("name"))) cover = t.get("content");
                    break;
                case "item":
                    String id = t.get("id"), href = t.get("href");
                    if (id == null || href == null) break;
                    Item i = new Item();
                    i.file = Parts.resolve(main, Parts.decoded(href));
                    i.type = t.get("media-type", "");
                    i.properties = " " + t.get("properties", "") + " ";
                    if (i.file != null) items.put(id, i);
                    break;
                case "spine":
                    toc = t.get("toc");
                    doc.rightToLeft = "rtl".equals(t.get("page-progression-direction"));
                    break;
                case "itemref":
                    String ref = t.get("idref");
                    if (ref != null && order.size() < 20_000) order.add(ref);
                    break;
                default:
            }
        }
    }

    private void read() throws IOException {
        locks();
        list();
        boolean first = true;
        List<Item> read = new ArrayList<>();
        for (String id : order) {
            Item i = items.get(id);
            if (i == null || zip.get(i.file) == null || pages.containsKey(i.file)) continue;
            pages.put(i.file, "#" + pages.size() + "#");
            read.add(i);
        }
        if (read.isEmpty()) throw Zip.damaged();
        Map<String, byte[]> written = new HashMap<>();
        doc.pictures = name -> {
            if (written.containsKey(name)) return written.get(name);
            Zip.Entry e = zip.get(name);
            return e == null ? null : zip.bytes(e, Parts.MOST_PICTURE, Stop.NEVER);
        };
        Doc.Writer out = new Doc.Writer(doc);
        for (Item i : read) {
            if (out.full()) break;
            if (!first) out.page();
            first = false;
            String anchor = pages.get(i.file);
            out.anchor(anchor);
            if (i.type.startsWith("image/")) {
                out.picture(i.file, 0, 0, "");
                out.end();
                continue;
            }
            StyleSheet sheet = new StyleSheet();
            new Html(Parts.reader(zip.stream(zip.get(i.file), Parts.MOST_XML, stop)), doc, out, new Inside(i.file, written), sheet, anchor, stop).read();
        }
        putCover();
        Item nav = null, ncx = toc == null ? null : items.get(toc);
        for (Item i : items.values()) {
            if (i.properties.contains(" nav ")) nav = i;
            if (ncx == null && i.type.contains("dtbncx")) ncx = i;
        }
        if (nav != null) chapters(nav.file);
        if (doc.chapters.isEmpty() && ncx != null) old(ncx.file);
        if (doc.chapters.isEmpty()) doc.chaptersFromHeadings();
    }

    private Item cover() {
        Item c = cover == null ? null : items.get(cover);
        for (Item i : items.values()) if (i.properties.contains(" cover-image ")) c = i;
        return c == null || !c.type.startsWith("image/") || zip.get(c.file) == null ? null : c;
    }

    /** A cover that no page shows still comes first. */
    private void putCover() {
        Item c = cover();
        if (c == null) return;
        for (int i = 0; i < Math.min(30, doc.blocks.size()); i++) if (doc.blocks.get(i).kind == Doc.Kind.PICTURE) return;
        Doc.Block b = new Doc.Block(Doc.Kind.PICTURE);
        b.picture = c.file;
        doc.blocks.add(0, new Doc.Block(Doc.Kind.PAGE));
        doc.blocks.add(0, b);
        for (Map.Entry<String, Integer> e : doc.anchors.entrySet()) e.setValue(e.getValue() + 2);
    }

    /** Books from some shops can only be read with the shop's own app. Hidden fonts alone don't matter here. */
    private void locks() throws IOException {
        SourceException locked = new SourceException(SourceException.Kind.LOCKED, "This book is locked by its seller (DRM) and opens only in the seller's own app.");
        if (zip.get("META-INF/rights.xml") != null || zip.get("META-INF/sinf.xml") != null) throw locked;
        Tags t = Parts.xml(zip, "META-INF/encryption.xml", stop);
        if (t == null) return;
        String how = "";
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k != Tags.OPEN) continue;
            if (t.name.equals("EncryptionMethod")) how = t.get("Algorithm", "");
            if (t.name.equals("CipherReference") && !how.contains("idpf.org") && !how.contains("ns.adobe.com/pdf/enc") && !t.get("URI", "").matches("(?i).*\\.(ttf|otf|woff2?|ttc)")) throw locked;
        }
    }

    private final class Inside extends Near {
        private final String page;

        Inside(String page, Map<String, byte[]> written) {
            super(written);
            this.page = page;
        }

        @Override
        String file(String address) {
            if (Parts.outside(address)) return null;
            String f = Parts.resolve(page, Parts.decoded(address));
            return f != null && zip.get(f) != null ? f : null;
        }

        @Override
        public String link(String address) {
            if (Parts.outside(address)) return Parts.follows(address) ? address : null;
            return at(page, address);
        }

        @Override
        public String sheet(String address) throws IOException {
            if (Parts.outside(address)) return null;
            String f = Parts.resolve(page, Parts.decoded(address));
            Zip.Entry e = f == null ? null : zip.get(f);
            if (e == null || e.size > MOST_SHEET) return null;
            String s = sheets.get(f);
            if (s == null) sheets.put(f, s = new String(zip.bytes(e, MOST_SHEET, stop), StandardCharsets.UTF_8));
            return s;
        }
    }

    /** The anchor for an address in a page; null if it leads to nothing that is read. */
    private String at(String page, String address) {
        int cut = address.indexOf('#');
        String file = cut == 0 ? page : Parts.resolve(page, Parts.decoded(address)), name = cut < 0 ? "" : Parts.decoded(address.substring(cut + 1));
        String p = file == null ? null : pages.get(file);
        return p == null ? null : p + name;
    }

    private void chapter(String title, int depth, String page, String address) {
        String at = address == null ? null : at(page, address.trim());
        Integer block = at == null ? null : doc.anchors.get(at);
        // The name can be missing in the page; its start is near enough.
        if (block == null && at != null) block = doc.anchors.get(at.substring(0, at.indexOf('#', 1) + 1));
        if (block != null && !title.isEmpty() && doc.chapters.size() < 20_000) doc.chapters.add(new Doc.Chapter(title, Math.max(0, Math.min(8, depth)), Math.max(0, Math.min(block, doc.blocks.size() - 1))));
    }

    private void chapters(String file) throws IOException {
        Tags t = new Tags(Parts.reader(zip.stream(zip.get(file), Parts.MOST_XML, stop)), true);
        boolean in = false;
        int depth = -1;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.OPEN && t.name.equals("nav")) in = (" " + t.get("type", "toc") + " ").contains(" toc ");
            if (k == Tags.CLOSE && t.name.equals("nav")) in = false;
            if (!in) continue;
            if (t.name.equals("ol")) depth += k == Tags.OPEN ? 1 : k == Tags.CLOSE ? -1 : 0;
            if (k == Tags.OPEN && t.name.equals("a")) {
                String href = t.get("href");
                chapter(Doc.oneLine(t.inner()), depth, file, href);
            }
        }
    }

    private void old(String file) throws IOException {
        Tags t = Parts.xml(zip, file, stop);
        if (t == null) return;
        int depth = -1;
        String title = "";
        for (int k; (k = t.next()) != Tags.END; ) {
            if (t.name == null) continue;
            if (k == Tags.OPEN && t.name.equals("navPoint")) {
                depth++;
                title = "";
            } else if (k == Tags.CLOSE && t.name.equals("navPoint")) {
                depth--;
            } else if (k == Tags.OPEN && t.name.equals("text") && depth >= 0) {
                title = Doc.oneLine(t.inner());
            } else if (k == Tags.OPEN && t.name.equals("content") && depth >= 0) {
                chapter(title, depth, file, t.get("src"));
            }
        }
    }
}
