package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;

/** Compiled XML as text, the way somebody would have written it. */
final class XmlText {
    private static final int WIDE = 100, MOST = 8_000_000;
    /** The words for the numbers that a manifest has most often. A "+" in front means that several can be added up. */
    private static final Map<Integer, String[]> WORDS = new HashMap<>();

    static {
        words(0x0101001d, "standard", "0", "singleTop", "1", "singleTask", "2", "singleInstance", "3", "singleInstancePerTask", "4");
        words(0x0101001e, "unspecified", "-1", "landscape", "0", "portrait", "1", "user", "2", "behind", "3", "sensor", "4", "nosensor", "5", "sensorLandscape", "6",
                "sensorPortrait", "7", "reverseLandscape", "8", "reversePortrait", "9", "fullSensor", "10", "userLandscape", "11", "userPortrait", "12", "fullUser", "13", "locked", "14");
        words(0x0101001f, "+mcc", "1", "mnc", "2", "locale", "4", "touchscreen", "8", "keyboard", "0x10", "keyboardHidden", "0x20", "navigation", "0x40", "orientation", "0x80",
                "screenLayout", "0x100", "uiMode", "0x200", "screenSize", "0x400", "smallestScreenSize", "0x800", "density", "0x1000", "layoutDirection", "0x2000", "colorMode", "0x4000",
                "grammaticalGender", "0x8000", "fontWeightAdjustment", "0x10000000", "fontScale", "0x40000000");
        words(0x010102b7, "auto", "0", "internalOnly", "1", "preferExternal", "2");
        words(0x01010599, "+dataSync", "1", "mediaPlayback", "2", "phoneCall", "4", "location", "8", "connectedDevice", "0x10", "mediaProjection", "0x20", "camera", "0x40", "microphone", "0x80",
                "health", "0x100", "remoteMessaging", "0x200", "systemExempted", "0x400", "shortService", "0x800", "mediaProcessing", "0x2000", "specialUse", "0x40000000");
    }

    private final StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
    private final Map<String, String> spaces;
    private final Table table;
    private final IntFunction<String> system;

    private XmlText(Map<String, String> spaces, Table table, IntFunction<String> system) {
        this.spaces = spaces;
        this.table = table;
        this.system = system;
    }

    private static void words(int id, String... pairs) {
        WORDS.put(id, pairs);
    }

    /**
     * @param table the app's own names, or null
     * @param system the names of what is Android's own, such as "string/ok" for its number, or null
     */
    static String of(Xml x, Table table, IntFunction<String> system) throws SourceException {
        XmlText t = new XmlText(x.spaces, table, system);
        t.tag(x, 0, true);
        return t.b.toString();
    }

    private void tag(Xml x, int depth, boolean top) throws SourceException {
        String in = "    ".repeat(Math.min(depth, 20)), name = name(x.space, x.name);
        StringBuilder flat = new StringBuilder();
        String[] all = new String[x.attributes.size() + (top ? spaces.size() : 0)];
        int n = 0;
        if (top) for (Map.Entry<String, String> s : spaces.entrySet()) all[n++] = "xmlns:" + s.getValue() + "=\"" + quoted(s.getKey()) + "\"";
        for (Xml.Attribute a : x.attributes) all[n++] = attribute(a);
        for (String s : all) flat.append(' ').append(s);
        b.append(in).append('<').append(name);
        if (in.length() + name.length() + flat.length() <= WIDE) b.append(flat);
        else for (String s : all) b.append('\n').append(in).append("    ").append(s);
        boolean text = x.text != null && !x.text.trim().isEmpty();
        if (x.children.isEmpty() && !text) {
            b.append(" />\n");
            return;
        }
        b.append('>');
        if (text) b.append(quoted(x.text.trim()));
        if (!x.children.isEmpty()) {
            b.append('\n');
            for (Xml c : x.children) {
                if (b.length() > MOST) throw new SourceException(SourceException.Kind.TOO_BIG, "This file is too long to be shown as text.");
                tag(c, depth + 1, false);
            }
            b.append(in);
        }
        b.append("</").append(name).append(">\n");
    }

    private String name(String space, String name) {
        String s = space == null ? null : spaces.get(space);
        return Looks.plain((s == null || s.isEmpty() ? "" : s + ":") + name);
    }

    private String attribute(Xml.Attribute a) throws SourceException {
        // Android goes by the number. A name that says something else is there to fool people.
        String real = a.id == 0 ? null : a.id >>> 24 == 1 ? system(a.id) : table == null ? null : table.name(a.id);
        String name = real != null ? real.substring(real.indexOf('/') + 1) : a.name != null && !a.name.isEmpty() ? a.name : Value.hex(a.id);
        return name(a.space == null && a.id >>> 24 == 1 ? Xml.ANDROID : a.space, name) + "=\"" + quoted(value(a)) + "\"";
    }

    private String system(int id) {
        return system == null ? null : system.apply(id);
    }

    private String value(Xml.Attribute a) throws SourceException {
        Value v = a.value;
        boolean points = v.isReference() && v.data != 0, theme = v.type == Value.ATTRIBUTE || v.type == Value.LATE_ATTRIBUTE;
        if (points || theme) {
            boolean own = v.data >>> 24 != 1;
            String name = own ? table == null ? null : table.name(v.data) : system(v.data);
            return name == null ? v.toString() : (theme ? "?" : "@") + (own ? "" : "android:") + name;
        }
        String[] words = v.isNumber() ? WORDS.get(a.id) : null;
        return words == null ? v.toString() : words(words, v.data, v.toString());
    }

    private static String words(String[] pairs, int data, String otherwise) {
        boolean several = pairs[0].startsWith("+");
        StringBuilder all = new StringBuilder();
        int left = data;
        for (int i = 0; i < pairs.length; i += 2) {
            int is = Integer.decode(pairs[i + 1]);
            String word = several && i == 0 ? pairs[0].substring(1) : pairs[i];
            if (!several && is == data) return word;
            if (!several || (left & is) == 0) continue;
            all.append(all.length() == 0 ? "" : "|").append(word);
            left &= ~is;
        }
        return left != 0 || all.length() == 0 ? otherwise : all.toString();
    }

    /** As it has to stand in a file, with signs that don't show as numbers. */
    private static String quoted(String s) {
        StringBuilder q = new StringBuilder();
        for (int i = 0; s != null && i < s.length(); ) {
            int c = s.codePointAt(i), type = Character.getType(c);
            i += Character.charCount(c);
            if (c == '&') q.append("&amp;");
            else if (c == '<') q.append("&lt;");
            else if (c == '>') q.append("&gt;");
            else if (c == '"') q.append("&quot;");
            else if (type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE) q.append(String.format(Locale.ROOT, "&#x%x;", c));
            else q.appendCodePoint(c);
        }
        return q.toString();
    }
}
