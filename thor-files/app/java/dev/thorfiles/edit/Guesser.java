package dev.thorfiles.edit;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.util.HashMap;
import java.util.Map;

/**
 * Finds the charset of an old text by reading it in each one and looking how much the result is like a language: whether
 * its letters are the common ones, and whether they stand where they do in words.
 */
public final class Guesser implements Encoding.Guess {
    private static final int SAMPLE = 1 << 16, BAD = -20;
    /** Punctuation and signs that appear in texts of any language. */
    private static final String SIGNS = "\u00A0’“”„–—…«»‘‚‹›•©®™°§·€£№¿¡º²³½";

    /** Each charset with the letters of the languages that were written in it, the most common ones first. */
    private static final String[][] LETTERS = {
        {"windows-1252", "üäößÄÖÜé", "éèàêçùâîôûëïœÉÀÈÊÇÂÎÔŒ", "óíáéñúüÁÉÍÓÚÑ", "ãçáéóíõâêôúàÁÉÓÇÃÕÍÚÂÊÔ", "èàùòìéÈÀÙÒÌÉ", "äåöÅÄÖé", "øåæØÅÆéèòó", "éëïóèöüÉ", "áíðóþéúýæöÁÍÐÓÞÉÚÝÆÖ", "éïôçñöü"},
        {"windows-1250", "ąęłóśżźćńĄĘŁÓŚŻŹĆŃ", "íáéěřščžýůúťďňóľĺŕôäÍÁÉĚŘŠČŽÝŮÚŤĎŇÓĽ", "áéíóöőúüűÁÉÍÓÖŐÚÜŰ", "čćžšđČĆŽŠĐ", "ăâîşţĂÂÎŞŢ"},
        {"iso-8859-2", "ąęłóśżźćńĄĘŁÓŚŻŹĆŃ", "íáéěřščžýůúťďňóľĺŕôäÍÁÉĚŘŠČŽÝŮÚŤĎŇÓĽ", "čćžšđČĆŽŠĐ"},
        {"windows-1257", "ėšųūįąęžčĖŠŲŪĮĄĘŽČ", "āīēūšņļģķžčĀĪĒŪŠŅĻĢĶŽČ", "äõüöšžÄÕÜÖŠŽ"},
        {"windows-1254", "ışğüöçİŞĞÜÖÇâî"},
        {"IBM850", "üäößÄÖÜ", "éèàêçùâîôûëïÉÀÈÊÇ", "óíáéñúüÁÉÍÓÚÑ", "ãçáéóíõâêôúà", "äåöÅÄÖ", "øåæØÅÆ"},
        {"IBM852", "ąęłóśżźćńĄĘŁÓŚŻŹĆŃ", "íáéěřščžýůúťďňóľĺŕôäÍÁÉĚŘŠČŽÝŮÚ", "áéíóöőúüűÁÉÍÓÖŐÚÜŰ"},
        {"IBM437", "█▄▀░▒▓■▌▐─│┌┐└┘├┤┬┴┼═║╔╗╚╝╠╣╦╩╬╒╓╕╖╘╙╛╜∙·"},
        {"macintosh", "üäößÄÖÜ", "éèàêçùâîôûëïœÉÀÈÊÇ", "óíáéñúüÁÉÍÓÚÑ"},
        {"windows-1251", "оеаинтсрвлкмдпуяыьгзбчйхжшюцщэфъёОЕАИНТСРВЛКМДПУЯЫЬГЗБЧЙХЖШЮЦЩЭФЪЁ", "оаинвіетрслкдумпязьгбчйхжїєшюцщфґОАИНВІЕТРСЛКДУМПЯЗЬГБЧЙХЖЇЄШЮЦЩФҐ", "аиоенстрвдкулмпјзчгбшцжхфћљњђџАИОЕНСТРВДКУЛМПЈЗЧГБШЦЖХФЋЉЊЂЏ"},
        {"KOI8-R", "оеаинтсрвлкмдпуяыьгзбчйхжшюцщэфъёОЕАИНТСРВЛКМДПУЯЫЬГЗБЧЙХЖШЮЦЩЭФЪЁ"},
        {"IBM866", "оеаинтсрвлкмдпуяыьгзбчйхжшюцщэфъёОЕАИНТСРВЛКМДПУЯЫЬГЗБЧЙХЖШЮЦЩЭФЪЁ"},
        {"windows-1253", "αοιετσνηυρπκμλςωίόάέήύώδγχθφβξζψϊΑΟΙΕΤΣΝΗΥΡΠΚΜΛΩΔΓΧΘΦΒΞΖΨΆΈΉΊΌΎΏ"},
        {"windows-1255", "יוהלארתבשמנםעדחקפגסטזכןךףץצ"},
        {"windows-1256", "اليمنرتبوعدسفهكحقأجشصةخطزإضىغذئثءؤظآپچگژ،؟"},
        {"windows-874", "านรอเกลงมยวสดทตีัิคห่้ปบะุ์พชไขจใแูโผธซศณถ็ญฟฉื๊ภษฮฐ๋ฤฆฝำ"},
    };

    /** Each charset with more than one byte for a character, with the most common characters that have no small ones. */
    private static final String[][] MANY = {
        {"Shift_JIS", "日一人年大国会中本出時行見月分後前生五間上東四今金九入学高円子外八六下来気小七山話女北午百書先名川千水半男西電校語土木聞食車何南万毎白天母火右読友左休父雨私思言手自方事場彼"},
        {"EUC-JP", "日一人年大国会中本出時行見月分後前生五間上東四今金九入学高円子外八六下来気小七山話女北午百書先名川千水半男西電校語土木聞食車何南万毎白天母火右読友左休父雨私思言手自方事場彼"},
        {"EUC-KR", "이다는을의에가고하은지한도로사기니나를그어서시리인자아있스대과해여부들일수정보라만오전제장것상주게안와원습조구연성비으내우"},
        {"GB18030", "，。、；：？！“”的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里用道行所然家种事成方多经么去法学如都同现当没动面起看定天分还进好小部其些主样理心她本前开但因只从想实"},
        {"Big5", "，。、；：？！「」的一是不了在人有我他這個們中來上大為和國地到以說時要就出會可也你對生能而子那得於著下自之年過發後作裡用道行所然家種事成方多經麼去法學如都同現當沒動面起看定天分還進好小部其些主樣理心她本前開但因只從想實"},
    };

    @Override
    public String charset(byte[] b, int length) {
        int n = sample(b, length);
        String best = null;
        double most = 0.8;
        for (String[] c : MANY) {
            double s = many(read(c[0], b, n), c);
            if (s > most) {
                most = s;
                best = c[0];
            }
        }
        for (String[] c : LETTERS) {
            String text = read(c[0], b, n);
            if (text == null) continue;
            for (int i = 1; i < c.length; i++) {
                double s = letters(text, c[i]);
                if (s > most) {
                    most = s;
                    best = c[0];
                }
            }
        }
        // It has everything that EUC-KR has, and the syllables that are missing there.
        return "EUC-KR".equals(best) && Charset.isSupported("x-windows-949") ? "x-windows-949" : best;
    }

    /** Up to where to look: not through the middle of a character. */
    private static int sample(byte[] b, int n) {
        if (n <= SAMPLE) return n;
        n = SAMPLE;
        while (n > SAMPLE / 2 && b[n - 1] < 0) n--;
        return n;
    }

    private static String read(String charset, byte[] b, int n) {
        if (!Charset.isSupported(charset)) return null;
        CharsetDecoder d = Charset.forName(charset).newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE);
        try {
            return d.decode(ByteBuffer.wrap(b, 0, n)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** How much each character that isn't ASCII is one of this language, on average. */
    private static double letters(String s, String alphabet) {
        Map<Character, Integer> worth = new HashMap<>();
        int capitals = 0;
        for (int i = 0; i < alphabet.length(); i++) if (Character.isUpperCase(alphabet.charAt(i))) capitals++;
        int small = alphabet.length() - capitals;
        for (int i = 0; i < small; i++) worth.put(alphabet.charAt(i), i * 3 < small ? 5 : i * 3 < small * 2 ? 4 : 2);
        for (int i = small; i < alphabet.length(); i++) worth.put(alphabet.charAt(i), 3);
        boolean own = alphabet.length() > 25 && !Character.UnicodeScript.of(alphabet.charAt(0)).equals(Character.UnicodeScript.LATIN);
        long sum = 0, count = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) continue;
            count++;
            Integer w = worth.get(c);
            if (w == null) {
                sum += SIGNS.indexOf(c) >= 0 ? 1 : c == 0xFFFD || Character.isISOControl(c) ? BAD : -6;
                continue;
            }
            char before = i > 0 ? s.charAt(i - 1) : ' ', after = i + 1 < s.length() ? s.charAt(i + 1) : ' ';
            boolean l = Character.isLetter(before), r = Character.isLetter(after);
            if (Character.isUpperCase(c)) {
                if (Character.isLowerCase(before)) w = -5;
                else if (Character.isUpperCase(before) && Character.isLowerCase(after)) w = -2;
            } else if (Character.isLowerCase(c) && l && Character.isUpperCase(before) && i > 1 && Character.isUpperCase(s.charAt(i - 2))) {
                w = -5;
            }
            // A script of its own stands in words of its own, and a letter with an accent among plain ones.
            if (own && (before < 0x80 && l || after < 0x80 && r)) w = Math.min(w, -3);
            if (Character.isLetter(c) && !l && !r) w = own && (Character.isDigit(before) || Character.isDigit(after)) ? -4 : Math.min(w, 1);
            sum += w;
        }
        return count == 0 ? 0 : (double) sum / count;
    }

    private static double many(String s, String[] charset) {
        if (s == null) return 0;
        boolean japanese = charset[0].contains("JI") || charset[0].contains("JP"), korean = charset[0].equals("EUC-KR");
        long sum = 0, count = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) continue;
            count++;
            if (c == 0xFFFD || Character.isISOControl(c)) sum += BAD;
            else if (charset[1].indexOf(c) >= 0) sum += korean ? 5 : 6;
            else if (japanese && c >= 0x3041 && c <= 0x3096) sum += 6;
            else if (japanese && (c >= 0x30A1 && c <= 0x30FC || "、。「」！？".indexOf(c) >= 0)) sum += 5;
            else if (korean && c >= 0xAC00 && c <= 0xD7A3) sum += 3;
            else if (c >= 0xFF61 && c <= 0xFF9F || c >= 0xE000 && c <= 0xF8FF) sum -= 3;
            else if (c >= 0x4E00 && c <= 0x9FA5) sum += korean ? 0 : 2;
            else if (c < 0x3000) sum -= 1;
        }
        return count == 0 ? 0 : (double) sum / count;
    }
}
