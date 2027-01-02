package dev.thorfiles.share;

import dev.thorfiles.net.Names;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The parts of a form with files in it, one after the other as they arrive. */
final class Multipart {
    private static final Pattern FIELD = Pattern.compile("(?i);\\s*(filename|name)=(?:\"((?:[^\"\\\\]|\\\\.)*+)\"|([^;\\s]+))");
    private static final int LONGEST_HEAD = 16 * 1024;

    private final InputStream in;
    /** The line that separates the parts, with the line end before it. */
    private final byte[] line;
    private final byte[] b = new byte[128 * 1024];
    private int from, to;
    private Part open;
    private boolean over;

    /** One field of the form. Its content has to be read before the next part comes. */
    final class Part extends InputStream {
        final String name;
        /** The file's name as the browser knows it, or null if it isn't a file. */
        final String file;
        private boolean ended;

        private Part(String name, String file) {
            this.name = name;
            this.file = file;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] out, int off, int length) throws IOException {
            if (ended) return -1;
            if (length == 0) return 0;
            int n;
            while ((n = plain()) == 0) fill();
            if (n < 0) {
                from += line.length;
                ended = true;
                return -1;
            }
            n = Math.min(n, length);
            System.arraycopy(b, from, out, off, n);
            from += n;
            return n;
        }

        /** The text of a short field. */
        String text(int most) throws IOException {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            for (int c; (c = read()) >= 0;) {
                if (all.size() >= most) throw new Request.Refusal(413, "A field of the form is too long.");
                all.write(c);
            }
            return Names.decode(all.toByteArray(), 0, all.size());
        }
    }

    Multipart(InputStream in, String type) throws IOException {
        this.in = in;
        Matcher m = Pattern.compile("(?i)multipart/form-data\\s*;.*?boundary=(?:\"([^\"]{1,200})\"|([^\\s;]{1,200})).*").matcher(type);
        if (!m.matches()) throw new Request.Refusal(400, "This isn't a form with files.");
        line = ("\r\n--" + (m.group(1) != null ? m.group(1) : m.group(2))).getBytes(StandardCharsets.ISO_8859_1);
        // The first line has nothing before it.
        b[0] = '\r';
        b[1] = '\n';
        to = 2;
        open = new Part("", null);
    }

    /** The next part, or null after the last one. */
    Part next() throws IOException {
        if (over) return null;
        byte[] skip = new byte[8192];
        while (open.read(skip, 0, skip.length) >= 0) {
            // What is before the first part, and what nobody wanted of the last one.
        }
        String rest = line();
        if (rest.startsWith("--")) {
            over = true;
            return null;
        }
        String name = "", file = null;
        int length = 0;
        for (String l; !(l = line()).isEmpty();) {
            length += l.length();
            if (length > LONGEST_HEAD) throw new Request.Refusal(400, "The form is damaged.");
            if (!l.regionMatches(true, 0, "content-disposition:", 0, 20)) continue;
            Matcher m = FIELD.matcher(l);
            while (m.find()) {
                String v = m.group(2) == null ? m.group(3) : m.group(2);
                if (m.group(1).equalsIgnoreCase("name")) name = v;
                // Browsers write a quotation mark and line ends this way, and nothing else.
                else file = v.replace("%22", "\"").replace("%0D", "\r").replace("%0A", "\n").replace("\\\"", "\"");
            }
        }
        open = new Part(name, file);
        return open;
    }

    private String line() throws IOException {
        for (int i = from;; i++) {
            if (i - from > LONGEST_HEAD) throw new Request.Refusal(400, "The form is damaged.");
            if (i == to) {
                i -= from;
                fill();
                i += from;
            }
            if (b[i] != '\n') continue;
            String s = Names.decode(b, from, i > from && b[i - 1] == '\r' ? i - 1 : i);
            from = i + 1;
            return s;
        }
    }

    /** Gets at least one more byte. */
    private void fill() throws IOException {
        if (from > 0) {
            System.arraycopy(b, from, b, 0, to - from);
            to -= from;
            from = 0;
        }
        int n = in.read(b, to, b.length - to);
        if (n < 0) throw new EOFException();
        to += n;
    }

    /** How many bytes belong to the part for sure. 0: more has to come first. -1: the separating line is next. */
    private int plain() {
        for (int i = from; i < to; i++) {
            if (b[i] != '\r') continue;
            int k = 1;
            while (k < line.length && i + k < to && b[i + k] == line[k]) k++;
            if (k == line.length) return i == from ? -1 : i - from;
            if (i + k == to) return i - from;
        }
        return to - from;
    }
}
