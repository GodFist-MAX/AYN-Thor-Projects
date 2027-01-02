package dev.thorfiles.nav;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;

import java.util.Collections;
import java.util.EnumSet;
import java.util.function.Predicate;

public class ViewModeTest {
    private static boolean fits(String text, String name) {
        return ViewMode.names(text).test(name);
    }

    @Test
    public void words() {
        Check.that(fits("", "anything.txt"), "nothing typed lets everything through");
        Check.that(fits("  ", "anything.txt"), "and so do spaces");
        Check.that(fits("coast", "My Coast 01.jpg"), "part of the name is enough");
        Check.that(fits("01 coast", "My Coast 01.jpg"), "the words can stand in any order");
        Check.that(!fits("coast 02", "My Coast 01.jpg"), "all of them have to be there");
        Check.that(fits("creme", "Crème brûlée.txt"), "accents don't matter");
        Check.that(fits("CRÈME", "creme.txt"), "on neither side");
    }

    @Test
    public void patterns() {
        Check.that(fits("*.jpg", "a.JPG"), "capitals don't matter");
        Check.that(!fits("*.jpg", "a.jpeg"), "another ending");
        Check.that(!fits("*.jpg", "a.jpg.txt"), "a pattern is about the whole name");
        Check.that(fits("coast-??.*", "coast-07.png"), "two characters");
        Check.that(!fits("coast-??.*", "coast-7.png"), "only one character");
        Check.that(fits("*a*b*c", "xxaxxbxxabc"), "a star can take a c as well");
        Check.that(!fits("*a*b*c", "xxaxxbxxabcd"), "something is left at the end");
        Check.that(fits("*", ""), "a star can be nothing");
        Check.that(fits("**", "a"), "two stars are like one");
        Check.that(!fits("?", ""), "a question mark is one character");
        Check.that(fits("a.b*", "a.b"), "a dot is only a dot");
        Check.that(!fits("a.b*", "axb"), "and not any character");
    }

    @Test(seconds = 5)
    public void manyStarsAreNoProblem() {
        StringBuilder name = new StringBuilder(), pattern = new StringBuilder();
        for (int i = 0; i < 250; i++) name.append('a');
        for (int i = 0; i < 60; i++) pattern.append("*a");
        Check.that(!fits(pattern + "*b", name.toString()), "no b in it");
    }

    @Test
    public void filter() {
        FileItem folder = FileItem.folder("/Trips", 0), photo = FileItem.file("/a.jpg", 1, 0), text = FileItem.file("/a.txt", 1, 0), dot = FileItem.file("/.a.jpg", 1, 0);
        Predicate<FileItem> f = ViewMode.NORMAL.filter();
        Check.that(f.test(folder) && f.test(photo) && f.test(text), "everything else shows");
        Check.that(!f.test(dot), "hidden ones stay out");
        Check.that(!ViewMode.NORMAL.filters(), "but that is no filter");
        Check.that(ViewMode.NORMAL.hidden(true).filter().test(dot), "until the user wants them");
        ViewMode photos = ViewMode.NORMAL.only("", EnumSet.of(Kind.IMAGE));
        Check.that(photos.filters(), "a kind is a filter");
        Check.that(photos.filter().test(photo) && !photos.filter().test(text), "only that kind");
        Check.that(photos.filter().test(folder), "folders stay, or nobody gets into them");
        Check.that(!ViewMode.NORMAL.only("b", Collections.emptySet()).filter().test(folder), "but a name counts for them too");
    }

    @Test
    public void comesBackFromItsText() {
        ViewMode m = ViewMode.NORMAL.form(ViewMode.Form.GRID).size(3).order(new Order(Order.By.SIZE, true, false)).hidden(true)
                .only("a; b;c", EnumSet.of(Kind.IMAGE, Kind.VIDEO));
        ViewMode back = ViewMode.parse(m.save());
        Check.same(m, back);
        Check.same("a; b;c", back.text);
        Check.same(EnumSet.of(Kind.IMAGE, Kind.VIDEO), back.kinds);
        Check.same(ViewMode.NORMAL, ViewMode.parse(ViewMode.NORMAL.save()));
    }

    @Test
    public void nonsenseIsNormal() {
        for (String s : new String[] {null, "", "grid", "grid;1", "hexagon;1;name;;;", "grid;x;name;;;", "grid;1;name;;NOTHING;"}) {
            Check.same(ViewMode.NORMAL, ViewMode.parse(s), s);
        }
        Check.same(ViewMode.LARGEST, ViewMode.NORMAL.size(99).size);
        Check.same(0, ViewMode.NORMAL.size(-5).size);
    }
}
