package dev.thorfiles.ops;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** What a file may be called, and new names beside old ones. */
public final class Names {
    /** What is wrong with a name. FAT_ONLY: shared storage, SD cards and USB drives refuse it, other places take it. */
    public enum Fault { EMPTY, DOTS, SLASH, CONTROL, TOO_LONG, FAT_ONLY }

    /** Most file systems stop at 255 bytes. */
    public static final int MAX_BYTES = 255;

    private static final String ODD = "\\:*?\"<>|\u007f";

    private Names() {
    }

    /** Where the ending starts, with its dot. ".tar.gz" counts as one ending, a leading dot starts none, and "Mr. Fox" has none. */
    private static int endingAt(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return name.length();
        if (name.length() - dot > 12 || name.indexOf(' ', dot) >= 0) return name.length();
        int before = name.lastIndexOf('.', dot - 1);
        return before > 0 && name.regionMatches(true, before, ".tar", 0, 4) && dot - before == 4 ? before : dot;
    }

    /** The name without its ending. */
    public static String stem(String name) {
        return name.substring(0, endingAt(name));
    }

    /** The ending in lower case and without its dot, such as "jpg" or "tar.gz"; empty if there is none. */
    public static String ending(String name) {
        int at = endingAt(name);
        return at == name.length() ? "" : name.substring(at + 1).toLowerCase(Locale.ROOT);
    }

    /** What is wrong with the name, or null. */
    public static Fault fault(String name) {
        if (name.isEmpty()) return Fault.EMPTY;
        if (name.equals(".") || name.equals("..")) return Fault.DOTS;
        boolean fat = name.endsWith(".") || name.endsWith(" ");
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/') return Fault.SLASH;
            if (c < ' ') return Fault.CONTROL;
            if (ODD.indexOf(c) >= 0) fat = true;
        }
        if (bytes(name) > MAX_BYTES) return Fault.TOO_LONG;
        return fat ? Fault.FAT_ONLY : null;
    }

    /** The closest name that every place takes: "_" for odd characters, and not too long. */
    public static String safe(String name) {
        StringBuilder b = new StringBuilder(name);
        for (int i = 0; i < b.length(); i++) {
            int c = b.codePointAt(i);
            if (c > 0xffff) i++;
            else if (c < ' ' || c == '/' || ODD.indexOf(c) >= 0 || Character.isSurrogate((char) c)) b.setCharAt(i, '_');
        }
        for (int i = b.length() - 1; i >= 0 && (b.charAt(i) == '.' || b.charAt(i) == ' '); i--) b.setCharAt(i, '_');
        if (b.length() == 0) return "_";
        String rest = b.substring(endingAt(b.toString()));
        return shorten(b.substring(0, b.length() - rest.length()), MAX_BYTES - bytes(rest)) + rest;
    }

    public static int bytes(String name) {
        return name.getBytes(StandardCharsets.UTF_8).length;
    }

    /** "Photo.jpg" with a number: "Photo (2).jpg". A name that already has one counts on from there. */
    public static String numbered(String name, int n, boolean folder) {
        String stem = folder ? name : stem(name);
        String rest = name.substring(stem.length());
        int open = stem.lastIndexOf(" (");
        if (open > 0 && stem.endsWith(")") && stem.length() - open <= 8) {
            String digits = stem.substring(open + 2, stem.length() - 1);
            if (!digits.isEmpty() && digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
                n += Integer.parseInt(digits);
                stem = stem.substring(0, open);
            }
        }
        String tail = " (" + n + ")" + rest;
        return shorten(stem, MAX_BYTES - bytes(tail)) + tail;
    }

    /** Cuts a name to this many bytes without splitting a character. */
    static String shorten(String s, int max) {
        int end = s.length();
        while (end > 0 && bytes(s.substring(0, end)) > max) end = s.offsetByCodePoints(end, -1);
        return s.substring(0, end);
    }
}
