package dev.thorfiles.archive;

import dev.thorfiles.fs.FilePath;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Turns the names that archives store into names that can't lead anywhere else or look like something they aren't. */
final class Names {
    private static final int LONGEST = 255;
    /** An ending has at most so many letters, with its dot. */
    private static final int ENDING = 20;
    /** The room that the largest number takes, with its brackets. */
    private static final int NUMBER = 13;

    private Names() {
    }

    /** What became of a name. */
    static final class Path {
        /** The folders and, last, the file. Empty if nothing is left, as with "/" and "..". */
        final List<String> parts = new ArrayList<>();
        /** Whether it ended with a slash, which makes it a folder. */
        boolean folder;
        /** Whether it tried to leave the place where it is unpacked. */
        boolean outside;
    }

    /**
     * Takes a path apart. Backslashes separate folders in archives from Windows that don't use slashes. In all others
     * they are part of the name, unless they would lead somewhere on Windows.
     */
    static Path path(String raw, boolean windows) {
        Path p = new Path();
        if (raw.indexOf('\\') >= 0 && (windows && raw.indexOf('/') < 0 || leads(raw))) {
            raw = raw.replace('\\', windows && raw.indexOf('/') < 0 ? '/' : '_');
        }
        int from = 0, n = raw.length();
        if (n > 2 && raw.charAt(1) == ':' && raw.charAt(2) == '/' && Character.isLetter(raw.charAt(0))) {
            from = 3;
            p.outside = true;
        }
        if (n > 0 && raw.charAt(0) == '/') p.outside = true;
        p.folder = n > 0 && raw.charAt(n - 1) == '/';
        while (from < n) {
            int end = raw.indexOf('/', from);
            if (end < 0) end = n;
            String part = raw.substring(from, end);
            from = end + 1;
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                p.outside = true;
                continue;
            }
            p.parts.add(fit(plain(part)));
        }
        return p;
    }

    /** Whether the name goes up or to a drive for somebody who takes backslashes as separators. */
    private static boolean leads(String raw) {
        for (String part : raw.split("[/\\\\]", -1)) {
            if (part.equals("..") || part.length() == 2 && part.charAt(1) == ':') return true;
        }
        return raw.startsWith("\\");
    }

    /**
     * Without signs that don't show, or that turn the order of the letters around so that "gpj.exe" looks like "exe.jpg", and without
     * halves of letters, which no file system takes.
     */
    private static String plain(String name) {
        StringBuilder b = null;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < name.length() && Character.isLowSurrogate(name.charAt(i + 1))) {
                i++;
                continue;
            }
            if (!(c < 32 || c >= 0x7F && c < 0xA0 || c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069
                    || c == 0x200E || c == 0x200F || c == 0x2028 || c == 0x2029 || c == 0xFEFF || Character.isSurrogate(c))) continue;
            if (b == null) b = new StringBuilder(name);
            b.setCharAt(i, '_');
        }
        return b == null ? name : b.toString();
    }

    /**
     * A name that every file system takes. One that is too long is cut in front of its ending, and a code made from all of it stands
     * in place of the rest: so names that are the same up to the cut stay different, and the same name always becomes the same one.
     */
    static String fit(String name) {
        return fits(name, LONGEST) ? name : cut(name);
    }

    /** The same for a name that still gets a number, which needs room as well. */
    static String roomy(String name) {
        return fits(name, LONGEST - NUMBER) ? name : cut(name);
    }

    /** "photo.jpg", 2 gives "photo (2).jpg". Each number gives another name, however long the name is. */
    static String numbered(String name, int n) {
        String s = roomy(name);
        int end = ending(s);
        return s.substring(0, end) + " (" + n + ")" + s.substring(end);
    }

    /**
     * Stands for a path as it is in the archive, before anything in it is changed for this device. "./a//b" counts as "a/b", because
     * every program takes them for the same file.
     *
     * @param inside whether "/a" and "../a" count as "a" too, as they do for what is unpacked into a folder
     * @return never 0, which stands for no name at all
     */
    static long id(byte[] path, boolean inside) {
        long h = 0xCBF29CE484222325L;
        for (int from = 0, end; from < path.length; from = end + 1) {
            for (end = from; end < path.length && path[end] != '/'; ) end++;
            if (end == from && (inside || from > 0) || end == from + 1 && path[from] == '.') continue;
            if (inside && end == from + 2 && path[from] == '.' && path[from + 1] == '.') continue;
            for (int i = from; i < end; i++) h = (h ^ path[i] & 0xFF) * 0x100000001B3L;
            h = (h ^ '/') * 0x100000001B3L;
        }
        return h == 0 ? 1 : h;
    }

    /** Always leaves room for a number. */
    private static String cut(String name) {
        int end = ending(name), i = 0;
        String rest = "…" + Long.toString(id(name.getBytes(StandardCharsets.UTF_8), false) >>> 14, 32) + name.substring(end);
        for (int room = LONGEST - NUMBER - bytes(rest), c; i < end; i += Character.charCount(c)) {
            c = name.codePointAt(i);
            room -= c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
            if (room < 0) break;
        }
        return name.substring(0, i) + rest;
    }

    /** Where the ending starts. What is longer than any real one counts as a part of the name. */
    private static int ending(String name) {
        int i = FilePath.stem(name).length();
        return name.length() - i > ENDING ? name.length() : i;
    }

    private static boolean fits(String name, int most) {
        return name.length() * 3 <= most || bytes(name) <= most;
    }

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }
}
