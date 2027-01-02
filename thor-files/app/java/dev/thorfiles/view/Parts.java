package dev.thorfiles.view;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.io.Reader;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The XML files and the links between the files that an office document or a book is made of. */
final class Parts {
    /** The most that one XML file of a document may have. */
    static final int MOST_XML = 400 << 20;
    static final int MOST_PICTURE = 100 << 20;
    private static final Pattern ENCODING = Pattern.compile("encoding\\s*=\\s*[\"']([\\w.:-]+)[\"']");

    private Parts() {
    }

    /** Null if the part isn't there. */
    static Tags xml(Zip zip, String name, Stop stop) throws IOException {
        Zip.Entry e = zip.get(name);
        return e == null ? null : new Tags(reader(zip.stream(e, MOST_XML, stop)), false);
    }

    /** Reads XML in the encoding that it names. */
    static Reader reader(InputStream in) throws IOException {
        byte[] b = new byte[200];
        int n = 0;
        for (int k; n < b.length && (k = in.read(b, n, b.length - n)) > 0; ) n += k;
        PushbackInputStream all = new PushbackInputStream(in, b.length);
        Charset c = StandardCharsets.UTF_8;
        int skip = 0;
        if (n > 1 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE || n > 1 && b[0] == '<' && b[1] == 0) {
            c = StandardCharsets.UTF_16LE;
            skip = b[0] == '<' ? 0 : 2;
        } else if (n > 1 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF || n > 1 && b[0] == 0 && b[1] == '<') {
            c = StandardCharsets.UTF_16BE;
            skip = b[0] == 0 ? 0 : 2;
        } else {
            if (n > 2 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) skip = 3;
            Matcher m = ENCODING.matcher(new String(b, 0, n, StandardCharsets.ISO_8859_1));
            if (m.find()) {
                try {
                    c = Charset.forName(m.group(1));
                } catch (IllegalArgumentException e) {
                    c = StandardCharsets.UTF_8;
                }
            }
        }
        all.unread(b, skip, n - skip);
        return new InputStreamReader(all, c);
    }

    static final class Link {
        final String to, type;
        final boolean outside;

        Link(String to, String type, boolean outside) {
            this.to = to;
            this.type = type;
            this.outside = outside;
        }
    }

    /** What the numbers in a part of an office document stand for. */
    static Map<String, Link> links(Zip zip, String part, Stop stop) throws IOException {
        Map<String, Link> out = new HashMap<>();
        int s = part.lastIndexOf('/');
        Tags t = xml(zip, part.substring(0, s + 1) + "_rels/" + part.substring(s + 1) + ".rels", stop);
        if (t == null) return out;
        for (int k; (k = t.next()) != Tags.END; ) {
            if (k != Tags.OPEN || !t.name.equals("Relationship")) continue;
            String id = t.get("Id"), to = t.get("Target"), type = t.get("Type", "");
            if (id == null || to == null) continue;
            boolean outside = "External".equalsIgnoreCase(t.get("TargetMode"));
            if (!outside) to = resolve(part, to);
            if (to != null) out.put(id, new Link(to, type.substring(type.lastIndexOf('/') + 1), outside));
        }
        return out;
    }

    /** The name of a file that another one names from where it stands. Null if it leads out. */
    static String resolve(String from, String to) {
        int cut = to.indexOf('#');
        if (cut >= 0) to = to.substring(0, cut);
        String path = to.startsWith("/") ? to : from.substring(0, from.lastIndexOf('/') + 1) + to;
        return inside(path);
    }

    /** Takes out "." and ".."; null if the path leads above where it starts. Without a slash in front. */
    static String inside(String path) {
        StringBuilder b = new StringBuilder();
        for (String n : path.split("/")) {
            if (n.isEmpty() || n.equals(".")) continue;
            if (n.equals("..")) {
                if (b.length() == 0) return null;
                b.setLength(Math.max(0, b.lastIndexOf("/")));
                continue;
            }
            if (!FilePath.isName(n)) return null;
            if (b.length() > 0) b.append('/');
            b.append(n);
        }
        return b.toString();
    }

    static String decoded(String address) {
        if (address.indexOf('%') < 0) return address;
        try {
            return URLDecoder.decode(address.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return address;
        }
    }

    /** Whether an address names something in the internet or another program. */
    static boolean outside(String address) {
        return address.matches("(?i)^[a-z][a-z0-9+.-]*:.*") || address.startsWith("//");
    }

    /** Only these are offered as links that lead out of the app. */
    static boolean follows(String address) {
        String a = address.toLowerCase(Locale.ROOT);
        return a.startsWith("http://") || a.startsWith("https://") || a.startsWith("mailto:");
    }

    static Reader reader(byte[] b) throws IOException {
        return reader(new ByteArrayInputStream(b));
    }

    /** A length such as "2.5cm" or "12pt" in 1/96 inch; 0 if it isn't one. */
    static int length(String s) {
        if (s == null) return 0;
        int i = 0;
        while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.' || s.charAt(i) == '-')) i++;
        double v;
        try {
            v = Double.parseDouble(s.substring(0, i));
        } catch (NumberFormatException e) {
            return 0;
        }
        switch (s.substring(i).trim()) {
            case "cm":
                v *= 96 / 2.54;
                break;
            case "mm":
                v *= 96 / 25.4;
                break;
            case "in":
                v *= 96;
                break;
            case "pt":
                v *= 96 / 72.0;
                break;
            case "pc":
                v *= 16;
                break;
            case "px":
            case "":
                break;
            default:
                return 0;
        }
        return (int) Math.max(0, Math.min(10_000, v));
    }
}
