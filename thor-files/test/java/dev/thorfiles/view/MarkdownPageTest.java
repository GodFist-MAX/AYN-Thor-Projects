package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.IOException;
import java.util.Random;

public final class MarkdownPageTest {
    private static void check(String md, String want) throws IOException {
        Check.same(want, Shown.of(HtmlTest.read(MarkdownPage.of(md))), md);
    }

    @Test
    public void blocks() throws IOException {
        check("# A *b* #\n\nText\nmore  \nnew\n\nB\n===\nC\n---\n***\n", "# A {i:b}\nText more\\nnew\n# B\n## C\n---\n");
        check("```java\nint a < b;\n\n```\n~~~\n```\n~~~\n    code\n", "`java:{c:int a < b;}`\n`{c:```}`\n`{c:code}`\n");
        check("> a\nb\n> > c\n\nd", "> a b\n> > c\nd\n");
        check("text\n    not code\n- item", "text not code\n\u2022 item\n");
        check("---\ntitle: x\n---\n# A", "`yaml:{c:title: x}`\n# A\n");
        check("> [!WARNING]\n> Hot", "> {b:Warning}\n> Hot\n");
        check("", "");
    }

    @Test
    public void lists() throws IOException {
        check("- a\n- b\n  - c\n    d\n- [x] e\n\n1) x\n2) y", "\u2022 a\n\u2022 b\n  \u25E6 c d\n\u2022 \u2611 e\n1. x\n2. y\n");
        check("- a\n\n  b\n\n- c\n\nd", "\u2022 a\n  b\n\u2022 c\nd\n");
        check("3. a\n   ```\n   x\n   ```\n4. b", "3. a\n  `{c:x}`\n4. b\n");
        check("* a\n\n    * b\n", "\u2022 a\n  \u25E6 b\n");
        check("In 1999.\n2. no list", "In 1999. 2. no list\n");
        check("- a\n***\n- b", "\u2022 a\n---\n\u2022 b\n");
    }

    @Test
    public void inline() throws IOException {
        check("**a** __b__ *c* _d_ ***e*** ~~f~~ `g*h*`", "{b:a} {b:b} {i:c} {i:d} {bi:e} {s:f} {c:g*h*}\n");
        check("snake_case_name 2*3*4 a * b * c **bold*", "snake_case_name 2{i:3}4 a * b * c *{i:bold}\n");
        check("\\*a\\* &amp; &lt; <b>x</b> 1 < 2 \\\\", "*a* & < {b:x} 1 < 2 \\\n");
        check("``a`b`` `c", "{c:a`b} `c\n");
        check("[a *b*](x.md \"t\") ![p](p.png) [r] [s][r] [none]\n\n[r]: <y z>", "{(x.md):a }{i(x.md):b} {!(p.png):} {(y z):r} {(y z):s} [none]\n");
        check("https://example.com/a_b. <https://x.org> a@b.c", "{(https://example.com/a_b):https://example.com/a_b}. {(https://x.org):https://x.org} a@b.c\n");
        check("[![i](i.png)](to)", "!i.png i\n");
        check("a[^1].\n\n[^1]: Note *x*\n", "a{U(#fn-1):1}.\n---\n1. Note {i:x}\n");
        check("[a](b(c)d) [x](javascript:y)", "{(b(c)d):a} x\n");
    }

    @Test
    public void tables() throws IOException {
        check("| a | b |\n|---|:-:|\n| 1 | `x|y` |\n| 2 |\n\nz", "table 2 heads 1\n| 0: {b:a} | 1: <center>{b:b} \n| 0: 1 | 1: <center>{c:x|y} \n| 0: 2 | 1:  \nz\n");
        check("a | b\n--- | ---\n1 | 2\\|3", "table 2 heads 1\n| 0: {b:a} | 1: {b:b} \n| 0: 1 | 1: 2|3 \n");
        check("a | b\nc", "a | b c\n");
    }

    @Test
    public void html() throws IOException {
        check("<p align=\"center\">\n  <img src=\"a.png\">\n</p>\n\n*x*", "<center>!a.png\n{i:x}\n");
        check("<details><summary>S</summary>\n\n- a\n\n</details>", "{b:S}\n\u2022 a\n");
        check("a <sub>b</sub><!-- c --> d", "a {D:b} d\n");
        check("<script>\nalert(1)\n\n# x\n</script>\ny", "y\n");
    }

    @Test
    public void headingsHaveNames() throws IOException {
        Doc d = HtmlTest.read(MarkdownPage.of("# Hello, *World*!\n# Hello World\n[x](#hello-world-1)"));
        Check.same(0, d.anchors.get("#hello-world"));
        Check.same(1, d.anchors.get("#hello-world-1"));
    }

    @Test
    public void anyTextEnds() throws IOException {
        String bits = "*_`~[]()!<>#-+=|\\&:> \n\n\n\t 1.ab\"";
        for (int seed = 0; seed < 4000; seed++) {
            Random r = new Random(seed);
            StringBuilder b = new StringBuilder();
            for (int i = r.nextInt(200); i > 0; i--) b.append(bits.charAt(r.nextInt(bits.length())));
            Doc d = HtmlTest.read(MarkdownPage.of(b.toString()));
            for (Doc.Block k : d.blocks) HtmlTest.spans(k, b.toString());
        }
        long t = System.nanoTime();
        for (String s : new String[]{"*a ", "[", "![", "> ", "`a", "**a* ", "- ", "<a ", "((", "[a](", "_a", "|", "~~a ", "&"}) HtmlTest.read(MarkdownPage.of(s.repeat(20_000)));
        long ms = (System.nanoTime() - t) / 1_000_000;
        Check.that(ms < 20_000, "took " + ms + " ms");
    }
}
