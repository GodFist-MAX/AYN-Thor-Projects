package dev.thorfiles.elevated;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which places hold the files of people and apps. Everything else belongs to Android itself, and a change there needs a
 * yes from the user first. All paths are real ones, with no link on the way.
 */
final class Free {
    /** A volume as Android shows it to apps: the internal storage of a user, or a card or drive by its name. */
    private static final String SHOWN = "(?:emulated/\\d+|(?!(?:emulated|self)/)[^/]+)";

    private static final Pattern VOLUME = Pattern.compile("(?s)("
            + "/storage/" + SHOWN
            + "|/mnt/(?:user|pass_through|androidwritable|installer)/\\d+/" + SHOWN
            + "|/mnt/runtime/[^/]+/" + SHOWN
            + "|/mnt/media_rw/[^/]+"
            + "|(?:/data|/mnt/expand/[^/]+)/media/\\d+"
            + ")(/.*)?");

    /** An app's private folder, with the number of its user. Without one, it is the first user's. */
    private static final String PRIVATE = "(?:/data/data|(?:/data|/mnt/expand/[^/]+)/user(?:_de)?/(\\d+))/([^/]+)";

    private static final Pattern APP = Pattern.compile("(?s)(?:" + PRIVATE + "|/data/local/tmp)/.+");
    private static final Pattern IN_PRIVATE = Pattern.compile("(?s)" + PRIVATE + "(?:/.*)?");
    /** What apps have for themselves on a volume. It doesn't tell capitals from small letters. */
    private static final Pattern ON_VOLUME = Pattern.compile("(?si)/Android/(?:data|obb|media)/([^/]+)(?:/.*)?");

    private Free() {
    }

    /** Only what lies in such a place, and not the place itself. */
    static boolean is(String real) {
        Matcher m = VOLUME.matcher(real);
        return m.matches() && m.group(2) != null && m.group(2).length() > 1 || APP.matcher(real).matches();
    }

    /** The part of the device that one yes counts for: "/system", or "/data/app" for something in "/data". */
    static String area(String real) {
        int i = real.indexOf('/', 1);
        if (real.startsWith("/data/")) i = real.indexOf('/', i + 1);
        return i < 0 ? real : real.substring(0, i);
    }

    /** "/sdcard" and the like are links that Android itself has made. */
    private static Matcher volumeOf(String path) {
        for (String link : new String[] {"/sdcard", "/storage/self/primary"}) {
            if (path.equals(link) || path.startsWith(link + "/")) path = "/storage/emulated/0" + path.substring(link.length());
        }
        return VOLUME.matcher(path);
    }

    /** The top of the shared storage, card or drive that holds the path, or null if it is none of these. */
    static String shared(String path) {
        Matcher m = volumeOf(path);
        return m.matches() ? m.group(1) : null;
    }

    static String volume(String path) {
        String shared = shared(path);
        return shared != null ? shared : path.equals("/data") || path.startsWith("/data/") ? "/data" : "/";
    }

    /** The user that a volume belongs to, or null for a card or drive. */
    private static String user(String volume) {
        String last = volume.substring(volume.lastIndexOf('/') + 1);
        return last.chars().allMatch(c -> c >= '0' && c <= '9') ? last : null;
    }

    /**
     * The app that has the folder for itself which the path is, or lies in: the number of its user and its package, such
     * as "0 org.example". Null for every other place.
     */
    static String app(String path) {
        Matcher m = IN_PRIVATE.matcher(path);
        if (m.matches()) return (m.group(1) == null ? "0" : m.group(1)) + " " + m.group(2);
        m = volumeOf(path);
        if (!m.matches() || m.group(2) == null) return null;
        Matcher own = ON_VOLUME.matcher(m.group(2));
        if (!own.matches()) return null;
        String user = user(m.group(1));
        return (user == null ? "0" : user) + " " + own.group(1);
    }

    /**
     * One path for all the ways to the same place on a volume, the one that Android shows to apps: "/storage/emulated/0/a"
     * for "/data/media/0/a". Null for what isn't on one.
     */
    static String shown(String path) {
        Matcher m = volumeOf(path);
        if (!m.matches()) return null;
        String volume = m.group(1), user = user(volume), rest = m.group(2);
        return "/storage/" + (user == null ? volume.substring(volume.lastIndexOf('/') + 1) : "emulated/" + user) + (rest == null ? "" : rest);
    }
}
