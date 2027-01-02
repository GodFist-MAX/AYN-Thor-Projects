package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** What becomes of names that are too long for a file system. */
public final class NamesTest {
    private static final String[] LONG = {"夏休みの旅行で撮った写真と動画".repeat(7) + ".jpg", "x".repeat(400), "a." + "b".repeat(300), "." + "c".repeat(300), "\uD83C\uDF31".repeat(70) + ".png",
            "é".repeat(140) + ".tar.gz", "d".repeat(253) + ".md", "e".repeat(300) + "." + "字".repeat(19)};

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    @Test
    public void longOnesStayDifferent() {
        Set<String> all = new HashSet<>();
        for (String name : LONG) {
            int dot = name.lastIndexOf('.');
            String end = dot > 0 && name.length() - dot <= 20 ? name.substring(dot) : "", start = name.substring(0, name.length() - end.length());
            for (int i = 0; i < 1000; i++) {
                String s = start + i + end, cut = Names.fit(s);
                Check.that(bytes(cut) <= 255 && bytes(cut) > 200, "it fits, and is as long as can be: " + cut);
                Check.that(cut.endsWith(end), "the ending stays: " + cut);
                Check.same(cut, new String(cut.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8), "no half signs");
                Check.same(cut, Names.fit(s), "the same name always becomes the same one");
                Check.same(cut, Names.fit(cut), "and isn't cut twice");
                Check.that(all.add(cut), "it is there already: " + cut);
            }
        }
    }

    @Test
    public void numbersAlwaysFit() {
        for (String name : LONG) {
            Set<String> all = new HashSet<>();
            for (int n : new int[] {2, 3, 9, 10, 11, 99, 100, 101, 12345, 12346, Integer.MAX_VALUE - 1, Integer.MAX_VALUE}) {
                String s = Names.numbered(name, n), folder = Names.roomy(name) + " (" + n + ")";
                Check.that(bytes(s) <= 255 && bytes(folder) <= 255, "it fits: " + s + " " + folder);
                Check.that(s.contains(" (" + n + ")") && all.add(s), "it has its number: " + s);
            }
        }
        Check.same("photo (2).jpg", Names.numbered("photo.jpg", 2));
        Check.same("backup (3).tar.gz", Names.numbered("backup.tar.gz", 3));
        Check.same("Mr. Somebody's holiday pictures (2)", Names.numbered("Mr. Somebody's holiday pictures", 2));
    }

    @Test
    public void shortOnesStayAsTheyAre() {
        for (String s : new String[] {"a", "photo.jpg", "x".repeat(255), "字".repeat(85), "x".repeat(251) + ".txt"}) Check.same(s, Names.fit(s));
    }

    /** Whether two paths of an archive are those of the same file. */
    @Test
    public void paths() {
        for (String s : new String[] {"a/b", "./a/b", "a//b", "a/./b", "a/b/"}) Check.same(id("a/b", false), id(s, false), s);
        for (String s : new String[] {"/a/b", "../a/b", "ab", "a\nb", "b/a", "a/b/c", "a", ""}) Check.that(id("a/b", false) != id(s, false), "another one: " + s);
        for (String s : new String[] {"/a/b", "../a/b", "/../../a/b", "//a/b"}) Check.same(id("a/b", false), id(s, true), s);
    }

    private static long id(String path, boolean inside) {
        return Names.id(path.getBytes(StandardCharsets.UTF_8), inside);
    }
}
