package dev.thorfiles.view;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** A document as one long column of blocks, whatever kind of file it came from. */
public final class Doc {
    /** How a part of a text looks. */
    public static final int BOLD = 1, ITALIC = 2, UNDERLINE = 4, STRIKE = 8, CODE = 16, UP = 32, DOWN = 64, SMALL = 128, BIG = 256, MARKED = 512,
            /** One character that stands for a picture inside the line. The span's link is its name. */
            PICTURE = 1024;

    public enum Kind {
        TEXT, HEADING,
        /** Text whose spaces and lines stay as they are, in letters of one width. */
        CODE,
        RULE, PICTURE, TABLE,
        /** A new page or chapter starts. */
        PAGE
    }

    public enum Align { START, CENTER, END }

    public static final class Block {
        public Kind kind;
        /** For a heading: 1 for the largest to 6. */
        public int level;
        /** How many steps it stands further in, and how many quotes it is in. */
        public int indent, quotes;
        /** In front of the first line, such as "•" or "3."; null if there is nothing. */
        public String marker;
        /**
         * For the rest of a block that was too long for one piece: what stood between it and the block before. Null for a
         * block of its own.
         */
        public String joint;
        public Align align = Align.START;
        /** The text, or what a picture shows. */
        public String text = "";
        /** Five numbers for each part that looks different: start, end, look, color or 0, link or -1. */
        public int[] spans = NONE;
        /** The name of a picture, for {@link Pictures}, and the size that the document gives it in 1/96 inch, or 0. */
        public String picture;
        public int width, height;
        /** For code: its language, or null. */
        public String language;
        public Table table;

        Block(Kind kind) {
            this.kind = kind;
        }
    }

    public static final class Table {
        /** The cells of each row from left to right. */
        public final List<Cell[]> rows = new ArrayList<>();
        public int columns;
        /** So many rows at the top name the columns. */
        public int heads;
        /** The table that this is a piece of, or itself. All pieces have the same columns. */
        public Table whole = this;
    }

    public static final class Cell {
        public final List<Block> blocks = new ArrayList<>();
        /** The first column, and how many columns and rows it takes. */
        public int column, wide = 1, high = 1;
        public boolean head;
    }

    public static final class Chapter {
        public final String title;
        public final int depth, block;

        public Chapter(String title, int depth, int block) {
            this.title = title;
            this.depth = depth;
            this.block = block;
        }
    }

    /** Hands out the bytes of the pictures in a document. Belongs to the thread that read the document. */
    public interface Pictures {
        /** Null if it isn't there. */
        byte[] get(String name) throws IOException;
    }

    static final int[] NONE = {};
    /** A screen lays out a block as a whole. So many characters and so many rows of a table are quick enough for that. */
    static final int LONG = 12_000, LONG_CODE = 4_000, LONG_TABLE = 40;
    /** A cell with more than this isn't part of a table. It only says where something stands on a page. */
    private static final int LARGE_CELL = 6_000;
    /** More than this isn't shown. */
    static final int MOST_BLOCKS = 400_000;
    static final long MOST_TEXT = 80_000_000;

    public String title = "", author = "";
    public final List<Block> blocks = new ArrayList<>();
    public final List<Chapter> chapters = new ArrayList<>();
    /** Where links lead: "#name" inside of the document, or an address outside. */
    public final List<String> links = new ArrayList<>();
    private final Map<String, Integer> linkNumbers = new HashMap<>();
    /** The blocks that links inside of the document lead to. */
    public final Map<String, Integer> anchors = new HashMap<>();
    public Pictures pictures = name -> null;
    /** Width and height that the document gives to pictures inside of a line, in 1/96 inch; 0 if it doesn't say. */
    public final Map<String, int[]> sizes = new HashMap<>();
    /** The document goes on, but it is too long. */
    public boolean cut;
    /** What is in the document and can't be shown, each as one short sentence. */
    public final List<String> missing = new ArrayList<>();
    /** The first page is on the right, as in Arabic. */
    public boolean rightToLeft;

    int link(String to) {
        Integer i = linkNumbers.get(to);
        if (i == null) {
            linkNumbers.put(to, i = links.size());
            links.add(to);
        }
        return i;
    }

    void miss(String what) {
        if (!missing.contains(what)) missing.add(what);
    }

    /** The chapters from the headings, for documents without a list of their own. */
    void chaptersFromHeadings() {
        int least = 7;
        for (Block b : blocks) if (b.kind == Kind.HEADING && !b.text.trim().isEmpty()) least = Math.min(least, b.level);
        for (int i = 0; i < blocks.size() && chapters.size() < 20_000; i++) {
            Block b = blocks.get(i);
            if (b.kind == Kind.HEADING && !b.text.trim().isEmpty()) chapters.add(new Chapter(oneLine(b.text), b.level - least, i));
        }
    }

    /** Takes away the spaces in front of a text. */
    static void trimStart(Block b) {
        int n = 0;
        while (n < b.text.length() && (b.text.charAt(n) <= ' ' || b.text.charAt(n) == '\u00A0')) n++;
        if (n == 0) return;
        b.spans = spans(b.spans, n, b.text.length());
        b.text = b.text.substring(n);
    }

    /** The looks for a part of a text. */
    private static int[] spans(int[] all, int from, int to) {
        int[] out = new int[all.length];
        int count = 0;
        for (int i = 0; i < all.length; i += 5) {
            if (all[i + 1] <= from || all[i] >= to) continue;
            System.arraycopy(all, i, out, count, 5);
            out[count] = Math.max(from, all[i]) - from;
            out[count + 1] = Math.min(to, all[i + 1]) - from;
            count += 5;
        }
        return count == 0 ? NONE : Arrays.copyOf(out, count);
    }

    /** Whether the letters of a font are all of one width, as far as its name says so. */
    static boolean mono(String font) {
        String f = font.toLowerCase(Locale.ROOT);
        return f.contains("mono") || f.contains("courier") || f.contains("consol") || f.contains("menlo") || f.contains("source code") || f.contains("typewriter");
    }

    static String oneLine(String s) {
        String t = s.replaceAll("[\\s\uFFFC]+", " ").trim();
        return t.length() > 300 ? t.substring(0, 300) + "…" : t;
    }

    /** Whether a block has a text, even an empty one. */
    static boolean isText(Block b) {
        return b.kind == Kind.TEXT || b.kind == Kind.HEADING || b.kind == Kind.CODE;
    }

    /** The texts of a block from top to bottom. A table has those of all its cells, row by row. */
    static void texts(Block b, Consumer<Block> out) {
        if (isText(b)) out.accept(b);
        if (b.kind == Kind.TABLE) for (Cell[] row : b.table.rows) for (Cell c : row) for (Block in : c.blocks) texts(in, out);
    }

    /** The chapter that a block is in; -1 before the first. */
    public int chapterOf(int block) {
        int found = -1;
        for (int i = 0; i < chapters.size(); i++) if (chapters.get(i).block <= block) found = i;
        return found;
    }

    /** Puts blocks together from pieces of text, one after the other. */
    static final class Writer {
        private final Doc doc;
        private List<Block> into;
        private final List<List<Block>> outer = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private int[] spans = new int[50];
        private int count;
        private long all;

        /** How the next pieces look. */
        int style, color, link = -1;
        /** What the next block is. {@link #end} keeps it, so that one block after the other can be the same. */
        Kind kind = Kind.TEXT;
        int level, indent, quotes;
        /** What an item has besides its first block stands so many steps further in, below the text of that one. */
        int hang;
        Align align = Align.START;
        String marker, language;

        Writer(Doc doc) {
            this.doc = doc;
            into = doc.blocks;
        }

        boolean full() {
            return doc.cut;
        }

        /** Whether the block so far has no text. */
        boolean empty() {
            return text.length() == 0;
        }

        /** Whether a space would have no effect, because one is there or the line just started. */
        private boolean spaced() {
            int n = text.length();
            return n == 0 || text.charAt(n - 1) == ' ' || text.charAt(n - 1) == '\n';
        }

        void add(String s) {
            if (s.isEmpty() || doc.cut) return;
            all += s.length();
            if (all > MOST_TEXT) {
                doc.cut = true;
                return;
            }
            int from = text.length();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\n' && text.length() == 0 && kind != Kind.CODE) continue;
                if (c >= ' ' || c == '\n' || c == '\t') text.append(c);
            }
            span(from, text.length(), style, link);
        }

        /** Text whose line breaks and repeated spaces mean nothing. */
        void flow(String s) {
            StringBuilder b = new StringBuilder(s.length());
            boolean space = spaced();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\f') {
                    if (!space) b.append(' ');
                    space = true;
                } else {
                    b.append(c);
                    space = false;
                }
            }
            add(b.toString());
        }

        /** Whether a line break was the last thing. */
        boolean broken() {
            return text.length() > 0 && text.charAt(text.length() - 1) == '\n';
        }

        /** A line break inside of the block. */
        void line() {
            int n = text.length();
            if (n > 0 && text.charAt(n - 1) == ' ') cut(n - 1);
            add("\n");
        }

        private void cut(int to) {
            text.setLength(to);
            while (count > 0 && spans[count * 5 - 5] >= to) count--;
            if (count > 0) spans[count * 5 - 4] = Math.min(spans[count * 5 - 4], to);
        }

        private void span(int from, int to, int look, int link) {
            if (from == to || look == 0 && color == 0 && link < 0) return;
            int k = count * 5;
            if (count > 0 && spans[k - 4] == from && spans[k - 3] == look && spans[k - 2] == color && spans[k - 1] == link && (look & PICTURE) == 0) {
                spans[k - 4] = to;
                return;
            }
            if (k == spans.length) spans = Arrays.copyOf(spans, k * 2);
            spans[k] = from;
            spans[k + 1] = to;
            spans[k + 2] = look;
            spans[k + 3] = color;
            spans[k + 4] = link;
            count++;
        }

        /** A picture in the middle of a text. If it turns out to stand alone, it becomes a block of its own. */
        void picture(String name, int width, int height, String shows) {
            if (doc.cut) return;
            int from = text.length();
            text.append('\uFFFC');
            span(from, from + 1, style | PICTURE, doc.link(name));
            doc.sizes.put(name, new int[]{width, height});
            if (shows != null && !shows.isEmpty()) shown.put(name, shows);
        }

        private final Map<String, String> shown = new HashMap<>();

        /** Ends the block. Without any text, nothing is added, and the marker waits for the next block. */
        void end() {
            int n = text.length();
            if (kind != Kind.CODE) while (n > 0 && (text.charAt(n - 1) == ' ' || text.charAt(n - 1) == '\n')) n--;
            else while (n > 0 && text.charAt(n - 1) == '\n') n--;
            cut(n);
            if (n == 0) return;
            Block b = make(kind);
            b.text = text.toString();
            b.spans = count == 0 ? NONE : Arrays.copyOf(spans, count * 5);
            if (kind != Kind.CODE && count > 0 && onlyPictures(b.text)) pictures(b);
            else pieces(b);
            clear();
        }

        private void pieces(Block b) {
            int most = b.kind == Kind.CODE ? LONG_CODE : LONG;
            String s = b.text, joint = null;
            if (s.length() <= most) {
                put(b);
                return;
            }
            for (int from = 0, next; from < s.length(); from = next) {
                int to = s.length() - from <= most ? s.length() : end(s, from, from + most);
                Block p = make(b.kind);
                p.text = s.substring(from, to);
                p.spans = spans(b.spans, from, to);
                p.joint = joint;
                if (from > 0 && p.marker != null) {
                    p.marker = null;
                    p.indent = indent + 1;
                }
                put(p);
                next = to < s.length() && (s.charAt(to) == '\n' || s.charAt(to) == ' ') ? to + 1 : to;
                joint = s.substring(to, next);
            }
        }

        /** Where a piece ends best: at the end of a line, or else between two words. */
        private static int end(String s, int from, int to) {
            int i = s.lastIndexOf('\n', to);
            if (i > from) return i;
            i = s.lastIndexOf(' ', to);
            if (i > from) return i;
            return Character.isLowSurrogate(s.charAt(to)) ? to - 1 : to;
        }

        /** Ends an item in a list, which is shown even if nothing is in it. */
        void endItem() {
            end();
            if (marker == null) return;
            put(make(kind));
            marker = null;
        }

        private void clear() {
            text.setLength(0);
            count = 0;
            marker = null;
        }

        private Block make(Kind k) {
            Block b = new Block(k);
            b.level = level;
            b.indent = marker == null ? indent + hang : indent;
            b.quotes = quotes;
            b.align = align;
            b.marker = marker;
            b.language = language;
            return b;
        }

        private static boolean onlyPictures(String s) {
            boolean any = false;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\uFFFC') any = true;
                else if (c > ' ' && c != '\u00A0') return false;
            }
            return any;
        }

        private void pictures(Block of) {
            for (int i = 0; i < count; i++) {
                if ((spans[i * 5 + 2] & PICTURE) == 0) continue;
                Block b = make(Kind.PICTURE);
                b.picture = doc.links.get(spans[i * 5 + 4]);
                int[] size = doc.sizes.get(b.picture);
                b.width = size[0];
                b.height = size[1];
                b.text = shown.getOrDefault(b.picture, "");
                put(b);
                marker = null;
            }
        }

        private void put(Block b) {
            if (doc.blocks.size() >= MOST_BLOCKS) doc.cut = true;
            if (!doc.cut) into.add(b);
        }

        void rule() {
            end();
            Block b = make(Kind.RULE);
            b.marker = null;
            put(b);
        }

        void page() {
            end();
            if (into == doc.blocks && (into.isEmpty() || into.get(into.size() - 1).kind == Kind.PAGE)) return;
            if (into == doc.blocks) put(new Block(Kind.PAGE));
        }

        /** Links to this name lead to the block that comes next. */
        void anchor(String name) {
            if (name != null && !name.isEmpty()) doc.anchors.putIfAbsent(name, doc.blocks.size());
        }

        /** From here on, blocks go into the cell. */
        void open(Cell c) {
            end();
            outer.add(into);
            into = c.blocks;
        }

        void close() {
            end();
            if (!outer.isEmpty()) into = outer.remove(outer.size() - 1);
        }

        /** A damaged file may end a table in the middle of a cell. The table would stand inside of itself then. */
        private void shut(Table t) {
            Set<List<Block>> own = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Cell[] row : t.rows) for (Cell c : row) own.add(c.blocks);
            for (int i = 1; i <= outer.size(); i++) {
                if (!own.contains(i < outer.size() ? outer.get(i) : into)) continue;
                while (outer.size() >= i) close();
            }
        }

        void table(Table t) {
            end();
            if (t.rows.isEmpty()) return;
            shut(t);
            arrange(t);
            if (t.columns == 0) return;
            if (frames(t)) {
                for (Cell[] row : t.rows) for (Cell c : row) for (Block b : c.blocks) put(b);
                return;
            }
            int n = t.rows.size(), down = 0;
            for (int i = 0, from = 0; i < n; i++) {
                for (Cell c : t.rows.get(i)) down = Math.max(down, i + c.high);
                // Cells that reach further down hold the rows together.
                if (i < n - 1 && (down > i + 1 || i + 1 - from < LONG_TABLE)) continue;
                Block b = make(Kind.TABLE);
                b.marker = null;
                b.table = from == 0 && i == n - 1 ? t : piece(t, from, i + 1);
                if (from > 0) b.joint = "\n";
                put(b);
                from = i + 1;
            }
        }

        private static Table piece(Table t, int from, int to) {
            Table p = new Table();
            p.rows.addAll(t.rows.subList(from, to));
            p.columns = t.columns;
            p.heads = Math.max(0, Math.min(t.heads, to) - from);
            p.whole = t;
            return p;
        }

        /** Whether a table only puts parts of the page in their places, or a frame around one of them. */
        private static boolean frames(Table t) {
            if (t.columns == 1) return true;
            for (Cell[] row : t.rows) {
                for (Cell c : row) {
                    long all = 0;
                    for (Block b : c.blocks) all += b.kind == Kind.TABLE ? LARGE_CELL / 20 : 20 + b.text.length();
                    if (all > LARGE_CELL) return true;
                }
            }
            return false;
        }

        /** Gives each cell its column. Cells that reach down from above take places in the rows below. */
        private static void arrange(Table t) {
            int[] taken = new int[16];
            for (Cell[] row : t.rows) {
                int c = 0;
                for (Cell cell : row) {
                    while (c < taken.length && taken[c] > 0) c++;
                    cell.column = c;
                    cell.wide = Math.max(1, Math.min(cell.wide, 200));
                    cell.high = Math.max(1, Math.min(cell.high, t.rows.size()));
                    if (c + cell.wide > taken.length) taken = Arrays.copyOf(taken, Math.max(taken.length * 2, c + cell.wide));
                    for (int k = 0; k < cell.wide; k++) taken[c + k] = Math.max(taken[c + k], cell.high);
                    c += cell.wide;
                    t.columns = Math.max(t.columns, c);
                }
                for (int k = 0; k < taken.length; k++) if (taken[k] > 0) taken[k]--;
            }
            int heads = 0;
            for (Cell[] row : t.rows) {
                boolean all = row.length > 0;
                for (Cell cell : row) all &= cell.head;
                if (!all) break;
                heads++;
            }
            t.heads = heads == t.rows.size() ? Math.min(1, heads) : heads;
        }
    }
}
