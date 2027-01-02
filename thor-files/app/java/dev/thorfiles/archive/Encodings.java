package dev.thorfiles.archive;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Old archives don't say in which encoding their names are. What a wrong one makes of a name looks odd: rare signs,
 * capital letters in the middle of words, lines and blocks. This finds the encoding that gives the most ordinary names.
 */
public final class Encodings {
    /** An encoding to choose by hand. */
    public static final class Choice {
        public final String label, charset;

        Choice(String label, String charset) {
            this.label = label;
            this.charset = charset;
        }
    }

    /** The most frequent signs of each language in names of files. Each one speaks for its encoding. */
    private static final String SIMPLE = "的一是不了在人有我他这中大来上国个到说们为子和你地出道也时年得就那要下以生会自着去之过家学对可里后小么心多天而能好都然没日于起还发成事只作当想看文无开手十用主行方又如前所本见经头面公同三已老从动两长新建件夹资料图片音乐视频载备份第集版电影照测试";
    private static final String TRADITIONAL = "的一是不了在人有我他這中大來上國個到說們為子和你地出道也時年得就那要下以生會自著去之過家學對可裡後小麼心多天而能好都然沒日於起還發成事只作當想看文無開手十用主行方又如前所本見經頭面公同三已老從動兩長新建檔案資料夾圖片音樂影載備份第集版電照測試";
    private static final String JAPANESE = "日本語新規文書画像写真動画音楽表一二三上下中大小年月人生学会社長時間分第話全集版資料名前後今何私見行出手物事子気地方場所者作用世界最高無料";
    private static final String KOREAN = "이다는을를의에가한고하기사자지로인어아시일정보리그나수대전부해스제장서동문새폴더음악진영상화드라마게임파복본우주";

    private static final class Kind {
        final String charset, language;
        /** Languages in which its special letters are ordinary ones, or null for all. */
        final String only;
        final boolean dos;

        Kind(String charset, String language, boolean dos, String only) {
            this.charset = charset;
            this.language = language;
            this.dos = dos;
            this.only = only;
        }
    }

    private static final Kind[] KINDS = {
            new Kind("Shift_JIS", "ja", true, null), new Kind("EUC-JP", "ja", false, "ja"),
            new Kind("GB18030", "zh", true, null), new Kind("Big5", "zh", true, null), new Kind("EUC-KR", "ko", true, null),
            new Kind("IBM866", "ru uk be bg", true, null), new Kind("windows-1251", "ru uk be bg sr mk", false, null),
            new Kind("IBM437", "en", true, null), new Kind("IBM850", "de fr es it pt nl da sv nb fi", true, null),
            new Kind("windows-1252", "en de fr es it pt nl da sv nb fi", false, null),
            new Kind("IBM852", "pl cs sk hu hr sl ro", true, "pl cs sk hu hr sl ro"),
            new Kind("windows-1250", "pl cs sk hu hr sl ro", false, "pl cs sk hu hr sl ro"),
            new Kind("IBM737", "el", true, "el"), new Kind("windows-1253", "el", false, "el"),
            new Kind("IBM857", "tr", true, "tr"), new Kind("windows-1254", "tr", false, "tr"),
            new Kind("IBM862", "iw he", true, "iw he"), new Kind("windows-1255", "iw he", false, "iw he"),
            new Kind("windows-1256", "ar fa", false, "ar fa"), new Kind("windows-874", "th", true, "th"),
    };

    private static final String[][] CHOICES = {
            {"Unicode (UTF-8)", "UTF-8"}, {"Japanese (Shift JIS)", "Shift_JIS"}, {"Japanese (EUC)", "EUC-JP"},
            {"Chinese, simplified (GBK)", "GB18030"}, {"Chinese, traditional (Big5)", "Big5"}, {"Korean", "EUC-KR"},
            {"Cyrillic (DOS)", "IBM866"}, {"Cyrillic (Windows)", "windows-1251"}, {"Cyrillic (KOI8)", "KOI8-R"},
            {"Western (DOS)", "IBM850"}, {"Western (Windows)", "windows-1252"}, {"American (DOS)", "IBM437"},
            {"Central European (DOS)", "IBM852"}, {"Central European (Windows)", "windows-1250"},
            {"Greek (DOS)", "IBM737"}, {"Greek (Windows)", "windows-1253"}, {"Turkish (DOS)", "IBM857"}, {"Turkish (Windows)", "windows-1254"},
            {"Hebrew (DOS)", "IBM862"}, {"Hebrew (Windows)", "windows-1255"}, {"Arabic (Windows)", "windows-1256"}, {"Thai", "windows-874"},
    };

    private Encodings() {
    }

    /** What the user can choose from on this device. */
    public static List<Choice> choices() {
        List<Choice> all = new ArrayList<>();
        for (String[] c : CHOICES) if (Charset.isSupported(c[1])) all.add(new Choice(c[0], c[1]));
        return all;
    }

    /** The name in strict UTF-8, or null if it isn't that. */
    static String utf8(byte[] name) {
        return strict(name, StandardCharsets.UTF_8);
    }

    static boolean plain(byte[] name) {
        for (byte b : name) if (b < 0) return false;
        return true;
    }

    private static String strict(byte[] name, Charset c) {
        try {
            CharBuffer s = c.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(name));
            return s.toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /**
     * The most likely encoding of these names, of which none is UTF-8.
     *
     * @param language the device's language, such as "ja"
     * @param dos whether the archive was made on DOS or Windows, whose packers used DOS' encodings for a long time
     */
    static Charset guess(List<byte[]> names, String language, boolean dos) {
        Charset best = null;
        double most = 0;
        for (Kind k : KINDS) {
            boolean mine = has(k.language, language);
            if (k.only != null && !has(k.only, language) || !Charset.isSupported(k.charset)) continue;
            Charset c = Charset.forName(k.charset);
            double all = 0;
            int odd = 0;
            for (int i = 0; i < names.size() && i < 300; i++) {
                byte[] raw = names.get(i);
                for (byte b : raw) if (b < 0) odd++;
                String s = strict(raw, c);
                // One damaged name among many shouldn't rule out the right encoding.
                all += s == null ? -2.0 * raw.length : score(s, k, c);
            }
            double score = odd == 0 ? 0 : all / odd + (mine ? 0.15 : 0) + (k.dos == dos ? 0.05 : 0);
            if (best == null || score > most) {
                best = c;
                most = score;
            }
        }
        return best == null ? StandardCharsets.ISO_8859_1 : best;
    }

    private static boolean has(String languages, String one) {
        return (" " + languages + " ").contains(" " + one + " ");
    }

    /** How ordinary the text looks: about 1 for each byte that isn't plain ASCII, and less or below zero for odd signs. */
    private static double score(String s, Kind k, Charset charset) {
        double all = 0;
        boolean asian = k.language.equals("ja") || k.language.equals("zh") || k.language.equals("ko");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) continue;
            if (asian) all += asian(c, k, charset);
            else all += letter(s, i, c);
        }
        return all;
    }

    private static double asian(char c, Kind k, Charset charset) {
        if (c >= 0xFF61 && c <= 0xFF9F) return -0.3; // Narrow kana: one byte each, and hardly in use any more.
        if (c >= 0x3041 && c <= 0x30FE) return k.language.equals("ja") ? 2.6 : 0.2;
        if (c >= 0x3001 && c <= 0x3017 || c >= 0xFF01 && c <= 0xFF5E || c == 0x3005) return 1.2;
        boolean hangul = c >= 0xAC00 && c <= 0xD7A3, han = c >= 0x4E00 && c <= 0x9FFF;
        if (!hangul && !han || hangul != k.language.equals("ko")) return -1.5;
        byte[] b = String.valueOf(c).getBytes(charset);
        if (b.length != 2) return -2;
        int lead = b[0] & 0xFF, trail = b[1] & 0xFF;
        String often;
        boolean usual;
        // The tables have the frequent signs first.
        switch (charset.name()) {
            case "Shift_JIS":
                often = JAPANESE;
                usual = lead >= 0x88 && lead <= 0x98;
                break;
            case "EUC-JP":
                often = JAPANESE;
                usual = lead >= 0xB0 && lead <= 0xCF;
                break;
            case "Big5":
                often = TRADITIONAL;
                usual = lead >= 0xA4 && lead <= 0xC6;
                break;
            case "EUC-KR":
                often = KOREAN;
                usual = lead >= 0xB0 && lead <= 0xC8 && trail >= 0xA1;
                break;
            default:
                often = SIMPLE;
                usual = lead >= 0xB0 && lead <= 0xD7 && trail >= 0xA1;
                break;
        }
        return often.indexOf(c) >= 0 ? 2.7 : usual ? 1.9 : -0.6;
    }

    private static double letter(String s, int i, char c) {
        if (!Character.isLetter(c)) return "–—’“”„«»°²³´½§©®·…".indexOf(c) >= 0 ? -0.2 : -1.2;
        char before = i > 0 ? s.charAt(i - 1) : ' ', after = i + 1 < s.length() ? s.charAt(i + 1) : ' ';
        Character.UnicodeScript script = Character.UnicodeScript.of(c);
        for (char near : new char[] {before, after}) {
            if (Character.isLetter(near) && Character.UnicodeScript.of(near) != script) return -1;
        }
        // "йЦ" and "aÖ" are rare: a capital letter starts a word or stands among others.
        if (Character.isUpperCase(c) && Character.isLowerCase(before)) return -1;
        if (script == Character.UnicodeScript.LATIN) {
            if ("äöüßéèàçñáíóúâêîôûåøæÄÖÜÉÅØ".indexOf(c) < 0) return "ãõëïìòùýœÀÇÑÁÍÓÚÂÊÎÔÛÆłśćżźąęńčšžřěůőűţşğıİŠŽČŁŚŻ".indexOf(c) < 0 ? -0.3 : 0.5;
            return Character.isLetter(before) || Character.isLetter(after) ? 1 : 0.2;
        }
        return Character.isLetter(before) || Character.isLetter(after) ? 1 : 0.3;
    }
}
