package dev.thorfiles.archive;

import dev.thorfiles.fs.FilePath;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Turns the names that archives store into names that can't lead anywhere else or look like something they aren't. */
final class Names {
    private static final int LONGEST = 255;
    /** Letters behind the last dot of a name that aren't more than that are its ending. */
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

    /** Without signs that don't show, or that turn the order of the letters around so that "gpj.exe" looks like "exe.jpg". */
    private static String plain(String name) {
        StringBuilder b = null;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!(c < 32 || c >= 0x7F && c < 0xA0 || c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069
                    || c == 0x200E || c == 0x200F || c == 0x2028 || c == 0x2029 || c == 0xFEFF)) continue;
            if (b == null) b = new StringBuilder(name);
            b.setCharAt(i, '_');
        }
        return b == null ? name : b.toString();
    }

    /** Cuts a name that no file system takes, in front of its ending. */
    static String fit(String name) {
        int dot = name.lastIndexOf('.'), end = dot > 0 && name.length() - dot <= ENDING ? dot : name.length();
        return cut(name.substring(0, end), LONGEST - bytes(name.substring(end))) + name.substring(end);
    }

    /**
     * What stands before and behind a number that tells this name from others like it. A long name is cut in front of the
     * number, and always at the same place, so each number gives another name.
     */
    static String[] around(String name) {
        int end = FilePath.stem(name).length();
        if (name.length() - end > ENDING) end = name.length();
        return new String[] {cut(name.substring(0, end), LONGEST - NUMBER - bytes(name.substring(end))), name.substring(end)};
    }

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String cut(String s, int room) {
        if (s.length() * 3 <= room || bytes(s) <= room) return s;
        room -= 3;
        int i = 0;
        while (i < s.length()) {
            int c = s.codePointAt(i), size = c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
            if (size > room) break;
            room -= size;
            i += Character.charCount(c);
        }
        return s.substring(0, i) + "…";
    }
}
