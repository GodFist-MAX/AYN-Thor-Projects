package dev.thorfiles.view;

import java.io.IOException;
import java.io.Reader;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Goes through XML or HTML piece by piece and makes the best of what is wrong in it. It leaves out every declaration, so
 * nothing in a file can name other files or make a few letters into millions.
 */
final class Tags {
    static final int END = 0, TEXT = 1, OPEN = 2, CLOSE = 3;

    private static final int PIECE = 1 << 16, MOST_VALUE = 64 << 20, MOST_VALUES = 200;
    private static final Set<String> RAW = new HashSet<>(Arrays.asList("script", "style", "textarea", "title", "xmp", "noembed", "noframes", "iframe"));
    private static final Set<String> VOID = new HashSet<>(Arrays.asList("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr", "keygen", "basefont", "frame"));

    private final Reader in;
    private final boolean html;
    private final char[] b = new char[1 << 14];
    private int p, n;
    /** The tag whose inside is no markup, and the one that ended right behind such an inside. */
    private String raw, ended;

    /** Without what stands in front of a colon; in HTML all in small letters. */
    String name;
    /** What stands in front of the colon, or "". */
    String prefix;
    String text;
    /** An opening tag that is its own end. No closing one follows. */
    boolean empty;
    private String[] keys = new String[16], values = new String[16];
    private int count;

    Tags(Reader in, boolean html) {
        this.in = in;
        this.html = html;
    }

    private int peek() throws IOException {
        if (p == n) {
            n = in.read(b, 0, b.length);
            p = 0;
            if (n <= 0) {
                n = 0;
                return -1;
            }
        }
        return b[p];
    }

    private int read() throws IOException {
        int c = peek();
        if (c >= 0) p++;
        return c;
    }

    /** The next piece: what it is, with the fields above set for it. */
    int next() throws IOException {
        if (raw != null) {
            String r = raw;
            raw = null;
            text = raw(r);
            if (!text.isEmpty()) return TEXT;
        }
        if (ended != null) {
            name = ended;
            prefix = "";
            ended = null;
            return CLOSE;
        }
        while (true) {
            int c = peek();
            if (c < 0) return END;
            if (c != '<') {
                text = text("");
                return TEXT;
            }
            p++;
            c = peek();
            if (c == '!') {
                p++;
                if (declaration()) return TEXT;
            } else if (c == '?') {
                skip("?>", !html);
            } else if (c == '/') {
                p++;
                name();
                while ((c = read()) >= 0 && c != '>') ;
                if (!name.isEmpty()) return CLOSE;
            } else if (start(c)) {
                name();
                attributes();
                if (html) {
                    empty = VOID.contains(name);
                    if (RAW.contains(name)) raw = name;
                }
                return OPEN;
            } else {
                text = text("<");
                return TEXT;
            }
        }
    }

    private static boolean start(int c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_' || c > 0x7F;
    }

    private String text(String first) throws IOException {
        StringBuilder s = new StringBuilder(first);
        int c;
        while (s.length() < PIECE && (c = peek()) >= 0 && c != '<') {
            int from = p;
            while (p < n && b[p] != '<' && b[p] != '&') p++;
            s.append(b, from, p - from);
            if (p < n && b[p] == '&') {
                p++;
                entity(s);
            }
        }
        return s.toString();
    }

    private void entity(StringBuilder out) throws IOException {
        StringBuilder e = new StringBuilder();
        int c;
        while ((c = peek()) >= 0 && e.length() < 32 && (c == '#' && e.length() == 0 || c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) {
            e.append((char) c);
            p++;
        }
        String name = e.toString(), got = entity(name);
        if (got == null) {
            out.append('&').append(name);
        } else {
            out.append(got);
            if (c == ';') p++;
        }
    }

    /** What stands for a name between & and ;. Null if nothing does. */
    static String entity(String name) {
        if (name.startsWith("#")) {
            boolean hex = name.length() > 1 && (name.charAt(1) == 'x' || name.charAt(1) == 'X');
            int v = 0, digits = 0;
            for (int i = hex ? 2 : 1; i < name.length(); i++, digits++) {
                int d = Character.digit(name.charAt(i), hex ? 16 : 10);
                if (d < 0) return null;
                v = Math.min(0x110000, v * (hex ? 16 : 10) + d);
            }
            if (digits == 0) return null;
            if (v >= 0x80 && v < 0xA0) v = WINDOWS.charAt(v - 0x80);
            return v == 0 || v > 0x10FFFF || v >= 0xD800 && v < 0xE000 ? "\uFFFD" : new String(Character.toChars(v));
        }
        return ENTITIES.get(name);
    }

    private void name() throws IOException {
        StringBuilder s = new StringBuilder();
        int c;
        while ((c = peek()) >= 0 && c != '>' && c != '/' && c != '=' && c > ' ' && !(c == '<' && html)) {
            if (s.length() < 200) s.append((char) c);
            p++;
        }
        String full = s.toString();
        int colon = full.indexOf(':');
        prefix = colon < 0 ? "" : full.substring(0, colon);
        name = colon < 0 ? full : full.substring(colon + 1);
        if (html) name = name.toLowerCase(Locale.ROOT);
    }

    private void attributes() throws IOException {
        count = 0;
        empty = false;
        int c;
        while ((c = peek()) >= 0) {
            if (c == '>') {
                p++;
                return;
            }
            if (c == '/') {
                p++;
                empty = peek() == '>';
                continue;
            }
            if (c <= ' ') {
                p++;
                continue;
            }
            StringBuilder k = new StringBuilder();
            while ((c = peek()) >= 0 && c != '=' && c != '>' && c > ' ' && !(c == '/' && k.length() > 0 && html)) {
                if (k.length() < 200) k.append((char) c);
                p++;
            }
            if (k.length() == 0) p++;
            while ((c = peek()) >= 0 && c <= ' ') p++;
            String v = "";
            if (c == '=') {
                p++;
                while ((c = peek()) >= 0 && c <= ' ') p++;
                v = value(c);
            }
            if (count < MOST_VALUES) {
                if (count == keys.length) {
                    keys = Arrays.copyOf(keys, count * 2);
                    values = Arrays.copyOf(values, count * 2);
                }
                keys[count] = html ? k.toString().toLowerCase(Locale.ROOT) : k.toString();
                values[count++] = v;
            }
        }
    }

    private String value(int quote) throws IOException {
        boolean quoted = quote == '"' || quote == '\'';
        if (quoted) p++;
        StringBuilder s = new StringBuilder();
        int c;
        while ((c = peek()) >= 0) {
            if (quoted ? c == quote : c == '>' || c <= ' ') break;
            p++;
            if (c == '&') entity(s);
            else if (s.length() < MOST_VALUE) s.append((char) c);
        }
        if (quoted) read();
        return s.toString();
    }

    /** An attribute of the opening tag, or null. Without a prefix in the name, any prefix fits if none is there without. */
    String get(String key) {
        for (int i = 0; i < count; i++) if (keys[i].equals(key)) return values[i];
        if (key.indexOf(':') >= 0) return null;
        for (int i = 0; i < count; i++) {
            int l = keys[i].length() - key.length();
            if (l > 1 && keys[i].charAt(l - 1) == ':' && keys[i].endsWith(key) && !keys[i].startsWith("xmlns:")) return values[i];
        }
        return null;
    }

    String get(String key, String otherwise) {
        String v = get(key);
        return v == null ? otherwise : v;
    }

    /** The attribute as a number; otherwise if it is none. */
    int number(String key, int otherwise) {
        return parse(get(key), otherwise);
    }

    static int parse(String v, int otherwise) {
        if (v == null) return otherwise;
        try {
            return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, Double.parseDouble(v.trim())));
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    /** Behind "<!". Gives true if there is text in it. */
    private boolean declaration() throws IOException {
        int c = peek();
        if (c == '-') {
            p++;
            if (peek() == '-') {
                p++;
                // "<!-->" is a whole comment in HTML.
                if (html && peek() == '>') p++;
                else skip("-->", true);
                return false;
            }
        } else if (c == '[') {
            StringBuilder s = new StringBuilder();
            while ((c = peek()) >= 0 && s.length() < 7) {
                s.append((char) c);
                p++;
            }
            if (s.toString().equals("[CDATA[")) {
                StringBuilder t = new StringBuilder();
                while ((c = read()) >= 0) {
                    t.append((char) c);
                    int l = t.length();
                    if (c == '>' && l > 2 && t.charAt(l - 2) == ']' && t.charAt(l - 3) == ']') {
                        t.setLength(l - 3);
                        break;
                    }
                    if (l > MOST_VALUE) break;
                }
                text = t.toString();
                return !text.isEmpty();
            }
        }
        // A DOCTYPE can have declarations of its own between [ and ].
        int depth = 0, quote = 0;
        while ((c = read()) >= 0) {
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if ((c == '"' || c == '\'') && !html) {
                quote = c;
            } else if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            } else if (c == '>' && depth <= 0) {
                return false;
            }
        }
        return false;
    }

    private void skip(String end, boolean whole) throws IOException {
        String e = whole ? end : ">";
        int i = 0, c;
        while (i < e.length() && (c = read()) >= 0) {
            if (c == e.charAt(i)) i++;
            else if (!(i == 2 && e.length() == 3 && c == '-')) i = c == e.charAt(0) ? 1 : 0;
        }
    }

    /** What is in a script, a style or a title, up to its end. */
    private String raw(String name) throws IOException {
        StringBuilder s = new StringBuilder();
        boolean decode = name.equals("title") || name.equals("textarea");
        int c;
        while ((c = peek()) >= 0) {
            if (c == '<') {
                p++;
                if (peek() == '/') {
                    p++;
                    StringBuilder t = new StringBuilder();
                    while ((c = peek()) >= 0 && t.length() < name.length() && Character.toLowerCase(c) == name.charAt(t.length())) {
                        t.append((char) c);
                        p++;
                    }
                    if (t.length() == name.length() && (c < 0 || c == '>' || c == '/' || c <= ' ')) {
                        while ((c = read()) >= 0 && c != '>') ;
                        ended = name;
                        break;
                    }
                    s.append("</").append(t);
                } else {
                    s.append('<');
                }
            } else if (c == '&' && decode) {
                p++;
                entity(s);
            } else {
                s.append((char) c);
                p++;
            }
            if (s.length() > MOST_VALUE) break;
        }
        return s.toString();
    }

    /** Leaves out everything up to the end of the tag that was just opened. */
    void skip() throws IOException {
        if (empty) return;
        if (raw != null) {
            raw(raw);
            raw = null;
            ended = null;
            return;
        }
        String what = name;
        int depth = 1;
        for (int k; (k = next()) != END; ) {
            if (k == OPEN && name.equals(what) && !empty) depth++;
            if (k == CLOSE && name.equals(what) && --depth == 0) return;
        }
    }

    /** All the text in the tag that was just opened, up to its end. */
    String inner() throws IOException {
        if (empty) return "";
        String what = name;
        int depth = 1;
        StringBuilder s = new StringBuilder();
        for (int k; (k = next()) != END; ) {
            if (k == TEXT && s.length() < MOST_VALUE) s.append(text);
            if (k == OPEN && name.equals(what) && !empty) depth++;
            if (k == CLOSE && name.equals(what) && --depth == 0) break;
        }
        return s.toString();
    }

    private static final String WINDOWS = "\u20AC\u0081\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u008D\u017D\u008F\u0090\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122\u0161\u203A\u0153\u009D\u017E\u0178";
    private static final Map<String, String> ENTITIES = new HashMap<>();

    static {
        String latin = "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde "
                + "Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig agrave aacute acirc atilde auml "
                + "aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml";
        int c = 0xA0;
        for (String n : latin.split(" ")) ENTITIES.put(n, String.valueOf((char) c++));
        String greek = "Alpha Beta Gamma Delta Epsilon Zeta Eta Theta Iota Kappa Lambda Mu Nu Xi Omicron Pi Rho - Sigma Tau Upsilon Phi Chi Psi Omega";
        c = 0x391;
        for (String n : greek.split(" ")) {
            if (!n.equals("-")) {
                ENTITIES.put(n, String.valueOf((char) c));
                ENTITIES.put(n.toLowerCase(Locale.ROOT), String.valueOf((char) (c + 32)));
            }
            c++;
        }
        ENTITIES.put("sigmaf", "\u03C2");
        String[] rest = {"amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "OElig", "\u0152", "oelig", "\u0153", "Scaron", "\u0160", "scaron", "\u0161", "Yuml", "\u0178", "fnof", "\u0192", "circ", "\u02C6", "tilde", "\u02DC",
                "ensp", "\u2002", "emsp", "\u2003", "thinsp", "\u2009", "zwnj", "\u200C", "zwj", "\u200D", "lrm", "\u200E", "rlm", "\u200F", "ndash", "\u2013", "mdash", "\u2014", "lsquo", "\u2018", "rsquo", "\u2019", "sbquo", "\u201A",
                "ldquo", "\u201C", "rdquo", "\u201D", "bdquo", "\u201E", "dagger", "\u2020", "Dagger", "\u2021", "bull", "\u2022", "hellip", "\u2026", "permil", "\u2030", "prime", "\u2032", "Prime", "\u2033", "lsaquo", "\u2039",
                "rsaquo", "\u203A", "oline", "\u203E", "frasl", "\u2044", "euro", "\u20AC", "image", "\u2111", "weierp", "\u2118", "real", "\u211C", "trade", "\u2122", "alefsym", "\u2135", "larr", "\u2190", "uarr", "\u2191", "rarr", "\u2192",
                "darr", "\u2193", "harr", "\u2194", "crarr", "\u21B5", "lArr", "\u21D0", "uArr", "\u21D1", "rArr", "\u21D2", "dArr", "\u21D3", "hArr", "\u21D4", "forall", "\u2200", "part", "\u2202", "exist", "\u2203", "empty", "\u2205",
                "nabla", "\u2207", "isin", "\u2208", "notin", "\u2209", "ni", "\u220B", "prod", "\u220F", "sum", "\u2211", "minus", "\u2212", "lowast", "\u2217", "radic", "\u221A", "prop", "\u221D", "infin", "\u221E", "ang", "\u2220",
                "and", "\u2227", "or", "\u2228", "cap", "\u2229", "cup", "\u222A", "int", "\u222B", "there4", "\u2234", "sim", "\u223C", "cong", "\u2245", "asymp", "\u2248", "ne", "\u2260", "equiv", "\u2261", "le", "\u2264", "ge", "\u2265",
                "sub", "\u2282", "sup", "\u2283", "nsub", "\u2284", "sube", "\u2286", "supe", "\u2287", "oplus", "\u2295", "otimes", "\u2297", "perp", "\u22A5", "sdot", "\u22C5", "lceil", "\u2308", "rceil", "\u2309", "lfloor", "\u230A",
                "rfloor", "\u230B", "lang", "\u27E8", "rang", "\u27E9", "loz", "\u25CA", "spades", "\u2660", "clubs", "\u2663", "hearts", "\u2665", "diams", "\u2666", "thetasym", "\u03D1", "upsih", "\u03D2", "piv", "\u03D6",
                "check", "\u2713", "star", "\u2606", "starf", "\u2605", "hyphen", "\u2010", "dash", "\u2010", "num", "#", "excl", "!", "colon", ":", "comma", ",", "period", ".", "lpar", "(", "rpar", ")", "lsqb", "[", "rsqb", "]",
                "lbrace", "{", "rbrace", "}", "vert", "|", "ast", "*", "plus", "+", "equals", "=", "sol", "/", "bsol", "\\", "lowbar", "_", "grave", "`", "commat", "@", "percnt", "%", "dollar", "$", "quest", "?", "semi", ";", "Tab", "\t", "NewLine", "\n"};
        for (int i = 0; i < rest.length; i += 2) ENTITIES.put(rest[i], rest[i + 1]);
    }
}
