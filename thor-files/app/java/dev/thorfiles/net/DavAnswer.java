package dev.thorfiles.net;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import java.io.IOException;
import java.io.InputStream;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.ext.DefaultHandler2;

/** Reads the answer to PROPFIND while it arrives. Takes no document type, so nothing in it can grow or load a file. */
final class DavAnswer extends DefaultHandler2 {
    /** One file or folder. What the server didn't say is -1 or null. */
    static final class Entry {
        String href = "";
        /** The answer for this one alone, such as 404, or 0. */
        int status;
        boolean folder;
        long size = -1;
        long modified = -1;
        String tag;
        long free = -1;
        long used = -1;
    }

    interface Taker {
        void take(Entry entry) throws IOException;
    }

    /** Something follows the list: rclone says in this way that it stopped in the middle, at a file that had vanished. */
    static final class BrokenOff extends SourceException {
        BrokenOff(Exception cause) {
            super(Kind.UNSUPPORTED, "The server's list of files isn't complete.", cause);
        }
    }

    private static final int TEXT = 64 * 1024;
    private static final int DEPTH = 64;

    private final Taker taker;
    private final StringBuilder text = new StringBuilder();
    private Entry entry;
    /** What the current group says. It only counts when its own status is good. */
    private Entry group;
    private int groupStatus;
    private int depth;
    private boolean over;

    private DavAnswer(Taker taker) {
        this.taker = taker;
    }

    static void read(InputStream in, Taker taker) throws IOException {
        DavAnswer handler = new DavAnswer(taker);
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            XMLReader reader = factory.newSAXParser().getXMLReader();
            reader.setContentHandler(handler);
            reader.setErrorHandler(handler);
            reader.setEntityResolver(handler);
            reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler);
            reader.parse(new InputSource(in));
        } catch (ParserConfigurationException e) {
            throw new AssertionError(e);
        } catch (SAXException e) {
            if (e.getException() instanceof IOException) throw (IOException) e.getException();
            if (handler.over) throw new BrokenOff(e);
            throw new SourceException(Kind.UNSUPPORTED, "The server's list of files can't be read.", e);
        }
    }

    @Override
    public void startDTD(String name, String publicId, String systemId) throws SAXException {
        throw new SAXException("A document type");
    }

    @Override
    public InputSource resolveEntity(String name, String publicId, String base, String systemId) throws SAXException {
        throw new SAXException("An entity from outside");
    }

    @Override
    public void startElement(String space, String name, String full, Attributes attributes) throws SAXException {
        if (++depth > DEPTH) throw new SAXException("Too deep");
        text.setLength(0);
        if (!space.equals("DAV:")) return;
        if (name.equals("response")) {
            entry = new Entry();
        } else if (name.equals("propstat")) {
            group = new Entry();
            groupStatus = 200;
        } else if (name.equals("collection") && group != null) {
            group.folder = true;
        }
    }

    @Override
    public void characters(char[] c, int from, int length) throws SAXException {
        if (text.length() + length > TEXT) throw new SAXException("Too long");
        text.append(c, from, length);
    }

    @Override
    public void endElement(String space, String name, String full) throws SAXException {
        over = --depth == 0;
        String value = text.toString().trim();
        text.setLength(0);
        if (!space.equals("DAV:") || entry == null) return;
        switch (name) {
            case "href":
                if (entry.href.isEmpty()) entry.href = value;
                break;
            case "status":
                if (group != null) groupStatus = status(value);
                else entry.status = status(value);
                break;
            case "getcontentlength":
                if (group != null) group.size = FtpList.number(value);
                break;
            case "getlastmodified":
                if (group != null) group.modified = time(value);
                break;
            case "getetag":
                if (group != null && !value.isEmpty()) group.tag = value;
                break;
            case "quota-available-bytes":
                if (group != null) group.free = FtpList.number(value);
                break;
            case "quota-used-bytes":
                if (group != null) group.used = FtpList.number(value);
                break;
            case "propstat":
                if (groupStatus / 100 == 2) add();
                group = null;
                break;
            case "response":
                Entry e = entry;
                entry = null;
                try {
                    taker.take(e);
                } catch (IOException stopped) {
                    throw new SAXException(stopped);
                }
                break;
            default:
                break;
        }
    }

    private void add() {
        entry.folder |= group.folder;
        if (group.size >= 0) entry.size = group.size;
        if (group.modified >= 0) entry.modified = group.modified;
        if (group.tag != null) entry.tag = group.tag;
        if (group.free >= 0) entry.free = group.free;
        if (group.used >= 0) entry.used = group.used;
    }

    private static int status(String line) {
        String[] parts = line.split(" +");
        return parts.length < 2 ? 0 : (int) Math.max(0, Math.min(999, FtpList.number(parts[1])));
    }

    /** "Sat, 02 Jan 2027 04:12:29 GMT", or as some servers write it, "2027-01-02T04:12:29Z". -1 if it is neither. */
    static long time(String text) {
        try {
            return Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(text)).toEpochMilli();
        } catch (DateTimeException e) {
            try {
                return OffsetDateTime.parse(text).toInstant().toEpochMilli();
            } catch (DateTimeException e2) {
                return -1;
            }
        }
    }
}
