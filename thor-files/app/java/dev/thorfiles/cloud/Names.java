package dev.thorfiles.cloud;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How a service's names look in a path. A path can't have "/" or a line break in a name, and it needs each name to be
 * there only once. Google Drive allows both.
 */
final class Names {
    private static final char SLASH = '／', DOT = '．', EMPTY = '␣', CONTROLS = '␀', DELETE = '␡';
    private static final Pattern MARK = Pattern.compile("(.+) \\[([A-Za-z0-9_-]{6,})\\]((?:\\.tar)?\\.[^.]+)?", Pattern.DOTALL);

    private Names() {
    }

    /** With signs that look the same, or nearly so, in place of those that a path can't have. */
    static String shown(String name) {
        if (name.isEmpty()) return "" + EMPTY;
        if (name.equals(".") || name.equals("..")) return name.replace('.', DOT);
        StringBuilder b = null;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i), to = c == '/' ? SLASH : c < 32 ? (char) (CONTROLS + c) : c == 127 ? DELETE : c;
            if (to == c) continue;
            if (b == null) b = new StringBuilder(name);
            b.setCharAt(i, to);
        }
        return b == null ? name : b.toString();
    }

    /** Whether the name has a sign that {@link #shown} may have put there. */
    static boolean strange(String shown, boolean any) {
        return !plain(shown, any).equals(shown);
    }

    /**
     * The name with the real signs again. Any: the service takes every sign in a name. Elsewhere a "/" can only be a real
     * wide one, and asking for "Fate/Zero.mkv" would lead to another file, as "." and "" would lead to the folder itself.
     */
    static String plain(String shown, boolean any) {
        if (any && shown.equals("" + EMPTY)) return "";
        if (any && (shown.equals("" + DOT) || shown.equals("" + DOT + DOT))) return shown.replace(DOT, '.');
        StringBuilder b = null;
        for (int i = 0; i < shown.length(); i++) {
            char c = shown.charAt(i), to = any && c == SLASH ? '/' : c == DELETE ? 127 : c >= CONTROLS && c < CONTROLS + 32 ? (char) (c - CONTROLS) : c;
            if (to == c) continue;
            if (b == null) b = new StringBuilder(shown);
            b.setCharAt(i, to);
        }
        return b == null ? shown : b.toString();
    }

    /** "report.pdf" with the end of its ID: "report [x7Kd2a].pdf". A folder gets it at the very end. */
    static String marked(String name, boolean folder, String id, int length) {
        String mark = " [" + id.substring(Math.max(0, id.length() - length)) + "]";
        int i = folder ? -1 : name.lastIndexOf('.');
        if (i > 4 && name.regionMatches(true, i - 4, ".tar", 0, 4)) i -= 4;
        return i <= 0 || i == name.length() - 1 ? name + mark : name.substring(0, i) + mark + name.substring(i);
    }

    /** The name and the end of the ID that {@link #marked} put together, or null if it isn't such a name. */
    static String[] unmarked(String name) {
        Matcher m = MARK.matcher(name);
        return m.matches() ? new String[] {m.group(1) + (m.group(3) == null ? "" : m.group(3)), m.group(2)} : null;
    }
}
