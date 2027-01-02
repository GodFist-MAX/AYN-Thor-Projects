package dev.thorfiles.fs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Paths inside a {@link FileSource}: they use "/", start with it and, except for the root itself, don't end with it. */
public final class FilePath {
    private FilePath() {
    }

    /** "b.txt" of "/a/b.txt", and "" of the root. */
    public static String name(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** The folder above, or null above the root. */
    public static String parent(String path) {
        if (path.equals("/") || path.isEmpty()) return null;
        int i = path.lastIndexOf('/');
        return i <= 0 ? "/" : path.substring(0, i);
    }

    /** The path of a name in a folder. The name has to be one that {@link #isName} accepts. */
    public static String join(String folder, String name) {
        if (!isName(name)) throw new IllegalArgumentException("not a name: " + name);
        return folder.endsWith("/") ? folder + name : folder + "/" + name;
    }

    /** One plain name that can't lead anywhere else: not empty, not "." or "..", and without "/" or a zero character. */
    public static boolean isName(String name) {
        return !name.isEmpty() && !name.equals(".") && !name.equals("..") && name.indexOf('/') < 0 && name.indexOf('\0') < 0;
    }

    /**
     * A path from outside made safe: one "/" between names, none at the end, and no "." or empty names. Null if it
     * has a ".." or a zero character, which could lead out of a folder.
     */
    public static String clean(String path) {
        StringBuilder b = new StringBuilder();
        for (String n : path.split("/")) {
            if (n.isEmpty() || n.equals(".")) continue;
            if (!isName(n)) return null;
            b.append('/').append(n);
        }
        return b.length() == 0 ? "/" : b.toString();
    }

    /** Whether the path is the folder itself or anything in it. */
    public static boolean isIn(String folder, String path) {
        return folder.equals("/") || path.equals(folder) || path.startsWith(folder) && path.charAt(folder.length()) == '/';
    }

    /** The folders from the root down to the path itself: "/", "/a", "/a/b". */
    public static List<String> chain(String path) {
        List<String> all = new ArrayList<>();
        for (String p = path; p != null; p = parent(p)) all.add(0, p);
        return all;
    }

    /** The ending in lower case without its dot, or "". A name that only starts with a dot has none. */
    public static String ending(String name) {
        int i = name.lastIndexOf('.');
        return i <= 0 || i == name.length() - 1 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /** The name without its ending. "a.tar.gz" gives "a", so a renamed or unpacked archive keeps both parts together. */
    public static String stem(String name) {
        int i = name.lastIndexOf('.');
        if (i <= 0) return name;
        int j = name.lastIndexOf('.', i - 1);
        if (j > 0 && name.regionMatches(true, j, ".tar.", 0, 5)) return name.substring(0, j);
        return name.substring(0, i);
    }

    /** "photo.jpg", 2 gives "photo (2).jpg". */
    public static String numbered(String name, int n) {
        String stem = stem(name);
        return stem + " (" + n + ")" + name.substring(stem.length());
    }
}
