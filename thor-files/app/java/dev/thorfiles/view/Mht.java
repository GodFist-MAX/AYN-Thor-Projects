package dev.thorfiles.view;

import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads a web page that a browser saved with everything in one file (MHTML), which Chrome on Android does. */
final class Mht {
    private static final class Part {
        final Map<String, String> head = new HashMap<>();
        int from, to;
    }

    private static final int MOST_PARTS = 5000;
    private static final Pattern WORD = Pattern.compile("=\\?([^?]{1,60})\\?([bBqQ])\\?([^?]*)\\?=(?:\\s+(?==\\?))?");

    private final byte[] b;
    private final Map<String, Part> byAddress = new HashMap<>();
    private Part page;

    private Mht(byte[] b) {
        this.b = b;
    }

    static boolean is(byte[] head, int n) {
        String s = new String(head, 0, n, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        return s.contains("multipart/related") && s.contains("mime-version:");
    }

    static void read(byte[] b, Doc doc, Stop stop) throws IOException {
        new Mht(b).read(doc, stop);
    }

    private void read(Doc doc, Stop stop) throws IOException {
        Part all = part(0, b.length);
        String title = all.head.getOrDefault("subject", "");
        parts(all, stop);
        if (page == null) throw Zip.damaged();
        String base = page.head.getOrDefault("content-location", all.head.getOrDefault("snapshot-content-location", ""));
        Near near = new Near() {
            @Override
            String file(String address) {
                return at(base, address);
            }

            @Override
            public String link(String address) {
                if (address.startsWith("#")) return address;
                String a = resolved(base, address);
                if (!base.isEmpty() && a.startsWith(base + "#")) return a.substring(base.length());
                return Parts.follows(a) ? a : null;
            }

            @Override
            public String sheet(String address) throws IOException {
                String a = at(base, address);
                return a == null ? null : new String(body(byAddress.get(a)), StandardCharsets.UTF_8);
            }
        };
        doc.pictures = name -> {
            byte[] w = near.written.get(name);
            Part p = byAddress.get(name);
            return w != null ? w : p == null ? null : body(p);
        };
        String html = new String(body(page), charset(page.head.getOrDefault("content-type", ""), StandardCharsets.UTF_8));
        doc.title = new Html(new StringReader(html), doc, new Doc.Writer(doc), near, new StyleSheet(), "#", stop).read();
        if (doc.title.isEmpty()) doc.title = Doc.oneLine(words(title));
        doc.chaptersFromHeadings();
    }

    private String at(String base, String address) {
        if (address.regionMatches(true, 0, "cid:", 0, 4)) address = address.toLowerCase(Locale.ROOT);
        String a = resolved(base, address);
        return byAddress.containsKey(address) ? address : byAddress.containsKey(a) ? a : null;
    }

    private static String resolved(String base, String address) {
        try {
            return base.isEmpty() ? address : URI.create(base).resolve(address).toString();
        } catch (IllegalArgumentException e) {
            return address;
        }
    }

    /** Reads the head of a part that goes from here to there. */
    private Part part(int from, int to) {
        Part p = new Part();
        p.to = to;
        String name = null;
        int at = from;
        while (at < to) {
            int end = at;
            while (end < to && b[end] != '\n') end++;
            String line = new String(b, at, end - at, StandardCharsets.UTF_8).replaceAll("\r+$", "");
            at = Math.min(to, end + 1);
            if (line.isEmpty()) break;
            if ((line.charAt(0) == ' ' || line.charAt(0) == '\t') && name != null) {
                if (p.head.get(name).length() < 10_000) p.head.merge(name, " " + line.trim(), String::concat);
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0 || p.head.size() > 200) continue;
            name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            p.head.put(name, line.substring(colon + 1).trim());
        }
        p.from = at;
        return p;
    }

    private void parts(Part all, Stop stop) throws IOException {
        Matcher m = Pattern.compile("(?i)boundary=(?:\"([^\"]+)\"|([^\\s;]+))").matcher(all.head.getOrDefault("content-type", ""));
        if (!m.find()) throw Zip.damaged();
        byte[] line = ("--" + (m.group(1) != null ? m.group(1) : m.group(2))).getBytes(StandardCharsets.ISO_8859_1);
        int start = -1, count = 0;
        for (int at = all.from; at < all.to; ) {
            int end = at;
            while (end < all.to && b[end] != '\n') end++;
            boolean border = end - at >= line.length;
            for (int i = 0; border && i < line.length; i++) border = b[at + i] == line[i];
            if (border) {
                stop.check();
                if (start >= 0) add(part(start, at));
                start = end + 1;
                if (++count > MOST_PARTS) return;
            }
            at = end + 1;
        }
        // The last part of a file that was cut off.
        if (start >= 0 && start < all.to) add(part(start, all.to));
    }

    private void add(Part p) {
        String type = p.head.getOrDefault("content-type", "").toLowerCase(Locale.ROOT), at = p.head.get("content-location"), id = p.head.get("content-id");
        if (page == null && (type.startsWith("text/html") || type.startsWith("application/xhtml"))) page = p;
        if (at != null) byAddress.putIfAbsent(at, p);
        if (id != null) byAddress.putIfAbsent("cid:" + id.replaceAll("^<|>$", "").toLowerCase(Locale.ROOT), p);
    }

    private byte[] body(Part p) {
        String how = p.head.getOrDefault("content-transfer-encoding", "").toLowerCase(Locale.ROOT);
        if (how.equals("base64")) {
            try {
                return Base64.getMimeDecoder().decode(new String(b, p.from, p.to - p.from, StandardCharsets.ISO_8859_1));
            } catch (IllegalArgumentException e) {
                return new byte[0];
            }
        }
        if (!how.equals("quoted-printable")) return Arrays.copyOfRange(b, p.from, p.to);
        return quoted(b, p.from, p.to, false);
    }

    private static byte[] quoted(byte[] b, int from, int to, boolean word) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(to - from);
        for (int i = from; i < to; i++) {
            if (b[i] == '=') {
                int k = i + 1;
                while (k < to && (b[k] == ' ' || b[k] == '\t' || b[k] == '\r')) k++;
                if (k < to && b[k] == '\n') {
                    i = k;
                    continue;
                }
                int v = i + 2 < to ? Character.digit(b[i + 1], 16) * 16 + Character.digit(b[i + 2], 16) : -1;
                if (v >= 0 && Character.digit(b[i + 2], 16) >= 0) {
                    out.write(v);
                    i += 2;
                    continue;
                }
            }
            out.write(word && b[i] == '_' ? ' ' : b[i]);
        }
        return out.toByteArray();
    }

    private static Charset charset(String type, Charset otherwise) {
        Matcher m = Pattern.compile("(?i)charset=\"?([\\w.:-]+)").matcher(type);
        try {
            return m.find() ? Charset.forName(m.group(1)) : otherwise;
        } catch (IllegalArgumentException e) {
            return otherwise;
        }
    }

    /** Letters outside of ASCII in a head are written as "=?utf-8?Q?=C3=A4?=". */
    private static String words(String s) {
        Matcher m = WORD.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            byte[] in = m.group(3).getBytes(StandardCharsets.ISO_8859_1);
            String t;
            try {
                t = new String(m.group(2).equalsIgnoreCase("b") ? Base64.getDecoder().decode(in) : quoted(in, 0, in.length, true), Charset.forName(m.group(1)));
            } catch (IllegalArgumentException e) {
                t = m.group();
            }
            m.appendReplacement(out, Matcher.quoteReplacement(t));
        }
        return m.appendTail(out).toString();
    }
}
