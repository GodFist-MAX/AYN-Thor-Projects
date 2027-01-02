package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.edit.Rope;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class SheetsTest {
    private static String shown(Sheet s) {
        StringBuilder b = new StringBuilder();
        for (int r = 0; r < s.rows(); r++) {
            b.append(s.number(r)).append(':');
            for (int c = 0; c < s.columns(); c++) b.append(' ').append(s.label(c)).append('=').append(s.text(r, c)).append(s.look(r, c) == 0 ? "" : "/" + s.look(r, c));
            b.append('\n');
        }
        return b.toString();
    }

    @Test
    public void excel() throws IOException {
        String styles = "<numFmts><numFmt numFmtId=\"164\" formatCode=\"0.0&quot; km&quot;\"/></numFmts><fonts><font/><font><b/></font></fonts><cellStyleXfs><xf numFmtId=\"9\"/></cellStyleXfs>"
                + "<cellXfs><xf numFmtId=\"0\" fontId=\"0\"/><xf numFmtId=\"164\" fontId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\"><alignment horizontal=\"center\"/></xf><xf numFmtId=\"14\"/></cellXfs>";
        String shared = "<si><t>Head</t></si><si><r><t>two </t></r><r><rPr><b/></rPr><t>parts</t></r><rPh><t>x</t></rPh></si><si/>";
        String sheet = "<sheetViews><sheetView><pane xSplit=\"1\" ySplit=\"1\" state=\"frozen\"/></sheetView></sheetViews><cols><col min=\"1\" max=\"1\" width=\"20.5\"/><col min=\"3\" max=\"3\" hidden=\"1\"/></cols><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" t=\"s\" s=\"2\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row><row r=\"2\" hidden=\"1\"><c r=\"A2\"><v>5</v></c></row>"
                + "<row r=\"4\"><c r=\"A4\" s=\"1\"><f>B4*2</f><v>2.25</v></c><c r=\"B4\" s=\"3\"><v>46389</v></c><c r=\"C4\"><v>1</v></c><c r=\"D4\" t=\"b\"><v>1</v></c><c r=\"E4\" t=\"e\"><v>#DIV/0!</v></c><c r=\"F4\" t=\"inlineStr\"><is><t>in</t></is></c><c r=\"G4\" t=\"str\"><v>made</v></c></row>"
                + "</sheetData><mergeCells><mergeCell ref=\"A4:D5\"/></mergeCells>";
        try (Documents d = Pack.open("a.xlsx", Pack.xlsx(sheet, styles, shared).done())) {
            Check.same(1, d.sheets.all.size());
            Sheet s = d.sheets.all.get(0);
            Check.same("One", s.name);
            Check.same("1: A=Head/6 B=two parts D= E= F= G=\n3: A= B= D= E= F= G=\n4: A=2.3 km/1 B=1/2/2027/1 D=TRUE/4 E=#DIV/0!/32 F=in G=made\n", shown(s));
            Check.same(1, s.frozenRows);
            Check.same(1, s.frozenColumns);
            Check.same(20f, s.width(0));
            Sheet.Joined j = s.joined.get(0);
            Check.same("2 0 1 3", j.row + " " + j.column + " " + j.high + " " + j.wide);
            Check.same(1, d.sheets.missing.size());
        }
    }

    @Test
    public void openDocument() throws IOException {
        String s = "<office:document-content><office:automatic-styles><style:style style:name=\"c\" style:family=\"table-column\"><style:table-column-properties style:column-width=\"1in\"/></style:style></office:automatic-styles><office:body><office:spreadsheet><table:table table:name=\"One\"><table:table-column table:style-name=\"c\"/><table:table-column table:visibility=\"collapse\"/>"
                + "<table:table-row><table:table-cell office:value-type=\"float\" office:value=\"1.5\"><text:p>1,50</text:p></table:table-cell><table:table-cell><text:p>gone</text:p></table:table-cell><table:table-cell table:number-columns-repeated=\"2\"><text:p>a</text:p><text:p>b<text:s/>c</text:p></table:table-cell></table:table-row>"
                + "<table:table-row table:number-rows-repeated=\"2\"><table:table-cell><text:p>x</text:p></table:table-cell><table:table-cell table:number-columns-repeated=\"16383\"/></table:table-row><table:table-row table:number-rows-repeated=\"1048573\"><table:table-cell table:number-columns-repeated=\"16384\"/></table:table-row></table:table></office:spreadsheet></office:body></office:document-content>";
        try (Documents d = Pack.open("a.ods", new Pack().add("mimetype", "application/vnd.oasis.opendocument.spreadsheet").add("content.xml", s).done())) {
            Check.same("1: A=1,50/1 C=a\nb c D=a\nb c\n2: A=x C= D=\n3: A=x C= D=\n", shown(d.sheets.all.get(0)));
            Check.that(d.sheets.all.get(0).width(0) > 13, "one inch");
        }
    }

    private static Csv csv(String s) throws IOException {
        return new Csv(Rope.of(s), (char) 0, Stop.NEVER);
    }

    @Test
    public void commas() throws IOException {
        Check.same("1: A=a/2 B=b/2\n2: A=1/1 B=x,y\n3: A=2/1 B=say \"hi\"\n4: A=3/1 B=two\nlines\n", shown(csv("a,b\r\n1,\"x,y\"\r\n2,\"say \"\"hi\"\"\"\n3,\"two\nlines\"")));
        Check.same("1: A=a/2 B=b/2 C=c/2\n2: A=1,5/1 B=2 x C=\n", shown(csv("a;b;c\n1,5;2 x\n")));
        Check.same("1: A=a/2 B=b/2\n2: A=c B=d\n", shown(csv("a\tb\nc\td")));
        Check.same("1: A=x/2 B=y/2\n2: A=1/1 B=2/1\n", shown(csv("sep=|\r\nx|y\r\n1|2\r\n")));
        Check.same("1: A=1/1 B=2/1\n2: A=3/1 B=4/1\n", shown(csv("1,2\r3,4\r")));
        // Quotes in the middle and one that is never closed are letters.
        Check.same("1: A=5\" x/2 B=a\"\"b/2\n2: A=\"open B=c\n3: A=d B=e\n", shown(csv("5\" x,a\"\"b\n\"open,c\nd,e")));
        Check.same("1: A=\n", shown(csv("")));
    }

    /** The rows that are found in one go are the ones that a slow and simple reader finds. */
    @Test
    public void commasLikeASimpleReader() throws IOException {
        Random r = new Random(3);
        String letters = "a,\"\n\r1";
        for (int i = 0; i < 30_000; i++) {
            StringBuilder b = new StringBuilder();
            int n = r.nextInt(14);
            for (int k = 0; k < n; k++) b.append(letters.charAt(r.nextInt(letters.length())));
            String s = b.toString();
            Csv c = new Csv(Rope.of(s), ',', Stop.NEVER);
            StringBuilder got = new StringBuilder();
            for (int row = 0; row < c.rows(); row++) {
                for (int col = 0; col < c.columns(); col++) got.append(c.text(row, col)).append('|');
                got.append("/");
            }
            StringBuilder want = new StringBuilder();
            int columns = 0;
            List<List<String>> rows = simple(s);
            for (List<String> x : rows) columns = Math.max(columns, x.size());
            for (List<String> x : rows) {
                for (int col = 0; col < columns; col++) want.append(col < x.size() ? x.get(col) : "").append('|');
                want.append("/");
            }
            Check.same(want.toString(), got.toString(), s.replace("\n", "\\n").replace("\r", "\\r"));
        }
    }

    private static List<List<String>> simple(String s) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        int i = 0;
        while (true) {
            StringBuilder v = new StringBuilder();
            if (i < s.length() && s.charAt(i) == '"') {
                int k = i + 1;
                boolean closed = false;
                StringBuilder in = new StringBuilder();
                while (k < s.length()) {
                    if (s.charAt(k) == '"') {
                        if (k + 1 < s.length() && s.charAt(k + 1) == '"') {
                            in.append('"');
                            k += 2;
                            continue;
                        }
                        closed = true;
                        k++;
                        break;
                    }
                    in.append(s.charAt(k++));
                }
                if (closed) {
                    v = in;
                    i = k;
                }
            }
            while (i < s.length() && s.charAt(i) != ',' && s.charAt(i) != '\n' && s.charAt(i) != '\r') v.append(s.charAt(i++));
            row.add(v.toString());
            if (i >= s.length()) break;
            char c = s.charAt(i++);
            if (c == ',') continue;
            if (c == '\r' && i < s.length() && s.charAt(i) == '\n') i++;
            rows.add(row);
            row = new ArrayList<>();
            if (i >= s.length()) return rows;
        }
        rows.add(row);
        return rows;
    }

    @Test
    public void manyCells() throws IOException {
        Cells c = new Cells(new Cells.Texts());
        Random r = new Random(1);
        for (int row = 0; row < 200_000; row += 1 + r.nextInt(3)) for (int col = r.nextInt(4); col < 12; col += 1 + r.nextInt(4)) Check.that(c.put(row, col, row + "x" + col, col % 2), "fits");
        c.done();
        for (int i = 0; i < 100_000; i++) {
            int row = r.nextInt(c.rows()), col = r.nextInt(c.columns());
            String t = c.text(row, col);
            Check.that(t.isEmpty() || t.equals(row + "x" + col), t);
            if (!t.isEmpty()) Check.same(col % 2, c.look(row, col));
        }
        Check.same("A Z AA AZ BA ZZ AAA", Sheet.letters(0) + " " + Sheet.letters(25) + " " + Sheet.letters(26) + " " + Sheet.letters(51) + " " + Sheet.letters(52) + " " + Sheet.letters(701) + " " + Sheet.letters(702));
    }
}
