package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.io.StringReader;
import java.util.Random;

public final class HtmlTest {
    static Doc read(String html) throws IOException {
        Doc d = new Doc();
        Doc.Writer w = new Doc.Writer(d);
        d.title = new Html(new StringReader(html), d, w, new Html.Addresses() {
            @Override
            public String picture(String a) {
                return a.startsWith("http") ? null : a;
            }

            @Override
            public String link(String a) {
                return a.startsWith("javascript:") ? null : a;
            }

            @Override
            public String sheet(String a) {
                return a.equals("a.css") ? ".it { font-style: italic }" : null;
            }
        }, new StyleSheet(), "#", Stop.NEVER).read();
        return d;
    }

    private static void check(String html, String want) throws IOException {
        Check.same(want, Shown.of(read(html)), html);
    }

    @Test
    public void paragraphs() throws IOException {
        check("<p>a  b\n c</p><p>d", "a b c\nd\n");
        check("a<br>b<br/>\n c", "a\\nb\\nc\n");
        check("<h2>T</h2>text<hr>more", "## T\ntext\n---\nmore\n");
        check("a <b>b <i>c</i></b> d", "a {b:b }{bi:c} d\n");
        check("<div>a<div>b</div>c</div>", "a\nb\nc\n");
        check("&lt;p&gt; &auml;&#228;&#xE4; &unknown; a&b &copy", "<p> \u00E4\u00E4\u00E4 &unknown; a&b \u00A9\n");
        check("", "");
        check("<p></p><p> </p>", "");
    }

    @Test
    public void listsAndQuotes() throws IOException {
        check("<ul><li>a<li>b<ol start=3><li>c</li><li>d</ol><li>e</ul>f", "\u2022 a\n\u2022 b\n  3. c\n  4. d\n\u2022 e\nf\n");
        check("<blockquote><p>a</p><blockquote>b</blockquote></blockquote>c", "> a\n> > b\nc\n");
        check("<dl><dt>a<dd>b<dt>c</dl>", "{b:a}\n  b\n{b:c}\n");
        check("<ul><li><p>a</p><p>b</p></li></ul>", "\u2022 a\n  b\n");
        check("<ul><li>a<pre>b</pre><ul><li><p>c<p>d</ul></ul>e", "\u2022 a\n  `b`\n  \u25E6 c\n    d\ne\n");
    }

    @Test
    public void code() throws IOException {
        check("<pre><code class=\"x language-java\">int a;\n\n  b\n</code></pre>x", "`java:{c:int a;\\n\\n  b}`\nx\n");
        check("<pre>\na\n  b</pre>", "`\\na\\n  b`\n");
        check("a <code>b</code>", "a {c:b}\n");
    }

    @Test
    public void tables() throws IOException {
        check("<table><tr><th>a<th>b<tr><td>1<td>2</table>x", "table 2 heads 1\n| 0: {b:a} | 1: {b:b} \n| 0: 1 | 1: 2 \nx\n");
        check("<table><tr><td colspan=2>a</td><td rowspan=2>b</td></tr><tr><td>c</td><td>d</td></tr></table>", "table 3\n| 0w2: a | 2h2: b \n| 0: c | 1: d \n");
        check("<table><tr><td>a<table><tr><td>b<td>c</table>d</td><td>e</td></tr></table>", "table 2\n| 0: a / table 2 / | 0: b | 1: c  / d | 1: e \n");
        check("<table><tr><td><p>a<p>b<td>c</table>", "table 2\n| 0: a / b | 1: c \n");
        check("<table><tr><td>a<tr><td><table><tr><td>b</table>c</table>", "a\nb\nc\n");
        check("<table></table>a", "a\n");
    }

    @Test
    public void pictures() throws IOException {
        check("<p><img src='a.png' alt='A' width=10 height=20px></p>", "!a.png 10x20 A\n");
        check("x <img src=a.png> y", "x {!(a.png):} y\n");
        check("<img src='https://example.com/a.png' alt='far'>", "[far]\n");
        Check.same(1, read("<img src='https://example.com/a.png'>").missing.size());
        check("<svg><image xlink:href='c.jpg' width='100%'/></svg>", "!c.jpg\n");
    }

    @Test
    public void nothingRuns() throws IOException {
        check("a<script>document.write('<p>b</p>')</script>c<style>p{}</style><iframe src=x>d</iframe>", "ac\n");
        check("<a href='javascript:alert(1)'>a</a> <a href='#x'>b</a><p id=x>c", "a {(#x):b}\nc\n");
        Check.same(1, read("a<p id=x>c").anchors.get("#x"));
        check("<button onclick=x>no</button><select><option>no</select>yes", "yes\n");
    }

    @Test
    public void styles() throws IOException {
        check("<style>.b{font-weight:bold} p.c, h1 {text-align: center} .gone{display:none} @media print{.b{display:none}} a b {color:red}</style><p class='b c'>a</p><span class=gone>no</span><span style='color:#f00;font-style:italic'>r</span>",
                "<center>{b:a}\n{iff0000:r}\n");
        check("<head><link rel=stylesheet href=a.css><title>T &amp; U</title></head><body><i>a<span class=it>b</span></i><em style='font-style:normal'>c</em>", "{i:ab}c\n");
        Check.same("T & U", read("<title>T &amp; U</title>x").title);
        check("<p style='page-break-before:always'>a</p>", "a\n");
        check("x<p style='page-break-before:always'>a</p>", "x\n===\na\n");
        check("<p style='text-transform:uppercase'>abc</p>d", "ABC\nd\n");
    }

    @Test
    public void wrongTags() throws IOException {
        check("<b>a<p>b</b>c</p>d", "{b:a}\n{b:b}c\nd\n");
        check("<a href='x'>a<div>b</a>c</div>", "{(x):a}\n{(x):b}c\n");
        check("<ul><li></li><li>a<ul><li>b</ul></ul>", "\u2022 \n\u2022 a\n  \u25E6 b\n");
        check("a < b <3 <", "a < b <3 <\n");
        check("</p></div>a<!-- <p>b --> c<!--", "a c\n");
        check("<p>a<!doctype html [<!ENTITY x 'y'>]>&x;</p>", "a&x;\n");
    }

    @Test
    public void deepAndRandomPages() throws IOException {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 100_000; i++) b.append("<div><b>");
        b.append("deep");
        Check.that(Shown.of(read(b.toString())).contains("deep"), "a hundred thousand tags in each other");
        b.setLength(0);
        for (int i = 0; i < 2000; i++) b.append("<table><tr><td>");
        read(b.append("x").toString());
        String[] bits = {"<p>", "</p>", "<table>", "</table>", "<tr>", "</tr>", "<td>", "</td>", "<ul>", "</ul>", "<li>", "a", " ", "<b>", "</b>", "<pre>", "</pre>", "<img src=x>", "<br>", "<h1>", "</h1>", "&amp;", "&", "<", ">", "\"", "<!--", "-->", "<a href=#x>",
                "</a>", "<title>", "</title>", "<style>", "</style>", "<td colspan=99999999>", "<q>", "</q>", "<div align=center>"};
        for (int seed = 0; seed < 3000; seed++) {
            Random r = new Random(seed);
            b.setLength(0);
            for (int i = r.nextInt(80); i > 0; i--) b.append(bits[r.nextInt(bits.length)]);
            Doc d = read(b.toString());
            for (Doc.Block k : d.blocks) spans(k, b.toString());
        }
    }

    @Test
    public void cellsEndWithEverythingInThem() throws IOException {
        check("<table><tr><td>a<div>b</td><td>c</td></tr><tr><td><p>d</tr><tr><th>e<th>f</table>g", "table 2\n| 0: a / b | 1: c \n| 0: d \n| 0: {b:e} | 1: {b:f} \ng\n");
    }

    static void spans(Doc.Block k, String from) {
        int last = 0;
        for (int i = 0; i < k.spans.length; i += 5) {
            Check.that(k.spans[i] >= last && k.spans[i + 1] > k.spans[i] && k.spans[i + 1] <= k.text.length(), "looks are in order and inside of the text: " + from);
            last = k.spans[i + 1];
        }
        if (k.table == null) return;
        for (Doc.Cell[] row : k.table.rows) for (Doc.Cell c : row) for (Doc.Block b : c.blocks) spans(b, from);
    }
}
