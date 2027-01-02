package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.List;

/** What is too long for one piece is cut, and nothing of it gets lost. */
public class DocTest {
    private static Doc.Writer writer(Doc d, Doc.Kind kind) {
        Doc.Writer w = new Doc.Writer(d);
        w.kind = kind;
        return w;
    }

    private static String together(List<Doc.Block> blocks) {
        StringBuilder b = new StringBuilder();
        for (Doc.Block k : blocks) b.append(k.joint == null ? "¶" : k.joint).append(k.text);
        return b.toString();
    }

    private static Doc.Cell cell(Doc d, Doc.Writer w, String text, int high) {
        Doc.Cell c = new Doc.Cell();
        c.high = high;
        w.open(c);
        w.add(text);
        w.close();
        return c;
    }

    @Test
    public void longTextsAreCutBetweenWords() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; text.length() < 50_000; i++) text.append("word").append(i).append(' ');
        String all = text.toString().trim();
        Doc d = new Doc();
        Doc.Writer w = writer(d, Doc.Kind.TEXT);
        w.marker = "•";
        w.add(all);
        w.end();
        w.add("The next one.");
        w.end();
        Check.that(d.blocks.size() == 6, "cut into pieces: " + d.blocks.size());
        for (Doc.Block b : d.blocks) Check.that(b.text.length() <= Doc.LONG && !b.text.startsWith(" ") && !b.text.endsWith(" "), "a piece of " + b.text.length());
        Check.same("•", d.blocks.get(0).marker);
        Check.same(null, d.blocks.get(1).marker);
        Check.same("¶" + all + "¶The next one.", together(d.blocks));
    }

    @Test
    public void codeIsCutAtTheEndOfALine() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 1000; i++) text.append("    line ").append(i).append(i % 7 == 0 ? "\n\n" : "\n");
        String all = text.toString().replaceAll("\n+$", "");
        Doc d = new Doc();
        Doc.Writer w = writer(d, Doc.Kind.CODE);
        w.language = "text";
        w.add(all);
        w.end();
        for (int i = 1; i < d.blocks.size(); i++) Check.same("\n", d.blocks.get(i).joint);
        for (Doc.Block b : d.blocks) Check.same("text", b.language);
        Check.same("¶" + all, together(d.blocks));
    }

    @Test
    public void onePieceWithoutSpacesKeepsItsLetters() {
        String all = "😀".repeat(20_000);
        Doc d = new Doc();
        Doc.Writer w = writer(d, Doc.Kind.TEXT);
        w.add("x");
        w.add(all);
        w.end();
        for (Doc.Block b : d.blocks) Check.that(!Character.isHighSurrogate(b.text.charAt(b.text.length() - 1)), "a letter was cut in two");
        Check.same("¶x" + all, together(d.blocks));
    }

    @Test
    public void looksStayWithTheirWords() {
        Doc d = new Doc();
        Doc.Writer w = writer(d, Doc.Kind.TEXT);
        StringBuilder bold = new StringBuilder();
        for (int i = 0; i < 9000; i++) {
            w.style = i % 3 == 0 ? Doc.BOLD : 0;
            String word = "w" + i;
            w.add(word);
            if (w.style == Doc.BOLD) bold.append(word).append('\n');
            w.style = 0;
            w.add(" ");
        }
        w.end();
        StringBuilder found = new StringBuilder();
        for (Doc.Block b : d.blocks) for (int i = 0; i < b.spans.length; i += 5) found.append(b.text, b.spans[i], b.spans[i + 1]).append('\n');
        Check.that(d.blocks.size() > 2, "cut into pieces");
        Check.same(bold.toString(), found.toString());
    }

    @Test
    public void longTablesAreCutBetweenRows() {
        Doc d = new Doc();
        Doc.Writer w = new Doc.Writer(d);
        Doc.Table t = new Doc.Table();
        for (int i = 0; i < 200; i++) {
            Doc.Cell a = cell(d, w, "a" + i, i == 35 ? 20 : 1), b = cell(d, w, "b" + i, 1);
            a.head = b.head = i == 0;
            t.rows.add(i > 35 && i < 55 ? new Doc.Cell[] {b} : new Doc.Cell[] {a, b});
        }
        w.table(t);
        int rows = 0;
        for (Doc.Block b : d.blocks) {
            Check.same(Doc.Kind.TABLE, b.kind);
            Check.that(b.table.whole == t, "the pieces know their table");
            Check.same(2, b.table.columns);
            Check.same(rows == 0 ? 1 : 0, b.table.heads);
            Check.same(rows == 0 ? null : "\n", b.joint);
            rows += b.table.rows.size();
            Check.that(rows <= 36 || rows >= 55, "a cell that reaches down is in one piece");
        }
        Check.same(200, rows);
        Check.that(d.blocks.size() > 3, "cut into pieces");
    }

    @Test
    public void tablesForTheLayoutAreNotTables() {
        Doc d = new Doc();
        Doc.Writer w = new Doc.Writer(d);
        Doc.Table t = new Doc.Table();
        Doc.Cell menu = cell(d, w, "Menu", 1), page = new Doc.Cell();
        w.open(page);
        for (int i = 0; i < 100; i++) {
            w.add("This paragraph " + i + " belongs to the page, and it has some more words in it so that it isn't short.");
            w.end();
        }
        w.close();
        t.rows.add(new Doc.Cell[] {menu, page});
        w.table(t);
        Check.same(101, d.blocks.size());
        Check.same("Menu", d.blocks.get(0).text);

        Doc box = new Doc();
        w = new Doc.Writer(box);
        t = new Doc.Table();
        t.rows.add(new Doc.Cell[] {cell(box, w, "A note in a frame.", 1)});
        w.table(t);
        Check.same("A note in a frame.\n", Shown.of(box));
    }
}
