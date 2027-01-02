package dev.thorfiles.view;

import dev.thorfiles.edit.MemorySource;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Makes documents out of their parts, and opens them. */
final class Pack {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ZipOutputStream zip = new ZipOutputStream(out);

    Pack add(String name, String text) throws IOException {
        return add(name, text.getBytes(StandardCharsets.UTF_8));
    }

    Pack add(String name, byte[] b) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(b);
        zip.closeEntry();
        return this;
    }

    /** A part with many megabytes of spaces. */
    Pack fill(String name, int megabytes) throws IOException {
        byte[] b = new byte[1 << 20];
        Arrays.fill(b, (byte) ' ');
        zip.putNextEntry(new ZipEntry(name));
        for (int i = 0; i < megabytes; i++) zip.write(b);
        zip.closeEntry();
        return this;
    }

    byte[] done() throws IOException {
        zip.close();
        return out.toByteArray();
    }

    static Documents open(String name, byte[] b) throws IOException {
        MemorySource s = new MemorySource("m");
        s.put("/" + name, b);
        return Documents.open(s, "/" + name, null, Locale.US, Stop.NEVER);
    }

    static Documents open(String name, String text) throws IOException {
        return open(name, text.getBytes(StandardCharsets.UTF_8));
    }

    static String shown(String name, byte[] b) throws IOException {
        try (Documents d = open(name, b)) {
            return Shown.of(d.doc);
        }
    }

    // ---------- small documents of each kind ----------

    static final String RELS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";

    static String links(String... idTypeTo) {
        StringBuilder b = new StringBuilder("<Relationships>");
        for (int i = 0; i < idTypeTo.length; i += 3) {
            b.append("<Relationship Id=\"").append(idTypeTo[i]).append("\" Type=\"").append(RELS).append(idTypeTo[i + 1]).append("\" Target=\"").append(idTypeTo[i + 2]).append('"');
            b.append(idTypeTo[i + 2].startsWith("http") ? " TargetMode=\"External\"/>" : "/>");
        }
        return b.append("</Relationships>").toString();
    }

    static Pack docx(String body) throws IOException {
        return new Pack().add("[Content_Types].xml", "<Types/>").add("_rels/.rels", links("r1", "officeDocument", "word/document.xml"))
                .add("word/document.xml", "<?xml version=\"1.0\"?><w:document xmlns:w=\"w\" xmlns:r=\"r\"><w:body>" + body + "</w:body></w:document>");
    }

    static Pack odt(String styles, String body) throws IOException {
        return new Pack().add("mimetype", "application/vnd.oasis.opendocument.text")
                .add("content.xml", "<office:document-content><office:automatic-styles>" + styles + "</office:automatic-styles><office:body><office:text>" + body + "</office:text></office:body></office:document-content>");
    }

    static Pack epub(String spine, String... files) throws IOException {
        StringBuilder items = new StringBuilder(), order = new StringBuilder();
        for (String f : files) items.append("<item id=\"").append(f).append("\" href=\"").append(f).append("\" media-type=\"").append(f.endsWith("html") ? "application/xhtml+xml" : f.endsWith("ncx") ? "application/x-dtbncx+xml" : "image/png").append("\"/>");
        for (String f : spine.split(" ")) order.append("<itemref idref=\"").append(f).append("\"/>");
        return new Pack().add("mimetype", "application/epub+zip").add("META-INF/container.xml", "<container><rootfiles><rootfile full-path=\"in/book.opf\"/></rootfiles></container>")
                .add("in/book.opf", "<package><metadata><dc:title>The Book</dc:title><dc:creator>A. Writer</dc:creator></metadata><manifest>" + items + "</manifest><spine toc=\"toc.ncx\">" + order + "</spine></package>");
    }

    static Pack xlsx(String sheet, String styles, String shared) throws IOException {
        return new Pack().add("[Content_Types].xml", "<Types/>").add("_rels/.rels", links("r1", "officeDocument", "xl/workbook.xml"))
                .add("xl/workbook.xml", "<workbook><sheets><sheet name=\"One\" sheetId=\"1\" r:id=\"s1\"/><sheet name=\"Hidden\" state=\"hidden\" r:id=\"s1\"/></sheets></workbook>")
                .add("xl/_rels/workbook.xml.rels", links("s1", "worksheet", "worksheets/sheet1.xml", "s2", "styles", "styles.xml", "s3", "sharedStrings", "/xl/sharedStrings.xml"))
                .add("xl/styles.xml", "<styleSheet>" + styles + "</styleSheet>").add("xl/sharedStrings.xml", "<sst>" + shared + "</sst>")
                .add("xl/worksheets/sheet1.xml", "<worksheet>" + sheet + "</worksheet>");
    }
}
