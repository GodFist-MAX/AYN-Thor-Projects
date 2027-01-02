package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.edit.MemorySource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Random;

/** Every kind of document becomes the same readable text, and a damaged or hostile one harms nothing. */
public final class DocumentsTest {
    private static final byte[] PICTURE = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    private static String p(String text) {
        return "<w:p><w:r><w:t>" + text + "</w:t></w:r></w:p>";
    }

    private static void docx(String want, String body) throws IOException {
        Check.same(want, Pack.shown("a.docx", Pack.docx(body).done()), body);
    }

    @Test
    public void wordText() throws IOException {
        docx("a\nb\n", p("a") + "<w:p/>" + p("b"));
        docx("one {b:two} {i:three}\\nfour\tfive\n", "<w:p><w:r><w:t xml:space=\"preserve\">one </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>two</w:t></w:r><w:r><w:t> </w:t></w:r><w:r><w:rPr><w:i w:val=\"1\"/><w:b w:val=\"0\"/></w:rPr>"
                + "<w:t>three</w:t></w:r><w:r><w:br/><w:t>four</w:t><w:tab/><w:t>five</w:t></w:r></w:p>");
        docx("<center>x\n===\ny\n", "<w:p><w:pPr><w:jc w:val=\"center\"/><w:rPr><w:b/></w:rPr></w:pPr><w:r><w:t>x</w:t></w:r></w:p><w:p><w:r><w:br w:type=\"page\"/><w:t>y</w:t></w:r></w:p>");
        // Deleted text, comments and the orders of fields aren't part of the text. What a field shows is.
        docx("kept new 7 end\n", "<w:p><w:r><w:t>kept </w:t></w:r><w:del><w:r><w:delText>old</w:delText><w:t>old</w:t></w:r></w:del><w:ins><w:r><w:t>new </w:t></w:r></w:ins><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText>PAGE</w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>7</w:t></w:r><w:r><w:fldChar w:fldCharType=\"end\"/></w:r><w:r><w:t> end</w:t></w:r></w:p>");
        docx("seen\n", "<w:p><w:r><w:rPr><w:vanish/></w:rPr><w:t>hidden</w:t></w:r><w:r><w:t>seen</w:t></w:r></w:p>");
        // The new way to write a shape counts, not the old one behind it.
        docx("in the box\nafter\n", "<w:p><w:r><mc:AlternateContent><mc:Choice><w:drawing><wps:txbx><w:txbxContent>" + p("in the box") + "</w:txbxContent></wps:txbx></w:drawing></mc:Choice><mc:Fallback><w:pict><w:txbxContent>" + p("in the box")
                + "</w:txbxContent></w:pict></mc:Fallback></mc:AlternateContent></w:r><w:r><w:t>after</w:t></w:r></w:p>");
    }

    @Test
    public void wordTables() throws IOException {
        String cell = "<w:tc><w:tcPr>%s</w:tcPr>" + p("%s") + "</w:tc>";
        docx("table 3\n| 0w2: a | 2h2: b \n| 0: c | 1: d \n", "<w:tbl><w:tr>" + String.format(cell, "<w:gridSpan w:val=\"2\"/>", "a") + String.format(cell, "<w:vMerge w:val=\"restart\"/>", "b") + "</w:tr><w:tr>"
                + String.format(cell, "", "c") + String.format(cell, "", "d") + String.format(cell, "<w:vMerge/>", "") + "</w:tr></w:tbl>");
        String two = String.format(cell, "", "in") + String.format(cell, "", "side");
        docx("table 2 heads 1\n| 0: x | 1: y \n| 0: table 2 / | 0: in | 1: side | 1: z \nend\n", "<w:tbl><w:tr><w:trPr><w:tblHeader/></w:trPr>" + String.format(cell, "", "x") + String.format(cell, "", "y")
                + "</w:tr><w:tr><w:tc><w:tbl><w:tr>" + two + "</w:tr></w:tbl><w:p/></w:tc>" + String.format(cell, "", "z") + "</w:tr></w:tbl>" + p("end"));
        docx("in a frame\nend\n", "<w:tbl><w:tr>" + String.format(cell, "", "in a frame") + "</w:tr></w:tbl>" + p("end"));
    }

    @Test
    public void wordStylesListsNotesAndPictures() throws IOException {
        String styles = "<w:styles><w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"N\"><w:name w:val=\"Normal\"/></w:style><w:style w:type=\"paragraph\" w:styleId=\"H\"><w:name w:val=\"heading 2\"/><w:basedOn w:val=\"N\"/></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Mine\"><w:basedOn w:val=\"H\"/><w:rPr><w:i/></w:rPr></w:style><w:style w:type=\"character\" w:styleId=\"Loud\"><w:rPr><w:b/><w:color w:val=\"FF0000\"/></w:rPr></w:style></w:styles>";
        String numbers = "<w:numbering><w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.\"/></w:lvl><w:lvl w:ilvl=\"1\"><w:numFmt w:val=\"lowerLetter\"/><w:lvlText w:val=\"%1.%2)\"/></w:lvl></w:abstractNum>"
                + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num><w:num w:numId=\"2\"><w:abstractNumId w:val=\"0\"/><w:lvlOverride w:ilvl=\"0\"><w:startOverride w:val=\"1\"/></w:lvlOverride></w:num></w:numbering>";
        String item = "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"%d\"/><w:numId w:val=\"%d\"/></w:numPr></w:pPr><w:r><w:t>%s</w:t></w:r></w:p>";
        String body = "<w:p><w:pPr><w:pStyle w:val=\"Mine\"/></w:pPr><w:bookmarkStart w:name=\"top\"/><w:r><w:t>Head</w:t></w:r></w:p>" + String.format(item, 0, 1, "a") + String.format(item, 1, 1, "b") + String.format(item, 1, 1, "c") + String.format(item, 0, 1, "d") + String.format(item, 0, 2, "again")
                + "<w:p><w:hyperlink r:id=\"l\"><w:r><w:rPr><w:rStyle w:val=\"Loud\"/></w:rPr><w:t>out</w:t></w:r></w:hyperlink><w:r><w:t> </w:t></w:r><w:hyperlink w:anchor=\"top\"><w:r><w:t>up</w:t></w:r></w:hyperlink><w:r><w:footnoteReference w:id=\"2\"/></w:r></w:p>"
                + "<w:p><w:r><w:drawing><wp:extent cx=\"952500\" cy=\"476250\"/><wp:docPr descr=\"A hill\"/><a:blip r:embed=\"i\"/></w:drawing></w:r></w:p><w:p><w:r><w:drawing><a:blip r:embed=\"old\"/></w:drawing></w:r></w:p>";
        byte[] b = Pack.docx(body).add("word/styles.xml", styles).add("word/numbering.xml", numbers).add("word/media/a.png", PICTURE).add("word/footnotes.xml", "<w:footnotes><w:footnote w:id=\"2\">" + p(" The note.") + "</w:footnote></w:footnotes>")
                .add("word/_rels/document.xml.rels", Pack.links("l", "hyperlink", "https://example.org/", "i", "image", "media/a.png", "old", "image", "media/b.wmf")).add("docProps/core.xml", "<c><dc:title>T</dc:title><dc:creator>A. Writer</dc:creator></c>").done();
        try (Documents d = Pack.open("a.docx", b)) {
            Check.same("## {i:Head}\n1. a\n  1.a) b\n  1.b) c\n2. d\n1. again\n{bff0000(https://example.org/):out} {(#top):up}{U(#note-1):1}\n!word/media/a.png 100x50 A hill\n---\n1. The note.\n", Shown.of(d.doc));
            Check.same("T", d.doc.title);
            Check.same("A. Writer", d.doc.author);
            Check.same(0, d.doc.anchors.get("#top"));
            Check.same(1, d.doc.chapters.size());
            Check.that(Arrays.equals(PICTURE, d.doc.pictures.get("word/media/a.png")), "the picture comes out");
            Check.same(1, d.doc.missing.size());
        }
    }

    @Test
    public void openDocument() throws IOException {
        String styles = "<style:style style:name=\"B\" style:family=\"text\"><style:text-properties fo:font-weight=\"bold\"/></style:style><style:style style:name=\"C\" style:family=\"paragraph\"><style:paragraph-properties fo:text-align=\"center\"/></style:style>"
                + "<text:list-style style:name=\"L\"><text:list-level-style-number text:level=\"1\" style:num-format=\"1\" style:num-suffix=\".\"/><text:list-level-style-number text:level=\"2\" style:num-format=\"a\" style:num-suffix=\")\" text:display-levels=\"2\"/></text:list-style>";
        String body = "<text:h text:outline-level=\"2\">Head</text:h><text:p text:style-name=\"C\">a  <text:span text:style-name=\"B\">b</text:span><text:s text:c=\"3\"/>c<text:tab/>d<text:line-break/> e</text:p>"
                + "<text:list text:style-name=\"L\"><text:list-item><text:p>one</text:p><text:list><text:list-item><text:p>in</text:p></text:list-item></text:list></text:list-item><text:list-item><text:p>two</text:p><text:p>more</text:p></text:list-item></text:list>"
                + "<table:table><table:table-header-rows><table:table-row><table:table-cell table:number-columns-spanned=\"2\"><text:p>H</text:p></table:table-cell><table:covered-table-cell/></table:table-row></table:table-header-rows>"
                + "<table:table-row><table:table-cell><text:p>x</text:p></table:table-cell><table:table-cell><text:p>y</text:p></table:table-cell></table:table-row></table:table>"
                + "<text:p>note<text:note><text:note-citation>1</text:note-citation><text:note-body><text:p>below</text:p></text:note-body></text:note> goes on</text:p><text:p><draw:frame svg:width=\"2.54cm\" svg:height=\"1in\"><draw:image xlink:href=\"Pictures/a.png\"/></draw:frame></text:p>";
        try (Documents d = Pack.open("a.odt", Pack.odt(styles, body).add("Pictures/a.png", PICTURE).add("meta.xml", "<m><dc:title>T</dc:title></m>").done())) {
            Check.same("## Head\n<center>a {b:b}   c\td\\n e\n1. one\n  1.a) in\n2. two\nmore\ntable 2 heads 1\n| 0w2: H \n| 0: x | 1: y \nnote{U(#note-1):1} goes on\n!Pictures/a.png 96x96\n---\n1. below\n", Shown.of(d.doc));
            Check.same("T", d.doc.title);
            Check.that(Arrays.equals(PICTURE, d.doc.pictures.get("Pictures/a.png")), "the picture comes out");
        }
        byte[] locked = Pack.odt("", "").add("META-INF/manifest.xml", "<m><manifest:encryption-data/></m>").done();
        Check.fails(SourceException.Kind.LOCKED, () -> Pack.open("a.odt", locked));
    }

    private static String rtf(String in) throws IOException {
        return Pack.shown("a.rtf", ("{\\rtf1\\ansi\\ansicpg1252{\\fonttbl{\\f0 Arial;}{\\f1\\fcharset204 Arial;}{\\f2 Courier New;}}{\\colortbl;\\red200\\green0\\blue0;}{\\stylesheet{\\s3 heading 3;}}" + in + "}").getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    public void rich() throws IOException {
        Check.same("a {b:b} c\n\u00E4 \u20AC \u4E2D!\n", rtf("a {\\b b} c\\par \\'e4 \\'80 \\u20013?!\\par"));
        Check.same("\u0434\u0430\n", rtf("\\f1\\'e4\\'e0"));
        Check.same("### T\ntext {c:code} {c80000:red}\n", rtf("\\pard\\s3 T\\par\\pard text {\\f2 code} {\\cf1 red}\\par"));
        Check.same("{(https://example.org/):link} on\n", rtf("{\\field{\\*\\fldinst HYPERLINK \"https://example.org/\"}{\\fldrslt link}} on"));
        Check.same("{:run}\n".replace("{:", "").replace("}", ""), rtf("{\\field{\\*\\fldinst HYPERLINK \"file:///c:/x.exe\"}{\\fldrslt run}}"));
        Check.same("table 2\n| 0: a | 1: b \n| 0: c | 1: d \nend\n", rtf("\\trowd\\pard\\intbl a\\cell b\\cell\\row\\trowd\\pard\\intbl c\\cell d\\cell\\row\\pard end\\par"));
        Check.same("1. one\n2. two\n", rtf("\\pard\\li720{\\listtext 1.\\tab}one\\par{\\listtext 2.\\tab}two\\par"));
        Check.same("x [ note ] y\n".replace("[ note ]", "[note]"), rtf("x{\\footnote note} y"));
        String hex = "89504e470102";
        Check.same("!inside-0 20x10\n", rtf("{\\pict\\pngblip\\picwgoal300\\pichgoal150 " + hex + "}"));
        Check.same("seen\n", rtf("{\\*\\unknown nothing}{\\info{\\title T}}{\\v hidden}seen"));
    }

    @Test
    public void books() throws IOException {
        String nav = "<html><body><nav epub:type=\"toc\"><ol><li><a href=\"a.xhtml\">One</a><ol><li><a href=\"a.xhtml#x\">Deep</a></li></ol></li><li><a href=\"b%20c.xhtml\">Two</a></li></ol></nav></body></html>";
        Pack k = Pack.epub("a.xhtml b%20c.xhtml", "a.xhtml", "b%20c.xhtml", "c.png", "toc.ncx").add("in/a.xhtml", "<html><head><title>x</title><link rel=\"stylesheet\" href=\"s.css\"/></head><body><h1>One</h1><p class=\"it\">t <a href=\"b%20c.xhtml#y\">go</a></p><h2 id=\"x\">Deep</h2><script>alert(1)</script></body></html>")
                .add("in/b c.xhtml", "<html><body><h1 id=\"y\">Two</h1><p><img src=\"c.png\"/><img src=\"https://example.org/x.png\"/></p></body></html>").add("in/c.png", PICTURE).add("in/s.css", ".it { font-style: italic }")
                .add("in/toc.ncx", "<ncx><navMap><navPoint><navLabel><text>Old one</text></navLabel><content src=\"a.xhtml\"/><navPoint><navLabel><text>Old deep</text></navLabel><content src=\"a.xhtml#x\"/></navPoint></navPoint></navMap></ncx>");
        try (Documents d = Pack.open("a.epub", k.done())) {
            Check.same("# One\n{i:t }{i(#1#y):go}\n## Deep\n===\n# Two\n!in/c.png\n", Shown.of(d.doc));
            Check.same("The Book", d.doc.title);
            Check.same("A. Writer", d.doc.author);
            StringBuilder c = new StringBuilder();
            for (Doc.Chapter x : d.doc.chapters) c.append(x.depth).append(x.title).append(x.block).append(' ');
            Check.same("0Old one0 1Old deep2 ", c.toString());
            Check.same(4, d.doc.anchors.get("#1#y"));
            Check.same(1, d.doc.missing.size());
        }
        Check.fails(SourceException.Kind.LOCKED, () -> Pack.open("a.epub", Pack.epub("a.xhtml", "a.xhtml").add("in/a.xhtml", "x").add("META-INF/encryption.xml",
                "<encryption><EncryptedData><EncryptionMethod Algorithm=\"http://www.w3.org/2001/04/xmlenc#aes128-cbc\"/><CipherData><CipherReference URI=\"in/a.xhtml\"/></CipherData></EncryptedData></encryption>").done()));
        // Fonts that are only hidden don't matter.
        Pack.open("a.epub", Pack.epub("a.xhtml", "a.xhtml").add("in/a.xhtml", "x").add("META-INF/encryption.xml",
                "<encryption><EncryptedData><EncryptionMethod Algorithm=\"http://www.idpf.org/2008/embedding\"/><CipherData><CipherReference URI=\"in/a.otf\"/></CipherData></EncryptedData></encryption>").done()).close();
        try (Documents d = Pack.open("a.epub", new Pack().add("META-INF/container.xml", "<rootfile full-path=\"b.opf\"/>").add("b.opf", "<package><manifest><item id=\"n\" href=\"n.xhtml\" properties=\"nav\"/><item id=\"a\" href=\"a.xhtml\"/><item id=\"b\" href=\"b%20c.xhtml\"/></manifest><spine page-progression-direction=\"rtl\"><itemref idref=\"a\"/><itemref idref=\"b\"/></spine></package>")
                .add("n.xhtml", nav).add("a.xhtml", "<p>a</p><p id=x>b</p>").add("b c.xhtml", "<p>c</p>").done())) {
            StringBuilder c = new StringBuilder();
            for (Doc.Chapter x : d.doc.chapters) c.append(x.depth).append(x.title).append(x.block).append(' ');
            Check.same("0One0 1Deep1 0Two3 ", c.toString());
            Check.that(d.doc.rightToLeft, "reads from the right");
        }
    }

    @Test
    public void fictionBook() throws IOException {
        String s = "<?xml version=\"1.0\" encoding=\"windows-1251\"?><FictionBook><description><title-info><author><first-name>A.</first-name><last-name>Writer</last-name></author><book-title>\u041A\u043D\u0438\u0433\u0430</book-title><coverpage><image l:href=\"#c\"/></coverpage></title-info></description>"
                + "<body><section><title><p>One</p><p>more</p></title><epigraph><p>said</p></epigraph><p>a <strong>b</strong> <a l:href=\"#n1\" type=\"note\">[1]</a></p><poem><stanza><v>x</v><v>y</v></stanza></poem></section></body>"
                + "<body name=\"notes\"><section id=\"n1\"><title><p>1</p></title><p>note</p></section></body><binary id=\"c\" content-type=\"image/png\">" + Base64.getEncoder().encodeToString(PICTURE) + "</binary></FictionBook>";
        byte[] b = s.getBytes(Charset.forName("windows-1251"));
        for (byte[] x : new byte[][]{b, new Pack().add("x.fb2", b).done()}) {
            try (Documents d = Pack.open(x == b ? "a.fb2" : "a.fb2.zip", x)) {
                Check.same("!c\n===\n<center>## One\n<center>## more\n> said\na {b:b} {U(#n1):[1]}\n  x\n  y\n  \u00A0\n===\n<center>## 1\nnote\n", Shown.of(d.doc));
                Check.same("\u041A\u043D\u0438\u0433\u0430", d.doc.title);
                Check.same("A. Writer", d.doc.author);
                Check.same("One more", d.doc.chapters.get(0).title);
                Check.same(2, d.doc.chapters.get(0).block);
                Check.that(Arrays.equals(PICTURE, d.doc.pictures.get("c")), "the cover comes out");
            }
        }
    }

    @Test
    public void slides() throws IOException {
        String shape = "<p:sp><p:nvSpPr><p:nvPr><p:ph type=\"%s\"/></p:nvPr></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"%d\" y=\"%d\"/></a:xfrm></p:spPr><p:txBody>%s</p:txBody></p:sp>";
        String text = "<a:p><a:pPr lvl=\"%d\">%s</a:pPr><a:r><a:rPr b=\"1\"/><a:t>%s</a:t></a:r></a:p>";
        String slide = "<p:sld><p:cSld><p:spTree>" + String.format(shape, "", 0, 5_000_000, String.format(text, 0, "<a:buChar char=\"\u2022\"/>", "low") + String.format(text, 1, "<a:buAutoNum type=\"alphaLcParenR\"/>", "deep")) + String.format(shape, "", 0, 2_000_000, String.format(text, 0, "", "high"))
                + String.format(shape, "title", 0, 9_000_000, String.format(text, 0, "", "Title")) + String.format(shape, "sldNum", 0, 0, String.format(text, 0, "", "1")) + "</p:spTree></p:cSld></p:sld>";
        byte[] b = new Pack().add("[Content_Types].xml", "<Types/>").add("_rels/.rels", Pack.links("r", "officeDocument", "ppt/presentation.xml")).add("ppt/presentation.xml", "<p:presentation><p:sldIdLst><p:sldId r:id=\"a\"/></p:sldIdLst></p:presentation>")
                .add("ppt/_rels/presentation.xml.rels", Pack.links("a", "slide", "slides/slide7.xml")).add("ppt/slides/slide7.xml", slide).add("ppt/slides/_rels/slide7.xml.rels", Pack.links("n", "notesSlide", "../notesSlides/n.xml"))
                .add("ppt/notesSlides/n.xml", "<p:notes>" + String.format(shape, "body", 0, 0, String.format(text, 0, "", "say this")) + "</p:notes>").done();
        try (Documents d = Pack.open("a.pptx", b)) {
            Check.same("# Title\n{b:high}\n\u2022 {b:low}\n  a) {b:deep}\n---\n> {b:say this}\n", Shown.of(d.doc));
            Check.same("1. Title", d.doc.chapters.get(0).title);
        }
    }

    @Test
    public void webPages() throws IOException {
        MemorySource m = new MemorySource("m");
        m.put("/d/a.html", "<meta charset=windows-1252><title>T</title><link rel=stylesheet href=s.css><p class=c>\u00E4 <a href=b.html#x>b</a> <a href='#y'>y</a> <a href='javascript:x()'>j</a> <img src='../p/c%20d.png?1'> <img src=\"data:image/png;base64,iVBORw==\"><script>document.write('no')</script>".getBytes(Charset.forName("windows-1252")));
        m.put("/d/s.css", ".c { text-align: center }".getBytes(StandardCharsets.UTF_8));
        m.put("/p/c d.png", PICTURE);
        try (Documents d = Documents.open(m, "/d/a.html", null, Locale.US, Stop.NEVER)) {
            Check.same("<center>\u00E4 {(file:/d/b.html):b} {(#y):y} j {!(/p/c d.png):} {!(written-0):}\n", Shown.of(d.doc));
            Check.that(Arrays.equals(PICTURE, d.doc.pictures.get("/p/c d.png")), "the picture next to the page");
            Check.same(4, d.doc.pictures.get("written-0").length);
            Check.same("T", d.doc.title);
        }
        m.put("/a.md", "# T\n![x](p/c%20d.png) ![](../../etc/x.png) ![](https://example.org/a.png)".getBytes(StandardCharsets.UTF_8));
        try (Documents d = Documents.open(m, "/a.md", null, Locale.US, Stop.NEVER)) {
            Check.same("# T\n!/p/c d.png x\n", Shown.of(d.doc));
        }
        String mht = "From: <Saved by Blink>\r\nSnapshot-Content-Location: https://example.org/a/b.html\r\nSubject: =?utf-8?Q?=C3=A4_page?=\r\nMIME-Version: 1.0\r\nContent-Type: multipart/related;\r\n\ttype=\"text/html\";\r\n\tboundary=\"----B--1----\"\r\n\r\n\r\n------B--1----\r\n"
                + "Content-Type: text/html\r\nContent-Transfer-Encoding: quoted-printable\r\nContent-Location: https://example.org/a/b.html\r\n\r\n<link rel=3D\"stylesheet\" href=3D\"cid:css-1@x\"><p class=3Dc>=C3=\r\n=A4 <img src=3D\"../i.png\"> <a href=3D\"https://example.org/a/b.html#z\">z</a> <img src=3D\"n.png\" alt=3D\"gone\">\r\n------B--1----\r\n"
                + "Content-Type: text/css\r\nContent-ID: <css-1@x>\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n.c { text-align: center }\r\n------B--1----\r\nContent-Type: image/png\r\nContent-Transfer-Encoding: base64\r\nContent-Location: https://example.org/i.png\r\n\r\niVBO\r\nRw==\r\n------B--1------\r\n";
        try (Documents d = Pack.open("a.mhtml", mht)) {
            Check.same("<center>\u00E4 {!(https://example.org/i.png):} {(#z):z} [gone]\n", Shown.of(d.doc));
            Check.same("\u00E4 page", d.doc.title);
            Check.same(4, d.doc.pictures.get("https://example.org/i.png").length);
        }
    }

    @Test
    public void whatCannotBeRead() {
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> Pack.open("a.zip", new Pack().add("x", "y").done()));
        byte[] old = new byte[4096];
        byte[] mark = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};
        System.arraycopy(mark, 0, old, 0, 4);
        old[30] = 9;
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> Pack.open("a.doc", old));
        byte[] locked = old.clone();
        byte[] name = "EncryptedPackage".getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(name, 0, locked, 640, name.length);
        Check.fails(SourceException.Kind.LOCKED, () -> Pack.open("a.docx", locked));
    }

    @Test
    public void xmlThatGrows() throws IOException {
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY a \"aaaaaaaaaa\">");
        for (char c = 'b'; c < 'k'; c++) b.append("<!ENTITY ").append(c).append(" \"").append(("&" + (char) (c - 1) + ";").repeat(10)).append("\">");
        b.append("<!ENTITY file SYSTEM \"file:///etc/passwd\">]><w:document><w:body><w:p><w:r><w:t>&j;&file;</w:t></w:r></w:p></w:body></w:document>");
        Check.same("&j;&file;\n", Pack.shown("a.docx", new Pack().add("word/document.xml", b.toString()).done()));
    }

    /** A few kilobytes that unpack to gigabytes. */
    @Test
    public void zipBomb() throws IOException {
        byte[] b = new Pack().fill("word/document.xml", 401).done();
        Check.that(b.length < 1 << 20, "it is small");
        Check.fails(SourceException.Kind.TOO_BIG, () -> Pack.open("a.docx", b));
        // The list of files says that the part has 10 bytes.
        byte[] lies = new Pack().fill("a", 3).done();
        int list = lies.length - 22 - 46 - 1;
        Check.same(0x02014B50, ByteBuffer.wrap(lies).order(ByteOrder.LITTLE_ENDIAN).getInt(list));
        ByteBuffer.wrap(lies).order(ByteOrder.LITTLE_ENDIAN).putInt(list + 24, 10);
        MemorySource m = new MemorySource("m");
        m.put("/a", lies);
        try (Zip z = new Zip(m.open("/a", Stop.NEVER), Stop.NEVER)) {
            Check.same(10L, z.get("a").size);
            Check.fails(SourceException.Kind.TOO_BIG, () -> z.bytes(z.get("a"), 1 << 20, Stop.NEVER));
            Check.same(3 << 20, z.bytes(z.get("a"), 4 << 20, Stop.NEVER).length);
        }
    }

    @Test
    public void stops() throws IOException {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 200_000; i++) s.append(p("x"));
        MemorySource m = new MemorySource("m");
        m.put("/a.docx", Pack.docx(s.toString()).done());
        StopSwitch stop = new StopSwitch();
        stop.stop();
        Check.fails(StoppedException.class, () -> Documents.open(m, "/a.docx", null, Locale.US, stop));
    }

    /** Files with single bytes changed or cut off give an error that can be shown, or a text, but nothing else. */
    @Test(seconds = 300)
    public void damagedFiles() throws IOException {
        Random r = new Random(5);
        String rtf = "{\\rtf1{\\fonttbl{\\f0 A;}}\\pard a{\\b b}\\par{\\field{\\*\\fldinst HYPERLINK \"https://x/\"}{\\fldrslt y}}\\trowd\\intbl a\\cell\\row{\\pict\\pngblip 8950}\\u20013?\\'e4{\\footnote n}}";
        byte[][] good = {
                Pack.docx("<w:tbl><w:tr><w:tc>" + p("a") + "</w:tc></w:tr></w:tbl>" + p("b") + "<w:p><w:r><w:fldChar w:fldCharType=\"begin\"/><w:drawing><w:txbxContent>" + p("c") + "</w:txbxContent></w:drawing></w:r></w:p>").done(),
                Pack.odt("", "<text:list><text:list-item><text:p>a</text:p></text:list-item></text:list><table:table><table:table-row><table:table-cell><text:p>b</text:p></table:table-cell></table:table-row></table:table><text:p>c<text:note><text:note-body><text:p>d</text:p></text:note-body></text:note></text:p>").done(),
                Pack.epub("a.html", "a.html").add("in/a.html", "<table><tr><td>a<ul><li>b</table><p>c<img src=a.png>").done(),
                Pack.xlsx("<sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" s=\"0\"><v>1.5</v></c></row></sheetData><mergeCells><mergeCell ref=\"A1:B2\"/></mergeCells>", "<cellXfs><xf numFmtId=\"2\"/></cellXfs>", "<si><t>a</t></si>").done(),
                rtf.getBytes(StandardCharsets.US_ASCII),
                "<FictionBook><body><section><title><p>a</p></title><table><tr><td>b</td></tr></table><p>c <strong>d</strong></p></section></body><binary id=\"x\">AAAA</binary></FictionBook>".getBytes(StandardCharsets.US_ASCII),
                "MIME-Version: 1.0\nContent-Type: multipart/related; boundary=\"b\"\n\n--b\nContent-Type: text/html\nContent-Transfer-Encoding: quoted-printable\n\n<p>a=20b</p>\n--b--\n".getBytes(StandardCharsets.US_ASCII),
                "a,b\n\"c\nd\",e\n\"f".getBytes(StandardCharsets.US_ASCII),
        };
        String[] names = {"a.docx", "a.odt", "a.epub", "a.xlsx", "a.rtf", "a.fb2", "a.mht", "a.csv"};
        for (int g = 0; g < good.length; g++) {
            for (int i = 0; i < 1500; i++) {
                byte[] b = good[g].clone();
                for (int k = r.nextInt(4); k >= 0; k--) b[r.nextInt(b.length)] = (byte) r.nextInt(256);
                if (r.nextInt(3) == 0) b = Arrays.copyOf(b, r.nextInt(b.length));
                byte[] x = b;
                try (Documents d = Pack.open(names[g], x)) {
                    if (d.doc != null) Shown.of(d.doc);
                    else for (Sheet s : d.sheets.all) for (int row = 0; row < Math.min(50, s.rows()); row++) for (int c = 0; c < Math.min(50, s.columns()); c++) s.text(row, c);
                } catch (IOException e) {
                    Check.that(e.getMessage() != null, "a sentence for the user");
                }
            }
        }
    }
}
