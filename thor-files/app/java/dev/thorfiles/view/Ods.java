package dev.thorfiles.view;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads the values in an OpenDocument sheet. They stand in the file the way they look. */
final class Ods {
    private final Tags t;
    private final Sheets out;
    private final Stop stop;
    private final Cells.Texts texts = new Cells.Texts();
    private final Map<String, Float> widths = new HashMap<>();
    private final Map<String, Integer> looks = new HashMap<>();
    private final Set<String> hidden = new HashSet<>();

    private Ods(Tags t, Sheets out, Stop stop) {
        this.t = t;
        this.out = out;
        this.stop = stop;
    }

    static void read(Zip zip, Sheets out, Stop stop) throws IOException {
        Odt.locks(zip, stop);
        Tags t = Parts.xml(zip, "content.xml", stop);
        if (t == null) throw Zip.damaged();
        read(t, out, stop);
    }

    static void read(Tags t, Sheets out, Stop stop) throws IOException {
        new Ods(t, out, stop).read();
        if (out.all.isEmpty()) throw Zip.damaged();
    }

    private void read() throws IOException {
        String style = "";
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "style":
                    style = t.get("style:name", "");
                    String parent = t.get("parent-style-name");
                    if (parent != null && looks.containsKey(parent)) looks.put(style, looks.get(parent));
                    break;
                case "table-column-properties":
                    int w = Parts.length(t.get("column-width"));
                    if (w > 0) widths.put(style, w / 7f);
                    break;
                case "table-properties":
                    if ("false".equals(t.get("table:display"))) hidden.add(style);
                    break;
                case "text-properties":
                    if ("bold".equals(t.get("fo:font-weight"))) looks.merge(style, Sheet.BOLD, (a, b) -> a | b);
                    break;
                case "paragraph-properties":
                    String a = t.get("fo:text-align", "");
                    int align = a.equals("center") ? Sheet.CENTER : a.equals("end") || a.equals("right") ? Sheet.END : a.equals("start") || a.equals("left") ? Sheet.START : 0;
                    if (align != 0) looks.merge(style, align, (x, y) -> x | y);
                    break;
                case "table":
                    if (!t.prefix.equals("table") || t.empty) break;
                    if (hidden.contains(t.get("style-name", ""))) {
                        out.hides();
                        t.skip();
                    } else if (out.all.size() < 500) {
                        table();
                    }
                    break;
                default:
            }
        }
    }

    private static int times(String v) {
        return Math.max(1, Tags.parse(v, 1));
    }

    private void table() throws IOException {
        Cells c = new Cells(texts);
        c.name = Doc.oneLine(t.get("table:name", ""));
        int row = 0, column = 0, columns = 0, repeat = 1, n = 0;
        boolean full = false;
        // A row that repeats is kept to be written again.
        StringBuilder text = new StringBuilder();
        int from = 0, high = 1, wide = 1, look = 0, cells = 1;
        List<Object[]> line = new ArrayList<>();
        int paragraphs = 0;
        boolean in = false;
        for (int k; (k = t.next()) != Tags.END; ) {
            if ((++n & 4095) == 0) stop.check();
            if (k == Tags.TEXT) {
                if (in && paragraphs > 0 && text.length() < 32_767) text.append(t.text);
                continue;
            }
            if (k == Tags.CLOSE) {
                if (t.name.equals("table")) break;
                if (t.name.equals("table-header-rows")) {
                    if (c.frozenRows == 0 && row < 50) c.frozenRows = row;
                }
                if (t.name.equals("p")) paragraphs = Math.max(0, paragraphs - 1);
                if (t.name.equals("table-cell") && in) {
                    in = false;
                    line.add(new Object[]{from, cells, text.toString(), look});
                    if (!full) c.join(row, from, high, wide);
                }
                if (t.name.equals("table-row")) {
                    // Thousands of empty rows at the end only fill up the sheet.
                    for (int i = 0; i < repeat && !line.isEmpty() && !full; i++) {
                        for (Object[] x : line) {
                            String s = (String) x[2];
                            if (s.isEmpty()) continue;
                            long at = texts.put(s);
                            for (int j = 0; j < (int) x[1] && j < Sheet.MOST_COLUMNS && !full; j++) full = !c.put(row + i, (int) x[0] + j, at, (int) x[3]);
                        }
                    }
                    row = Math.min(Cells.MOST_ROWS, row + repeat);
                }
                continue;
            }
            if (k != Tags.OPEN) continue;
            switch (t.name) {
                case "table-column":
                    int many = times(t.get("number-columns-repeated"));
                    Float w = widths.get(t.get("style-name", ""));
                    if ("collapse".equals(t.get("visibility")) || "filter".equals(t.get("visibility"))) c.hideColumns(columns, columns + many - 1);
                    else if (w != null && many < 1000) c.width(columns, columns + many - 1, w);
                    columns = Math.min(Sheet.MOST_COLUMNS, columns + many);
                    break;
                case "table-row":
                    repeat = Math.min(Cells.MOST_ROWS, times(t.get("number-rows-repeated")));
                    line.clear();
                    column = 0;
                    if (t.get("visibility") != null && !t.get("visibility").equals("visible")) for (int i = 0; i < repeat; i++) c.hideRow(row + i);
                    if (t.empty) row = Math.min(Cells.MOST_ROWS, row + repeat);
                    break;
                case "table-cell": case "covered-table-cell":
                    from = column;
                    cells = Math.min(Sheet.MOST_COLUMNS, times(t.get("number-columns-repeated")));
                    column = Math.min(Sheet.MOST_COLUMNS, column + cells);
                    if (t.name.startsWith("c")) {
                        t.skip();
                        break;
                    }
                    wide = Math.min(Sheet.MOST_COLUMNS, times(t.get("number-columns-spanned")));
                    high = Math.min(Cells.MOST_ROWS, times(t.get("number-rows-spanned")));
                    String type = t.get("office:value-type", "");
                    look = looks.getOrDefault(t.get("style-name", ""), 0) | (type.isEmpty() || type.equals("string") ? 0 : type.equals("boolean") ? Sheet.CENTER : Sheet.NUMBER);
                    text.setLength(0);
                    paragraphs = 0;
                    in = !t.empty;
                    break;
                case "p":
                    if (t.empty) break;
                    if (in && text.length() > 0) text.append('\n');
                    paragraphs++;
                    break;
                case "s":
                    if (in) text.append(" ".repeat(Math.min(200, times(t.get("text:c")))));
                    break;
                case "tab":
                    if (in) text.append('\t');
                    break;
                case "line-break":
                    if (in) text.append('\n');
                    break;
                case "annotation": case "shapes": case "frame": case "detective":
                    t.skip();
                    break;
                default:
            }
        }
        c.cut |= full;
        c.done();
        if (c.hides) out.hides();
        out.all.add(c);
    }
}
