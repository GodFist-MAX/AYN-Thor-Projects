package dev.thorfiles.view;

import dev.thorfiles.edit.Bytes;
import dev.thorfiles.edit.Encoding;
import dev.thorfiles.edit.Load;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A document or a sheet that is open. Reading it and its pictures belongs to one thread. */
public final class Documents implements Closeable {
    private static final int MOST_PAGE = 64 << 20, MOST_TEXT = 100 << 20, MOST_RTF = 200 << 20;
    private static final Pattern CHARSET = Pattern.compile("(?i)charset\\s*=\\s*[\"']?\\s*([\\w.:-]+)");

    /** One of the two is there, the other is null. */
    public final Doc doc;
    public final Sheets sheets;
    private final Closeable behind;

    private Documents(Doc doc, Sheets sheets, Closeable behind) {
        this.doc = doc;
        this.sheets = sheets;
        this.behind = behind;
    }

    @Override
    public void close() throws IOException {
        if (behind != null) behind.close();
    }

    /** Reads a file. What kind it is, is taken from its first bytes, and only then from its name. */
    public static Documents open(FileSource source, String path, Encoding.Guess guess, Locale locale, Stop stop) throws IOException {
        SeekableByteChannel in = source.open(path, stop);
        boolean keep = false;
        try {
            byte[] head = new byte[FileKind.HEAD];
            int n = fill(in, head, stop);
            String ending = FilePath.ending(FilePath.name(path));
            if (n > 3 && head[0] == 'P' && head[1] == 'K') {
                in.position(0);
                Zip zip = new Zip(in, stop);
                Documents d = zipped(zip, ending, locale, stop);
                keep = d.behind != null;
                return d;
            }
            if (n > 8 && (head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF && (head[2] & 0xFF) == 0x11 && (head[3] & 0xFF) == 0xE0) throw old(in, head);
            Doc doc = new Doc();
            if (n > 4 && head[0] == '{' && head[1] == '\\' && head[2] == 'r') {
                Rtf.read(all(in, MOST_RTF, stop), doc, stop);
                return new Documents(doc, null, null);
            }
            String start = new String(head, 0, n, StandardCharsets.ISO_8859_1);
            if (Mht.is(head, n) || ending.equals("mht") || ending.equals("mhtml")) {
                Mht.read(all(in, MOST_RTF, stop), doc, stop);
                return new Documents(doc, null, null);
            }
            if (ending.equals("fb2") || start.contains("<FictionBook")) {
                Fb2.read(Parts.reader(all(in, MOST_RTF, stop)), doc, stop);
                return new Documents(doc, null, null);
            }
            if (start.contains("office:document") || ending.equals("fodt") || ending.equals("fods") || ending.equals("fodp")) {
                Reader r = Parts.reader(all(in, MOST_RTF, stop));
                if (ending.equals("fods") || start.contains("opendocument.spreadsheet")) {
                    Sheets s = new Sheets();
                    Ods.read(new Tags(r, false), s, stop);
                    return new Documents(null, s, null);
                }
                Odt.flat(r, doc, stop);
                return new Documents(doc, null, null);
            }
            if (ending.equals("csv") || ending.equals("tsv") || ending.equals("tab")) {
                Load.Result t = Load.load(new Bytes.InMemory(all(in, MOST_TEXT, stop)), guess, null, stop);
                if (t == null) throw Zip.damaged();
                Sheets s = new Sheets();
                s.all.add(new Csv(t.text, ending.equals("csv") ? 0 : '\t', stop));
                return new Documents(null, s, null);
            }
            page(source, path, text(all(in, MOST_PAGE, stop), guess), ending.startsWith("m") || ending.equals("txt"), doc, stop);
            return new Documents(doc, null, null);
        } finally {
            if (!keep) in.close();
        }
    }

    /** A page from a text that is open in the editor, as it will look. */
    public static Documents markdown(FileSource source, String path, String text, Stop stop) throws IOException {
        Doc doc = new Doc();
        page(source, path, text, true, doc, stop);
        return new Documents(doc, null, null);
    }

    private static Documents zipped(Zip zip, String ending, Locale locale, Stop stop) throws IOException {
        String type = "";
        Zip.Entry e = zip.get("mimetype");
        if (e != null && e.size < 200) type = new String(zip.bytes(e, 200, stop), StandardCharsets.US_ASCII).trim();
        Doc doc = new Doc();
        Sheets sheets = new Sheets();
        if (type.contains("epub") || zip.get("META-INF/container.xml") != null) {
            Epub.read(zip, doc, stop);
        } else if (type.contains("opendocument.spreadsheet")) {
            Ods.read(zip, sheets, stop);
            return new Documents(null, sheets, null);
        } else if (type.contains("opendocument") || zip.get("content.xml") != null) {
            Odt.read(zip, doc, stop);
        } else if (starts(zip, "word/")) {
            Docx.read(zip, doc, stop);
        } else if (starts(zip, "xl/")) {
            Xlsx.read(zip, sheets, locale, stop);
            return new Documents(null, sheets, null);
        } else if (starts(zip, "ppt/")) {
            Slides.read(zip, doc, stop);
        } else {
            for (Zip.Entry x : zip.entries()) {
                if (!x.name.toLowerCase(Locale.ROOT).endsWith(".fb2")) continue;
                Fb2.read(Parts.reader(zip.stream(x, MOST_RTF, stop)), doc, stop);
                return new Documents(doc, null, null);
            }
            throw new SourceException(SourceException.Kind.UNSUPPORTED, "This kind of document can't be read here.");
        }
        return new Documents(doc, null, zip);
    }

    private static boolean starts(Zip zip, String folder) {
        for (Zip.Entry e : zip.entries()) if (e.name.regionMatches(true, e.name.startsWith("/") ? 1 : 0, folder, 0, folder.length())) return true;
        return false;
    }

    /** Files from before 2007, and newer ones with a password, are both in the same old container. */
    private static SourceException old(SeekableByteChannel in, byte[] head) throws IOException {
        long sector = (head[48] & 0xFF) | (head[49] & 0xFF) << 8 | (head[50] & 0xFF) << 16 | (long) (head[51] & 0xFF) << 24;
        int size = 1 << Math.max(9, Math.min(12, head[30]));
        byte[] list = new byte[8192];
        in.position(Math.min(in.size(), (sector + 1) * size));
        int n = fill(in, list, Stop.NEVER);
        if (new String(list, 0, n, StandardCharsets.UTF_16LE).contains("EncryptedPackage")) return new SourceException(SourceException.Kind.LOCKED, "This document is locked with a password.");
        return new SourceException(SourceException.Kind.UNSUPPORTED, "Files from Office 97 to 2003 (DOC, XLS, PPT) can't be read here. Saved as DOCX, XLSX or PPTX they can.");
    }

    private static int fill(SeekableByteChannel in, byte[] b, Stop stop) throws IOException {
        ByteBuffer to = ByteBuffer.wrap(b);
        while (to.hasRemaining()) {
            stop.check();
            if (in.read(to) < 0) break;
        }
        return to.position();
    }

    static byte[] all(SeekableByteChannel in, int most, Stop stop) throws IOException {
        long size = in.size();
        if (size > most) throw new SourceException(SourceException.Kind.TOO_BIG, "This file is too large to show as a document. The editor can open it as text.");
        byte[] b = new byte[(int) size];
        in.position(0);
        ByteBuffer to = ByteBuffer.wrap(b);
        while (to.hasRemaining()) {
            stop.check();
            to.limit((int) Math.min(size, to.position() + (1L << 18)));
            if (in.read(to) < 0) throw new EOFException("The document ends too early.");
            to.limit((int) size);
        }
        return b;
    }

    /** A page in the encoding that it names itself, if it isn't UTF-8 anyway. */
    static String text(byte[] b, Encoding.Guess guess) throws IOException {
        int n = Math.min(b.length, 1 << 18);
        Encoding.Found f = Encoding.find(b, n, n == b.length, guess);
        if (f.encoding == null) throw Zip.damaged();
        Charset c = f.encoding.charset;
        if (f.guessed) {
            Matcher m = CHARSET.matcher(new String(b, 0, Math.min(n, 4096), StandardCharsets.ISO_8859_1));
            Encoding named = m.find() ? Encoding.named(m.group(1), false) : null;
            if (named != null && !named.charset.equals(StandardCharsets.UTF_8)) c = named.charset;
        }
        String s = new String(b, c);
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    private static void page(FileSource source, String path, String text, boolean markdown, Doc doc, Stop stop) throws IOException {
        String folder = FilePath.parent(path);
        Near near = new Near() {
            @Override
            String file(String address) {
                if (Parts.outside(address) || address.isEmpty()) return null;
                int cut = address.indexOf('?');
                String p = Parts.resolve(folder.equals("/") ? "/x" : folder + "/x", Parts.decoded(cut < 0 ? address : address.substring(0, cut)).replace('\\', '/'));
                return p == null || p.isEmpty() ? null : "/" + p;
            }

            @Override
            public String link(String address) {
                if (address.startsWith("#") || Parts.follows(address)) return Parts.decoded(address);
                // Another page next to this one.
                String f = Parts.outside(address) ? null : file(address.replaceFirst("#.*$", ""));
                return f == null ? null : "file:" + f;
            }

            @Override
            public String sheet(String address) {
                String f = file(address);
                if (f == null) return null;
                try (SeekableByteChannel in = source.open(f, stop)) {
                    return new String(all(in, 4 << 20, stop), StandardCharsets.UTF_8);
                } catch (IOException e) {
                    // The page is readable without it. A stop is noticed by the one who reads the page.
                    return null;
                }
            }
        };
        doc.pictures = name -> {
            byte[] w = near.written.get(name);
            if (w != null) return w;
            try (SeekableByteChannel in = source.open(name, Stop.NEVER)) {
                return all(in, Parts.MOST_PICTURE, Stop.NEVER);
            }
        };
        String html = markdown ? MarkdownPage.of(text) : text;
        doc.title = new Html(new StringReader(html), doc, new Doc.Writer(doc), near, new StyleSheet(), "#", stop).read();
        doc.chaptersFromHeadings();
    }
}
