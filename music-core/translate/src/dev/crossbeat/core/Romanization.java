package dev.crossbeat.core;

import android.icu.text.Transliterator;

import java.lang.Character.UnicodeScript;
import java.text.Normalizer;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes a line in Latin letters, as it's sung. Japanese and Korean have their own classes, and Android's ICU has the
 * other scripts. Arabic, Hebrew, and Thai are left out: the first two don't write most vowels, and for Thai, ICU goes
 * letter by letter where the letters aren't said in the order they're written.
 */
final class Romanization {
    private static final Map<String, Transliterator> LOADED = new HashMap<>();
    private static final Set<UnicodeScript> SCRIPTS = EnumSet.of(UnicodeScript.HIRAGANA, UnicodeScript.HANGUL, UnicodeScript.HAN,
            UnicodeScript.CYRILLIC, UnicodeScript.GREEK, UnicodeScript.GEORGIAN, UnicodeScript.DEVANAGARI, UnicodeScript.GUJARATI,
            UnicodeScript.GURMUKHI, UnicodeScript.BENGALI, UnicodeScript.TAMIL, UnicodeScript.TELUGU, UnicodeScript.KANNADA, UnicodeScript.MALAYALAM);
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}]+");
    /** In Hindi and its relatives each consonant has an "a" that is written but often not said. */
    private static final String VOWEL = "[aāiīuūeo]", CONSONANT = "(?:[kgcjtdpbṭḍ]h?|ṛh?|[nṇñṅmyrlvsśṣhzfqḷġ])";
    private static final Pattern LAST = Pattern.compile("(?<=" + VOWEL + CONSONANT + "|" + VOWEL + "[nm]" + CONSONANT + ")a$");
    private static final Pattern INNER = Pattern.compile("(" + VOWEL + CONSONANT + ")a(?=" + CONSONANT + VOWEL + ")");

    /** Malayalam's letters for a consonant without a vowel, which ICU doesn't know, each with its usual one. */
    private static final String CHILLUS = "ൺണൻനർരൽലൾള";

    private Romanization() {
    }

    /**
     * Whether Latin letters help with this line.
     *
     * @param target the letters of the language to translate into. Who chose that one can read them.
     */
    static boolean helps(String line, UnicodeScript target) {
        UnicodeScript script = Languages.script(line);
        return script != target && SCRIPTS.contains(script);
    }

    /**
     * @param language of the line, "sr" when it has none and the {@link Languages#serbian song is Serbian}, or null
     * @return null when it doesn't {@link #helps help}
     */
    static String of(String line, String language, UnicodeScript target) {
        if (!helps(line, target)) return null;
        UnicodeScript script = Languages.script(line);
        line = Normalizer.normalize(punctuation(line), Normalizer.Form.NFKC).trim().replaceAll("\\s+", " ");
        String latin;
        try {
            latin = latin(line, "ja".equals(language) ? UnicodeScript.HIRAGANA : script, language);
        } catch (IllegalArgumentException e) {
            return null; // This Android's ICU doesn't have the script.
        }
        return latin == null ? null : capital(latin.trim().replaceAll("\\s+", " ").replaceAll(" (?=[,.!?:;)”])|(?<=[(“]) ", ""));
    }

    private static String latin(String line, UnicodeScript script, String language) {
        String latin;
        switch (script) {
            case HIRAGANA: return Japanese.romaji(line);
            case HANGUL: return Korean.romaja(line);
            case HAN: latin = icu("Han-Latin", Chinese.read(line)); break;
            case CYRILLIC: latin = cyrillic(line, language); break;
            // Its underlines only tell apart letters that sound the same.
            case GREEK: latin = without("\u0331", icu("Greek-Latin/UNGEGN", line)); break;
            case GEORGIAN: latin = icu("Georgian-Latin", line).replace('ʼ', '\''); break;
            case DEVANAGARI: latin = indic("Devanagari", line, true, true); break;
            case GUJARATI: latin = indic("Gujarati", line, true, true); break;
            case GURMUKHI: latin = indic("Gurmukhi", line, true, true); break;
            case BENGALI: latin = indic("Bengali", line, true, false); break;
            case TAMIL: latin = indic("Tamil", line, false, false); break;
            case TELUGU: latin = indic("Telugu", line, false, false); break;
            case KANNADA: latin = indic("Kannada", line, false, false); break;
            case MALAYALAM: latin = indic("Malayalam", line, false, false); break;
            default: return null;
        }
        // ICU leaves letters it doesn't know, such as those that only Kazakh has.
        return Languages.script(latin) == UnicodeScript.LATIN ? latin : null;
    }

    private static String cyrillic(String line, String language) {
        // Only Serbian has these two. And in a Serbian song, a line with a letter that it doesn't have is in another language.
        boolean serbian = line.matches(".*[ђћЂЋ].*") || "sr".equals(language) && !line.matches(".*[ёйщъыьэюяЁЙЩЪЫЬЭЮЯ].*");
        String name = serbian ? "Serbian" : "uk".equals(language) ? "Ukrainian" : "be".equals(language) ? "Belarusian"
                : "bg".equals(language) ? "Bulgarian" : "mk".equals(language) ? "Macedonian" : "Russian";
        // ICU makes "YA" of a capital Я, and leaves the dots on ё.
        String small = icu(name + "-Latin/BGN", line.toLowerCase(Locale.ROOT).replace("ё", "йо")).replaceAll("[ʹʺ’]", "");
        Matcher from = WORD.matcher(line), to = WORD.matcher(small);
        StringBuilder out = new StringBuilder(small);
        while (from.find() && to.find()) if (Character.isUpperCase(from.group().charAt(0))) out.setCharAt(to.start(), Character.toUpperCase(small.charAt(to.start())));
        return out.toString();
    }

    /**
     * @param last  whether the "a" at the end of a word is silent
     * @param inner whether it also is between two syllables: dhaṛakan is "dharkan"
     */
    private static String indic(String script, String line, boolean last, boolean inner) {
        for (int i = 0; i < CHILLUS.length(); i += 2) line = line.replace(CHILLUS.substring(i, i + 1), CHILLUS.charAt(i + 1) + "\u0d4d");
        String iso = icu(script + "-Latin", line).replace("'", "");
        iso = iso.replaceAll("m\u0310|ṁ(?![pbm])", "n").replace("ṁ", "m").replace("r̥", "ri").replace("ē", "e").replace("ō", "o");
        Matcher words = WORD.matcher(iso);
        StringBuffer out = new StringBuffer();
        while (words.find()) {
            String w = words.group();
            if (last) w = LAST.matcher(w).replaceFirst("");
            for (String before = null; inner && !w.equals(before); ) {
                before = w;
                w = INNER.matcher(w).replaceFirst("$1");
            }
            words.appendReplacement(out, w);
        }
        // From the scholars' letters to those that people type.
        String plain = words.appendTail(out).toString().replace("jñ", "gy").replaceAll("[śṣ]", "sh").replace("ḻ", "zh")
                .replaceAll("cch?", "C").replace("ch", "chh").replaceAll("c(?!h)", "ch").replace("C", "cch");
        return without("[\u0301\u0303\u0307\u0323\u0331\u0332\u035f]", plain);
    }

    /** One transliterator can't be used twice at the same time. */
    private static synchronized String icu(String id, String text) {
        // It writes some letters as two characters, such as c and an accent.
        return Normalizer.normalize(LOADED.computeIfAbsent(id, Transliterator::getInstance).transliterate(text), Normalizer.Form.NFC);
    }

    private static String without(String marks, String text) {
        return Normalizer.normalize(Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll(marks, ""), Normalizer.Form.NFC);
    }

    /** Latin punctuation, with the spaces that Chinese and Japanese don't write. */
    private static String punctuation(String line) {
        return line.replaceAll("…+", "… ").replaceAll("[、，､]", ", ").replaceAll("[。．｡।]", ". ").replace("！", "! ").replace("？", "? ").replace("：", ": ").replace("；", "; ")
                .replaceAll("[「『《〈｢]", " “").replaceAll("[」』》〉｣]", "” ").replaceAll("[（【［]", " (").replaceAll("[）】］]", ") ")
                .replaceAll("[・･　]", " ").replaceAll("(?<=[\\p{IsHiragana}\\p{IsKatakana}])[〜～]", "ー");
    }

    static String capital(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) return text.substring(0, i) + Character.toUpperCase(text.charAt(i)) + text.substring(i + 1);
        }
        return text;
    }
}
