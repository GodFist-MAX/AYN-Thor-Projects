package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.util.List;
import java.util.Locale;

/** For which devices a resource is meant. */
final class Config {
    static final int ANY_DENSITY = 0xFFFE, NO_DENSITY = 0xFFFF;
    private static final int NIGHT = 0x20, NIGHT_BITS = 0x30, KIND_BITS = 0x0F, NORMAL = 1;

    final String language, region, script;
    /** In dots per inch, 0 for none in particular. */
    final int density;
    final int sdk;
    private final int network, kind, width;
    private final boolean night;

    /** What somebody looks for. */
    static final class Want {
        /** As in {@link Locale#toLanguageTag}, the best one first. */
        final List<String> languages;
        final int density, sdk;

        Want(List<String> languages, int density, int sdk) {
            this.languages = languages;
            this.density = density;
            this.sdk = sdk;
        }
    }

    Config(Raw r) throws SourceException {
        long n = r.u32(0);
        network = n >= 8 ? r.i32(4) : 0;
        language = n >= 12 ? letters(r.u8(8), r.u8(9), 'a') : "";
        region = n >= 12 ? letters(r.u8(10), r.u8(11), '0') : "";
        density = n >= 16 ? r.u16(14) : 0;
        sdk = n >= 28 ? r.u16(24) : 0;
        int mode = n >= 32 ? r.u8(29) : 0;
        night = (mode & NIGHT_BITS) == NIGHT;
        kind = mode & KIND_BITS;
        width = n >= 32 ? r.u16(30) : 0;
        StringBuilder s = new StringBuilder();
        for (int i = 36; i < 40 && n >= 40 && r.u8(i) != 0; i++) s.append((char) r.u8(i));
        script = s.toString();
    }

    /** Two letters as they are, or three in five bits each. */
    private static String letters(int a, int b, char first) {
        if (a == 0) return "";
        if (a < 0x80) return "" + (char) a + (char) b;
        return "" + (char) (first + (b & 0x1F)) + (char) (first + ((b & 0xE0) >> 5 | (a & 3) << 3)) + (char) (first + ((a & 0x7C) >> 2));
    }

    /** Whether it is made for phones and tablets in any country, and not for the night or something else special. */
    private boolean usual(Want w) {
        return sdk <= w.sdk && network == 0 && !night && kind <= NORMAL && width <= 320;
    }

    /** How well the language fits: the higher the better, 0 for a resource without one, -1 if it is another one. */
    private int language(Want w) {
        if (language.isEmpty()) return 0;
        int n = w.languages.size();
        for (int i = 0; i < n; i++) {
            Locale l = Locale.forLanguageTag(w.languages.get(i));
            if (!Languages.same(language, l.getLanguage())) continue;
            boolean exact = region.equals(l.getCountry()) && (script.isEmpty() || script.equals(l.getScript())), loose = region.isEmpty() && script.isEmpty();
            return (n - i) * 3 + (exact ? 2 : loose ? 1 : 0);
        }
        return -1;
    }

    /** Whether this is the better one of two for what somebody wants. */
    boolean beats(Config other, Want w) {
        if (!usual(w) || language(w) < 0) return false;
        if (other == null || !other.usual(w) || other.language(w) < 0) return true;
        int a = language(w), b = other.language(w);
        if (a != b) return a > b;
        if (density != other.density) return density(density, other.density, w.density);
        return sdk > other.sdk;
    }

    /** Whether density a is better than b, by the rule that Android has for it: rather shrink than enlarge. */
    static boolean density(int a, int b, int wanted) {
        if (a == ANY_DENSITY || b == ANY_DENSITY) return a == ANY_DENSITY;
        a = a == 0 || a == NO_DENSITY ? 160 : a;
        b = b == 0 || b == NO_DENSITY ? 160 : b;
        int high = Math.max(a, b), low = Math.min(a, b);
        boolean larger = wanted >= high || low < wanted && (2L * low - wanted) * high <= (long) wanted * wanted;
        return larger ? a > b : a < b;
    }
}
