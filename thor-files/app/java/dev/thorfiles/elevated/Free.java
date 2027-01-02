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

    private static final Pattern APP = Pattern.compile("(?s)(?:"
            + "/data/data/[^/]+"
            + "|(?:/data|/mnt/expand/[^/]+)/user(?:_de)?/\\d+/[^/]+"
            + "|/data/local/tmp"
            + ")/.+");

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

    /** The top of the shared storage, card or drive that holds the path, or null if it is none of these. */
    static String shared(String path) {
        for (String link : new String[] {"/sdcard", "/storage/self/primary"}) {
            if (path.equals(link) || path.startsWith(link + "/")) return "/storage/emulated/0";
        }
        Matcher m = VOLUME.matcher(path);
        return m.matches() ? m.group(1) : null;
    }

    static String volume(String path) {
        String shared = shared(path);
        return shared != null ? shared : path.equals("/data") || path.startsWith("/data/") ? "/data" : "/";
    }
}
