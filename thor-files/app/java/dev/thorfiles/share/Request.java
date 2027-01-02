package dev.thorfiles.share;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.net.Names;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** What a browser asks for. Everything in it can be wrong or meant badly. */
final class Request {
    /** An answer other than the one that was asked for. */
    static final class Refusal extends IOException {
        final int status;

        Refusal(int status, String say) {
            super(say);
            this.status = status;
        }
    }

    private static final int LONGEST_LINE = 16 * 1024, MOST_LINES = 100;
    private static final Pattern TOKEN = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    final String method;
    /** Without its %XX and safe to use: no step of it leads up. */
    final String path;
    final boolean slash;
    final Map<String, List<String>> query;
    final boolean old;
    final Body body;
    private final Map<String, String> headers;

    private Request(String method, String target, boolean old, Map<String, String> headers, InputStream in, OutputStream out) throws IOException {
        this.method = method;
        this.old = old;
        this.headers = headers;
        int q = target.indexOf('?');
        String p = q < 0 ? target : target.substring(0, q);
        query = q < 0 ? Collections.emptyMap() : pairs(target.substring(q + 1));
        slash = p.endsWith("/");
        StringBuilder clean = new StringBuilder();
        for (String part : p.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            String name = Names.unescape(part);
            if (!FilePath.isName(name)) throw new Refusal(400, "This address isn't right.");
            clean.append('/').append(name);
        }
        path = clean.length() == 0 ? "/" : clean.toString();
        body = new Body(in, out);
    }

    /** Null if the browser has nothing more to ask on this connection. */
    static Request read(Line line) throws IOException {
        InputStream in = line.in;
        String first;
        do {
            in.mark(1);
            if (in.read() < 0) return null;
            in.reset();
            // From the first byte on, the rest has to come soon.
            line.allow(20);
            first = line(in);
        } while (first.isEmpty());
        String[] parts = first.split(" ");
        if (parts.length != 3 || !TOKEN.matcher(parts[0]).matches() || !parts[1].startsWith("/") || !parts[2].matches("HTTP/1\\.[01]")) {
            throw new Refusal(400, "This isn't a request that a browser makes.");
        }
        Map<String, String> headers = new HashMap<>();
        for (int n = 0;; n++) {
            String l = line(in);
            if (l.isEmpty()) break;
            int colon = l.indexOf(':');
            if (n > MOST_LINES) throw new Refusal(431, "The request has too many lines.");
            if (colon <= 0 || !TOKEN.matcher(l.substring(0, colon)).matches()) throw new Refusal(400, "This isn't a request that a browser makes.");
            String name = l.substring(0, colon).toLowerCase(Locale.ROOT), value = l.substring(colon + 1).trim();
            headers.merge(name, value, (a, b) -> a + (name.equals("cookie") ? "; " : ", ") + b);
        }
        return new Request(parts[0], parts[1], parts[2].endsWith("0"), headers, in, line.out);
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(128);
        for (int c; (c = in.read()) != '\n';) {
            if (c < 0) throw new EOFException();
            if (b.size() >= LONGEST_LINE) throw new Refusal(431, "The request is too long.");
            b.write(c);
        }
        byte[] all = b.toByteArray();
        int n = all.length;
        if (n > 0 && all[n - 1] == '\r') n--;
        return Names.decode(all, 0, n);
    }

    /** "a=1&b=2" */
    private static Map<String, List<String>> pairs(String text) {
        Map<String, List<String>> all = new LinkedHashMap<>();
        for (String pair : text.split("&")) {
            if (pair.isEmpty()) continue;
            int i = pair.indexOf('=');
            String name = i < 0 ? pair : pair.substring(0, i), value = i < 0 ? "" : pair.substring(i + 1);
            all.computeIfAbsent(Names.unescape(name.replace('+', ' ')), k -> new ArrayList<>()).add(Names.unescape(value.replace('+', ' ')));
        }
        return all;
    }

    /** "" if it isn't there. */
    String header(String name) {
        return headers.getOrDefault(name, "");
    }

    String query(String name) {
        return first(query, name);
    }

    static String first(Map<String, List<String>> all, String name) {
        List<String> l = all.get(name);
        return l == null ? "" : l.get(0);
    }

    String cookie(String name) {
        for (String c : header("cookie").split(";")) {
            String t = c.trim();
            if (t.startsWith(name + "=")) return t.substring(name.length() + 1);
        }
        return "";
    }

    /** The fields of a form without files. */
    Map<String, List<String>> form(int most) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = body.read(buffer, 0, buffer.length)) > 0;) {
            if (b.size() + n > most) throw new Refusal(413, "These are too many at once.");
            b.write(buffer, 0, n);
        }
        return pairs(new String(b.toByteArray(), StandardCharsets.ISO_8859_1));
    }

    /** What comes after the head, such as an uploaded file. */
    final class Body extends InputStream {
        private final InputStream in;
        private final OutputStream out;
        private final boolean chunked;
        /** -1 if the browser didn't say it. */
        final long length;
        private long left;
        private boolean asked, ended, first = true;

        Body(InputStream in, OutputStream out) throws IOException {
            this.in = in;
            this.out = out;
            String how = header("transfer-encoding").toLowerCase(Locale.ROOT), size = header("content-length");
            chunked = !how.isEmpty();
            if (chunked && (!how.equals("chunked") || !size.isEmpty())) throw new Refusal(400, "This isn't a request that a browser makes.");
            if (!size.isEmpty() && !size.matches("[0-9]{1,18}")) throw new Refusal(400, "This isn't a request that a browser makes.");
            length = chunked ? -1 : size.isEmpty() ? 0 : Long.parseLong(size);
            left = chunked ? 0 : length;
            ended = length == 0;
            asked = !header("expect").equalsIgnoreCase("100-continue");
        }

        boolean ended() {
            return ended;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int from, int length) throws IOException {
            if (ended || length == 0) return ended ? -1 : 0;
            if (!asked) {
                // The sender waits until somebody wants the rest.
                asked = true;
                out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            }
            if (chunked && left == 0 && !chunk()) return -1;
            int n = in.read(b, from, (int) Math.min(length, left));
            if (n < 0) throw new EOFException();
            left -= n;
            if (left == 0 && !chunked) ended = true;
            return n;
        }

        private boolean chunk() throws IOException {
            if (!first && !line(in).isEmpty()) throw new Refusal(400, "The upload is damaged.");
            first = false;
            String size = line(in).replaceAll("[;\\s].*", "");
            if (!size.matches("[0-9a-fA-F]{1,15}")) throw new Refusal(400, "The upload is damaged.");
            left = Long.parseLong(size, 16);
            if (left > 0) return true;
            for (int n = 0; !line(in).isEmpty(); n++) if (n > MOST_LINES) throw new Refusal(400, "The upload is damaged.");
            ended = true;
            return false;
        }
    }
}
