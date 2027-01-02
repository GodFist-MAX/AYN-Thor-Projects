package dev.thorfiles.view;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads the values in an Excel file, as Excel last worked them out. */
final class Xlsx {
    private static final int MOST_SHEETS = 500, MOST_SHARED = 4_000_000;

    private static final class Style {
        Figures figures;
        boolean bold;
        int align;
    }

    private final Zip zip;
    private final Sheets out;
    private final Stop stop;
    private final Locale locale;
    private final Cells.Texts texts = new Cells.Texts();
    private long[] shared = {};
    private int sharedCount;
    private final List<Style> styles = new ArrayList<>();
    private boolean since1904;

    private Xlsx(Zip zip, Sheets out, Locale locale, Stop stop) {
        this.zip = zip;
        this.out = out;
        this.locale = locale;
        this.stop = stop;
    }

    static void read(Zip zip, Sheets out, Locale locale, Stop stop) throws IOException {
        new Xlsx(zip, out, locale, stop).read();
    }

    private void read() throws IOException {
        String main = "xl/workbook.xml";
        for (Parts.Link l : Parts.links(zip, "", stop).values()) if (l.type.equals("officeDocument") && !l.outside) main = l.to;
        if (main.endsWith(".bin")) throw new SourceException(SourceException.Kind.UNSUPPORTED, "Sheets in the binary XLSB format can't be read here.");
        Tags t = Parts.xml(zip, main, stop);
        if (t == null) throw Zip.damaged();
        Map<String, Parts.Link> links = Parts.links(zip, main, stop);
        List<String[]> sheets = new ArrayList<>();
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k != Tags.OPEN) continue;
            if (t.name.equals("workbookPr")) since1904 = on(t.get("date1904"));
            if (!t.name.equals("sheet") || sheets.size() >= MOST_SHEETS) continue;
            Parts.Link l = links.get(t.get("r:id", ""));
            if (l == null || !l.type.equals("worksheet")) continue;
            if (!t.get("state", "visible").equals("visible")) out.hides();
            else sheets.add(new String[]{t.get("name", ""), l.to});
        }
        for (Parts.Link l : links.values()) {
            if (l.type.equals("styles")) styles(Parts.xml(zip, l.to, stop));
            if (l.type.equals("sharedStrings")) shared(Parts.xml(zip, l.to, stop));
        }
        for (String[] s : sheets) {
            Cells c = new Cells(texts);
            c.name = Doc.oneLine(s[0]);
            Tags x = Parts.xml(zip, s[1], stop);
            if (x != null) sheet(x, c);
            c.done();
            if (c.hides) out.hides();
            out.all.add(c);
        }
        if (out.all.isEmpty()) throw Zip.damaged();
    }

    private static boolean on(String v) {
        return v != null && !v.equals("0") && !v.equals("false");
    }

    private void shared(Tags t) throws IOException {
        if (t == null) return;
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (int k; (k = t.next()) != Tags.END; ) {
            if ((++n & 4095) == 0) stop.check();
            if (k == Tags.OPEN) {
                if (t.name.equals("si")) b.setLength(0);
                else if (t.name.equals("t")) b.append(t.inner());
                // How the word is read in Japanese isn't part of it.
                else if (t.name.equals("rPh")) t.skip();
            }
            if (t.name != null && t.name.equals("si") && (k == Tags.CLOSE || k == Tags.OPEN && t.empty)) {
                if (sharedCount == shared.length) shared = Arrays.copyOf(shared, Math.max(1000, sharedCount * 2));
                shared[sharedCount++] = texts.put(b.toString());
                if (sharedCount >= MOST_SHARED) return;
            }
        }
    }

    private void styles(Tags t) throws IOException {
        if (t == null) return;
        Map<Integer, String> codes = new HashMap<>();
        Map<String, Figures> made = new HashMap<>();
        List<Boolean> bold = new ArrayList<>();
        boolean fonts = false, cells = false;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k == Tags.CLOSE) {
                if (t.name.equals("fonts")) fonts = false;
                if (t.name.equals("cellXfs")) cells = false;
                continue;
            }
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "numFmt":
                    codes.put(t.number("numFmtId", 0), t.get("formatCode", ""));
                    break;
                case "fonts":
                    fonts = !t.empty;
                    break;
                case "font":
                    if (fonts) bold.add(false);
                    break;
                case "b":
                    if (fonts && !bold.isEmpty()) bold.set(bold.size() - 1, !"0".equals(t.get("val")));
                    break;
                case "cellXfs":
                    cells = !t.empty;
                    break;
                case "xf":
                    if (!cells || styles.size() > 100_000) break;
                    Style s = new Style();
                    int id = t.number("numFmtId", 0), font = t.number("fontId", 0);
                    String code = codes.get(id);
                    s.figures = made.computeIfAbsent(code == null ? Figures.code(id, locale) : code, c -> Figures.of(c, locale, since1904));
                    s.bold = font >= 0 && font < bold.size() && bold.get(font);
                    styles.add(s);
                    break;
                case "alignment":
                    if (!cells || styles.isEmpty()) break;
                    String a = t.get("horizontal", "");
                    styles.get(styles.size() - 1).align = a.startsWith("center") ? Sheet.CENTER : a.equals("right") ? Sheet.END : a.equals("left") ? Sheet.START : 0;
                    break;
                default:
            }
        }
    }

    private void sheet(Tags t, Cells c) throws IOException {
        int row = -1, column = -1, style = 0, n = 0;
        String type = "", value = null;
        StringBuilder inline = new StringBuilder();
        boolean in = false;
        for (int k; (k = t.next()) != Tags.END; ) {
            if ((++n & 4095) == 0) stop.check();
            if (k == Tags.CLOSE) {
                if (!in || !t.name.equals("c")) continue;
                in = false;
                if (!cell(c, row, column, style, type, value, inline)) return;
                continue;
            }
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "row":
                    row = t.number("r", row + 2) - 1;
                    column = -1;
                    if (on(t.get("hidden"))) c.hideRow(row);
                    break;
                case "c":
                    String r = t.get("r");
                    int at = r == null ? column + 1 : column(r);
                    column = at < 0 ? column + 1 : at;
                    style = t.number("s", 0);
                    type = t.get("t", "n");
                    value = null;
                    inline.setLength(0);
                    in = !t.empty;
                    break;
                case "v":
                    if (in) value = t.inner();
                    break;
                case "t":
                    if (in) inline.append(t.inner());
                    break;
                case "f": case "rPh": case "extLst":
                    t.skip();
                    break;
                case "col":
                    int from = t.number("min", 1) - 1, to = t.number("max", 1) - 1;
                    if (on(t.get("hidden"))) c.hideColumns(from, to);
                    else if (t.get("width") != null) c.width(from, to, Math.max(2, Math.min(100, t.number("width", 9))));
                    break;
                case "pane":
                    if (!t.get("state", "").startsWith("frozen")) break;
                    c.frozenRows = Math.max(0, Math.min(1000, t.number("ySplit", 0)));
                    c.frozenColumns = Math.max(0, Math.min(1000, t.number("xSplit", 0)));
                    break;
                case "mergeCell":
                    String ref = t.get("ref", "");
                    int colon = ref.indexOf(':');
                    if (colon < 0) break;
                    int c1 = column(ref), r1 = row(ref), c2 = column(ref.substring(colon + 1)), r2 = row(ref.substring(colon + 1));
                    if (c1 >= 0 && r1 >= 0 && c2 >= c1 && r2 >= r1) c.join(r1, c1, r2 - r1 + 1, c2 - c1 + 1);
                    break;
                default:
            }
        }
    }

    private boolean cell(Cells c, int row, int column, int style, String type, String value, StringBuilder inline) {
        Style s = style >= 0 && style < styles.size() ? styles.get(style) : null;
        int look = s == null ? 0 : s.align | (s.bold ? Sheet.BOLD : 0);
        switch (type) {
            case "s":
                int i = Tags.parse(value, -1);
                if (i < 0 || i >= sharedCount) return true;
                return c.put(row, column, shared[i], look);
            case "inlineStr":
                return c.put(row, column, inline.toString(), look);
            case "str":
                return value == null || c.put(row, column, s == null || s.figures == null ? value : s.figures.text(value), look);
            case "b":
                return value == null || c.put(row, column, value.equals("1") || value.equals("true") ? "TRUE" : "FALSE", look | (s == null || s.align == 0 ? Sheet.CENTER : 0));
            case "e":
                return value == null || c.put(row, column, value, look | Sheet.WRONG);
            case "d":
                return value == null || c.put(row, column, value, look | Sheet.NUMBER);
            default:
                if (value == null || value.isEmpty()) return true;
                double v;
                try {
                    v = Double.parseDouble(value.trim());
                } catch (NumberFormatException e) {
                    return c.put(row, column, value, look);
                }
                return c.put(row, column, s == null || s.figures == null ? Figures.of("General", locale, false).number(v) : s.figures.number(v), look | Sheet.NUMBER);
        }
    }

    /** The column in a name such as "BC12"; -1 if it isn't one. */
    private static int column(String r) {
        int v = 0, i = 0;
        for (; i < r.length() && i < 5; i++) {
            char c = r.charAt(i);
            if (c == '$') continue;
            if (c >= 'a' && c <= 'z') c -= 32;
            if (c < 'A' || c > 'Z') break;
            v = v * 26 + c - 'A' + 1;
        }
        return v - 1;
    }

    private static int row(String r) {
        int i = 0;
        while (i < r.length() && !Character.isDigit(r.charAt(i))) i++;
        int from = i;
        while (i < r.length() && Character.isDigit(r.charAt(i))) i++;
        return Tags.parse(r.substring(from, i), 0) - 1;
    }
}
