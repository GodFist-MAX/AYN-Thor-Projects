package android.net;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Uri {
    private static final Pattern PARTS = Pattern.compile("(?:([^:/?#]+):)?(?://([^/?#]*))?([^?#]*).*", Pattern.DOTALL);

    private final String text;
    private final Matcher parts;

    private Uri(String text) {
        this.text = text;
        parts = PARTS.matcher(text);
        parts.matches();
    }

    public static Uri parse(String text) {
        return new Uri(text);
    }

    public String getScheme() {
        return parts.group(1);
    }

    public String getAuthority() {
        return parts.group(2);
    }

    /** Not decoded, which is enough here. */
    public String getLastPathSegment() {
        String path = parts.group(3);
        return path.isEmpty() || path.endsWith("/") ? null : path.substring(path.lastIndexOf('/') + 1);
    }

    @Override
    public String toString() {
        return text;
    }
}
