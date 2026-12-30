package android.icu.text;

import java.util.HashMap;
import java.util.Map;

/** Knows only the tests' lines. What it makes of them comes from the real one on Android 13. */
public class Transliterator {
    private static final Map<String, String> ANSWERS = new HashMap<>();

    static {
        ANSWERS.put("Han-Latin: 我觉 de 很快乐, 听音 yuè ", "wǒ jué de hěn kuài lè, tīng yīn yuè ");
        ANSWERS.put("Han-Latin: 纸灯笼 piāo 在水上... “你好! ”", "zhǐ dēng lóng piāo zài shuǐ shàng... “nǐ hǎo! ”");
        ANSWERS.put("Han-Latin: 漫 cháng 的夜", "màn cháng de yè");
        ANSWERS.put("Russian-Latin/BGN: я считаю огни, ещйо не спит мойо окно", "ya schitayu ogni, yeshchyo ne spit moyo okno");
        ANSWERS.put("Ukrainian-Latin/BGN: рахую вогні міста", "rakhuyu vohni mista");
        ANSWERS.put("Serbian-Latin/BGN: бројим светла ноћу", "brojim svetla noc\u0301u");
        ANSWERS.put("Serbian-Latin/BGN: ћао", "c\u0301ao");
        ANSWERS.put("Serbian-Latin/BGN: чекам жуте цветове на хладној води", "čekam žute cvetove na hladnoj vodi");
        ANSWERS.put("Serbian-Latin/BGN: чекам ноћас крај воде", "čekam noc\u0301as kraj vode");
        ANSWERS.put("Serbian-Latin/BGN: чекам жуте цветове хитро", "čekam žute cvetove hitro");
        ANSWERS.put("Russian-Latin/BGN: чекам жуте цветове хитро", "chekam zhute tsvetove khitro");
        ANSWERS.put("Russian-Latin/BGN: я считаю огни", "ya schitayu ogni");
        ANSWERS.put("Macedonian-Latin/BGN: ноќта е долга, а јас те чекам", "nok\u0301ta e dolga, a jas te čekam");
        ANSWERS.put("Greek-Latin/UNGEGN: Μετράω τα φώτα της πόλης", "Metráo\u0331 ta fó\u0331ta ti\u0331s póli\u0331s");
        ANSWERS.put("Georgian-Latin: ცა და ვარსკვლავები", "tsa da varskʼvlavebi");
        ANSWERS.put("Devanagari-Latin: मैं आसमान के तारे गिनता हूँ", "maiṁ āsamāna kē tārē ginatā hūm\u0310");
        ANSWERS.put("Devanagari-Latin: मेरी धड़कन, अच्छा सपना", "mērī dhaṛakana, acchā sapanā");
        ANSWERS.put("Bengali-Latin: শহরের আলো", "śaharēra ālō");
        ANSWERS.put("Tamil-Latin: நகரத்தின் விளக்குகள்", "nakarattiṉ viḷakkukaḷ");
        ANSWERS.put("Malayalam-Latin: നഗരത്തിലെ വിളക്കുകള്", "nagarattile viḷakkukaḷ");
    }

    private final String id;

    private Transliterator(String id) {
        this.id = id;
    }

    public static Transliterator getInstance(String id) {
        return new Transliterator(id);
    }

    public String transliterate(String text) {
        String answer = ANSWERS.get(id + ": " + text);
        if (answer == null) throw new AssertionError("no answer for " + id + ": " + text);
        return answer;
    }
}
