package dev.thorfiles.apk;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Names of languages in app packages. */
final class Languages {
    /** Android still uses some codes that were replaced long ago. */
    private static final Map<String, String> OLD = new HashMap<>();

    static {
        OLD.put("iw", "he");
        OLD.put("in", "id");
        OLD.put("ji", "yi");
        OLD.put("tl", "fil");
        OLD.put("no", "nb");
    }

    private Languages() {
    }

    private static String today(String code) {
        String c = code.toLowerCase(Locale.ROOT), now = OLD.get(c);
        return now == null ? c : now;
    }

    static boolean same(String a, String b) {
        return today(a).equals(today(b));
    }

    /** The language in the name of a part, such as "de", "pt-rBR" or "b+sr+Latn". Null if it isn't one. */
    static String tag(String config) {
        String s = config.startsWith("b+") ? config.substring(2).replace('+', '-') : config.replace("-r", "-").replace('_', '-');
        Locale l = Locale.forLanguageTag(s);
        String language = l.getLanguage();
        // What Java has no name for, it calls by its code.
        boolean known = OLD.containsValue(today(language)) || !l.getDisplayLanguage(Locale.ENGLISH).equalsIgnoreCase(language);
        return known && (language.length() == 2 || language.length() == 3) ? l.toLanguageTag() : null;
    }

    /** Such as "German", in the language of the user. */
    static String name(String tag, Locale in) {
        String s = Locale.forLanguageTag(tag).getDisplayName(in);
        return s.isEmpty() ? tag : s;
    }
}
