package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.nio.charset.StandardCharsets;

public final class FileKindTest {
    @Test
    public void names() {
        Object[][] want = {{"a.JPG", FileKind.IMAGE}, {"a.svg", FileKind.DRAWING}, {"a.mkv", FileKind.VIDEO}, {"a.opus", FileKind.AUDIO}, {"a.pdf", FileKind.PDF}, {"a.docx", FileKind.DOCUMENT}, {"a.fb2.zip", FileKind.DOCUMENT},
                {"a.csv", FileKind.SHEET}, {"a.java", FileKind.TEXT}, {"Makefile", FileKind.TEXT}, {"a.bin", FileKind.OTHER}, {"noending", FileKind.OTHER}, {".jpg", FileKind.OTHER}};
        for (Object[] w : want) Check.same(w[1], FileKind.of((String) w[0]), (String) w[0]);
    }

    private static FileKind head(String s) {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        return FileKind.of(b, b.length);
    }

    @Test
    public void firstBytes() {
        Check.same(FileKind.IMAGE, head("\u0089PNG\r\n"));
        Check.same(FileKind.IMAGE, head("RIFF1234WEBPVP8 "));
        Check.same(FileKind.VIDEO, head("RIFF1234AVI LIST"));
        Check.same(FileKind.IMAGE, head("\0\0\0\30ftypheic"));
        Check.same(FileKind.VIDEO, head("\0\0\0\30ftypisom"));
        Check.same(FileKind.AUDIO, head("\0\0\0\30ftypM4A "));
        Check.same(FileKind.AUDIO, head("\u00FF\u00FB\u0090\0"));
        Check.same(FileKind.AUDIO, head("ID3\4"));
        Check.same(FileKind.PDF, head("%PDF-1.7"));
        Check.same(FileKind.DOCUMENT, head("{\\rtf1"));
        Check.same(FileKind.DRAWING, head("<?xml version='1.0'?>\n<svg xmlns='x'>"));
        Check.same(FileKind.TEXT, head("hello"));
        Check.same(FileKind.TEXT, head("\u00FF\u00FEa\0b\0"));
        Check.same(FileKind.TEXT, head(""));
        Check.same(FileKind.OTHER, head("ab\0cd"));
        Check.same(FileKind.OTHER, head("PK\3\4xxxx"));
    }
}
