package dev.thorfiles.view;

import dev.thorfiles.edit.Languages;
import dev.thorfiles.fs.FilePath;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** What shows a file: first by its name, and by its first bytes when the name says nothing. */
public enum FileKind {
    IMAGE, DRAWING, VIDEO, AUDIO, PDF,
    /** Flowing text with headings, tables and pictures. */
    DOCUMENT,
    SHEET, TEXT,
    /** Nothing here shows it, so its bytes are shown. */
    OTHER;

    /** As many bytes of a file as {@link #of(byte[], int)} looks at. */
    public static final int HEAD = 4096;

    private static final Map<String, FileKind> ENDINGS = new HashMap<>();

    private static void put(FileKind k, String endings) {
        for (String e : endings.split(" ")) ENDINGS.put(e, k);
    }

    static {
        put(IMAGE, "jpg jpeg jpe jfif png apng gif webp bmp dib ico cur heic heif hif avif wbmp dng arw nef nrw cr2 orf rw2 pef srw");
        put(DRAWING, "svg svgz");
        put(VIDEO, "mp4 m4v mkv webm avi mov qt 3gp 3gpp 3g2 ts m2ts mts mpg mpeg m2v mpv vob flv f4v wmv asf ogv ogm divx rmvb");
        put(AUDIO, "mp3 m4a m4b m4r aac flac ogg oga opus wav wave amr awb mid midi rmi wma aif aiff aifc ape mka mp2 mpga wv weba 3ga imy ota rtttl rtx xmf mxmf");
        put(PDF, "pdf");
        put(DOCUMENT, "epub docx docm dotx odt ott fodt rtf fb2 fbz pptx ppsx odp html htm xhtml mht mhtml md markdown");
        put(SHEET, "csv tsv tab xlsx xlsm xltx ods fods");
    }

    /** What the name says; OTHER if it says nothing. */
    public static FileKind of(String name) {
        FileKind k = ENDINGS.get(FilePath.ending(name));
        if (k == null && name.toLowerCase(Locale.ROOT).endsWith(".fb2.zip")) k = DOCUMENT;
        if (k != null) return k;
        return Languages.knows(name) ? TEXT : OTHER;
    }

    /** What both say together. A name can mean two things, such as x.ts, and a file can have the wrong name. */
    public static FileKind of(String name, byte[] b, int n) {
        FileKind k = of(name), in = of(b, n);
        switch (k) {
            case OTHER:
                return in;
            case VIDEO: case AUDIO:
                return in == TEXT && n > 0 && !FilePath.ending(name).matches("imy|ota|rtttl|rtx") ? TEXT : in == IMAGE || in == PDF ? in : k;
            case IMAGE: case PDF:
                return in == OTHER || in == TEXT || in == DOCUMENT || in == SHEET ? k : in;
            default:
                return k;
        }
    }

    /** What the first bytes say. TEXT means that it can be text. */
    public static FileKind of(byte[] b, int n) {
        if (n == 0) return TEXT;
        if (starts(b, n, 0xFF, 0xD8, 0xFF) || starts(b, n, 0x89, 'P', 'N', 'G') || starts(b, n, 'G', 'I', 'F', '8')) return IMAGE;
        if (starts(b, n, 'B', 'M') && n > 18 && b[14] >= 12 && b[15] == 0 && b[16] == 0 && b[17] == 0) return IMAGE;
        if (starts(b, n, '%', 'P', 'D', 'F', '-')) return PDF;
        if (starts(b, n, 'R', 'I', 'F', 'F') && n >= 12) {
            String t = text(b, 8, 4);
            return t.equals("WEBP") ? IMAGE : t.equals("WAVE") ? AUDIO : t.equals("AVI ") ? VIDEO : OTHER;
        }
        if (n >= 12 && text(b, 4, 4).equals("ftyp")) {
            String t = text(b, 8, 4);
            if (t.startsWith("hei") || t.startsWith("hev") || t.equals("mif1") || t.equals("msf1") || t.startsWith("avi")) return IMAGE;
            return t.startsWith("M4A") || t.startsWith("M4B") ? AUDIO : VIDEO;
        }
        if (starts(b, n, 0x1A, 0x45, 0xDF, 0xA3)) return VIDEO;
        if (starts(b, n, 'O', 'g', 'g', 'S')) return contains(b, n, "theora") ? VIDEO : AUDIO;
        if (starts(b, n, 'I', 'D', '3') || starts(b, n, 'f', 'L', 'a', 'C') || starts(b, n, 'M', 'T', 'h', 'd') || starts(b, n, '#', '!', 'A', 'M', 'R')) return AUDIO;
        if (n > 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xE0) == 0xE0 && (b[1] & 0xFF) != 0xFE && (b[1] & 0x18) != 0x08 && (b[2] & 0xF0) != 0xF0 && (b[1] & 0x06) != 0) return AUDIO;
        if (starts(b, n, 'F', 'L', 'V', 1)) return VIDEO;
        if (n > 377 && b[0] == 0x47 && b[188] == 0x47 && b[376] == 0x47) return VIDEO;
        if (starts(b, n, '{', '\\', 'r', 't', 'f')) return DOCUMENT;
        if (starts(b, n, 'P', 'K', 3, 4)) {
            if (contains(b, n, "mimetypeapplication/epub+zip") || contains(b, n, "mimetypeapplication/vnd.oasis.opendocument.text") || contains(b, n, "word/")) return DOCUMENT;
            if (contains(b, n, "mimetypeapplication/vnd.oasis.opendocument.spreadsheet") || contains(b, n, "xl/")) return SHEET;
            return OTHER;
        }
        int from = starts(b, n, 0xEF, 0xBB, 0xBF) ? 3 : 0;
        boolean wide = starts(b, n, 0xFF, 0xFE) || starts(b, n, 0xFE, 0xFF);
        if (!wide) {
            String s = new String(b, from, n - from, StandardCharsets.ISO_8859_1).trim();
            if (s.startsWith("<svg") || (s.startsWith("<?xml") || s.startsWith("<!--")) && s.contains("<svg")) return DRAWING;
            if (s.startsWith("<?xml") && s.contains("<FictionBook")) return DOCUMENT;
            for (int i = from; i < n; i++) if (b[i] == 0) return OTHER;
        }
        return TEXT;
    }

    private static boolean starts(byte[] b, int n, int... with) {
        if (n < with.length) return false;
        for (int i = 0; i < with.length; i++) if ((b[i] & 0xFF) != with[i]) return false;
        return true;
    }

    private static String text(byte[] b, int at, int n) {
        return new String(b, at, n, StandardCharsets.ISO_8859_1);
    }

    private static boolean contains(byte[] b, int n, String what) {
        return text(b, 0, n).contains(what);
    }
}
