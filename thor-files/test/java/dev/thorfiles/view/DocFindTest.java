package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.edit.LineEnd;
import dev.thorfiles.edit.MemorySource;
import dev.thorfiles.edit.Search;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.List;

public class DocFindTest {
    private static Doc page(String markdown) throws IOException {
        return Documents.markdown(new MemorySource("memory"), "/x.md", markdown, Stop.NEVER).doc;
    }

    private static String all(Doc d) {
        int last = d.blocks.size() - 1;
        int[] n = {-1, 0};
        Doc.texts(d.blocks.get(last), b -> {
            n[0]++;
            n[1] = b.text.length();
        });
        return DocFind.text(d, 0, 0, 0, last, n[0], n[1]);
    }

    @Test
    public void copiesAsItWouldBeTyped() throws IOException {
        Doc d = page("# Head\n\nSome *words*\nhere.\n\n- one\n- two\n  - deeper\n\n| a | b |\n|---|---|\n| 1 | 2 |\n| 3 |  |\n\n```\ncode\n  more\n```\n\nEnd");
        Check.same("Head\nSome words here.\n• one\n• two\n  ◦ deeper\na\tb\n1\t2\n3\ncode\n  more\nEnd", all(d));
        Check.same("ome wor", DocFind.text(d, 1, 0, 1, 1, 0, 8));
        Check.same("ead\nSome", DocFind.text(d, 0, 0, 1, 1, 0, 4));
        // From the middle of a table to the text below it.
        int table = 0;
        while (d.blocks.get(table).kind != Doc.Kind.TABLE) table++;
        Check.same("2\n3\nco", DocFind.text(d, table, 3, 0, table + 1, 0, 2));
        Check.same("b\n1", DocFind.text(d, table, 1, 0, table, 2, 1));
    }

    @Test
    public void piecesBecomeOneAgain() throws IOException {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 3000; i++) code.append("line ").append(i).append('\n');
        Doc d = page("```\n" + code + "```");
        Check.that(d.blocks.size() > 3, "cut");
        Check.same(code.toString().trim(), all(d));
    }

    @Test
    public void findsInTables() throws IOException {
        Doc d = page("Sea\n\n| sea | b |\n|---|---|\n| 1 | the sea, the SEA |\n\nno");
        List<DocFind.Hit> h = DocFind.all(d, Search.of("sea", false, false, false, LineEnd.LF), 100, Stop.NEVER);
        Check.same(4, h.size());
        Check.same(3, h.get(3).piece);
        Check.same("the sea, the SEA", h.get(3).block.text);
        Check.same(2, DocFind.all(d, Search.of("sea", false, false, false, LineEnd.LF), 2, Stop.NEVER).size());
        int[] at = new int[2];
        Check.same("the sea, the SEA", DocFind.around(h.get(3), at));
        Check.same(13, at[0]);
    }

    @Test
    public void wordsAroundAHit() throws IOException {
        String text = "word ".repeat(40) + "needle " + "tail ".repeat(40);
        Doc d = page(text);
        DocFind.Hit h = DocFind.all(d, Search.of("needle", false, false, false, LineEnd.LF), 1, Stop.NEVER).get(0);
        int[] at = new int[2];
        String s = DocFind.around(h, at);
        Check.same("needle", s.substring(at[0], at[1]));
        Check.that(s.startsWith("… word") && s.endsWith("…") && s.length() < 160, s);
    }

    @Test
    public void howFarItIs() throws IOException {
        Doc d = page("a\n\n" + "b".repeat(1000) + "\n\n---\n\nc");
        long[] w = DocFind.weights(d);
        float[] part = new float[1];
        for (int row = 0; row < d.blocks.size(); row++) {
            for (float p : new float[] {0, 0.25f, 0.9f}) {
                double t = DocFind.through(w, row, p);
                Check.same(row, DocFind.at(w, t + 1e-12, part));
                Check.that(Math.abs(part[0] - p) < 0.01, row + ": " + part[0] + " instead of " + p);
            }
        }
        Check.same(0, DocFind.at(w, 0, part));
        Check.same(d.blocks.size() - 1, DocFind.at(w, 1, part));
        Check.same(0.0, DocFind.through(DocFind.weights(new Doc()), 0, 0));
    }
}
