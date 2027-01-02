package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.Random;

public class GridTest {
    private static String rows(String s, int width) {
        Grid g = Grid.of(s, width, 4);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < g.rows(); i++) out.append(i > 0 ? "|" : "").append(s, g.start(i), g.end(i));
        return out.toString();
    }

    @Test
    public void linesAreCutBehindSpacesAndSigns() {
        Check.same("", rows("", 10));
        Check.same("short", rows("short", 10));
        Check.same("one two |three four", rows("one two three four", 10));
        Check.same("call(a,|b,c)", rows("call(a,b,c)", 8));
        Check.same("aaaaaaaaaa|aaaaaaaaaa|aa", rows("a".repeat(22), 10));
        Check.same("one        |two", rows("one        two", 6));
        Check.same("no limit at all", rows("no limit at all", 0));
    }

    @Test
    public void laterRowsStartAsFarInAsTheLine() {
        Grid g = Grid.of("    return one + two;", 14, 4);
        Check.same(2, g.rows());
        Check.same(4, g.column(g.start(1), 1));
        Check.same(0, g.column(0, 0));
        Check.same(4, g.column(4, 0));
        // More than half of the width is too far in.
        g = Grid.of("        return one;", 12, 4);
        Check.same(0, g.column(g.start(1), 1));
    }

    @Test
    public void tabsGoToTheNextStop() {
        Grid g = Grid.of("\ta\tbc\td", 0, 4);
        Check.same(4, g.column(1, 0));
        Check.same(5, g.column(2, 0));
        Check.same(8, g.column(3, 0));
        Check.same(12, g.column(6, 0));
        Check.same(13, g.width(0));
        Check.same(1, g.at(0, 3));
        Check.same(0, g.at(0, 1.5f));
    }

    @Test
    public void columnsAndPlacesFitTogether() {
        Random r = new Random(3);
        for (int k = 0; k < 4000; k++) {
            StringBuilder b = new StringBuilder();
            for (int i = r.nextInt(70); i > 0; i--) b.append(" \tab,c(d)".charAt(r.nextInt(9)));
            String s = b.toString();
            int width = r.nextInt(4) == 0 ? 0 : 5 + r.nextInt(20);
            Grid g = Grid.of(s, width, 1 + r.nextInt(8));
            Check.same(0, g.start(0));
            Check.same(s.length(), g.end(g.rows() - 1));
            for (int row = 0; row < g.rows(); row++) {
                Check.that(g.end(row) > g.start(row) || s.isEmpty(), "no empty row in " + s);
                for (int at = g.start(row); at < g.end(row); at++) {
                    Check.same(row, g.row(at));
                    Check.that(g.column(at + 1, row) > g.column(at, row), "columns grow");
                    Check.same(at, g.at(row, g.column(at, row)));
                    if (width > 0 && !Syntax.space(s.charAt(at))) Check.that(g.column(at, row) < width, "nothing but spaces sticks out");
                }
            }
        }
    }
}
