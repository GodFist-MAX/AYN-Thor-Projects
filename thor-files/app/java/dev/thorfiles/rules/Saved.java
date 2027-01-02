package dev.thorfiles.rules;

import dev.thorfiles.fs.FilePath;

/** Looks into the text of a {@link dev.thorfiles.fs.Spot}, also if its source isn't there. */
final class Saved {
    private Saved() {
    }

    private static int start(String spot) {
        int i = spot.indexOf(':');
        return i < 0 ? -1 : i + 1 + (int) Fields.number(spot.substring(0, i), spot.length());
    }

    static String source(String spot) {
        int at = start(spot);
        return at < 0 || at > spot.length() ? "" : spot.substring(spot.indexOf(':') + 1, at);
    }

    static String path(String spot) {
        int at = start(spot);
        return at < 0 || at >= spot.length() ? "/" : spot.substring(at);
    }

    /** The last folder of the path, or "" at the top of a source. */
    static String name(String spot) {
        return FilePath.name(path(spot));
    }

    static boolean isIn(String folder, String spot) {
        return source(folder).equals(source(spot)) && FilePath.isIn(path(folder), path(spot));
    }
}
