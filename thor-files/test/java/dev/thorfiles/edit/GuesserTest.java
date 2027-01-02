package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

public final class GuesserTest {
    private static final String[][] TEXTS = {
        {"windows-1252", "Die Tür zum Garten ist offen, und draußen hört man die Vögel. Später gehen wir zum Fluss hinüber."},
        {"windows-1252", "La fenêtre était ouverte et le café déjà froid. Après le déjeuner, nous irons à la plage."},
        {"windows-1252", "¿Dónde está la estación? El tren salió hace más de una hora, y mañana no habrá ninguno."},
        {"windows-1252", "Não há ninguém na estação. Amanhã as crianças irão à praia com os avós."},
        {"windows-1252", "Perché non vieni più? La città è bella, però fa già freddo."},
        {"windows-1252", "På kvällen gick vi över bron och såg båtarna som låg förtöjda vid kajen."},
        {"windows-1252", "Vi gik over broen og så på skibene, der lå nede ved åen. Det var både koldt og mørkt."},
        {"windows-1252", "It’s the old harbor — the one that we saw “before the storm”. It costs £20."},
        {"windows-1252", "Þetta er gamla höfnin og skipið sem við sáum í gær. Það var mjög kalt þar."},
        {"windows-1250", "Wieczorem poszliśmy przez most i zobaczyliśmy łodzie, które stały przy brzegu. Było już późno."},
        {"windows-1250", "Večer jsme šli přes most a viděli jsme lodě, které stály u břehu. Bylo už příliš pozdě."},
        {"windows-1250", "Este átmentünk a hídon, és láttuk a hajókat, amelyek a parton álltak. Már késő volt, és hűvös szél fújt az erdő felől."},
        {"iso-8859-2", "Wieczorem poszliśmy przez most i zobaczyliśmy łodzie, które stały przy brzegu. Było już późno, więc wróciliśmy."},
        {"windows-1254", "Akşam köprüden geçtik ve kıyıda duran tekneleri gördük. Artık çok geç olmuştu, ışıklar sönüyordu."},
        {"windows-1251", "Вечером мы перешли через мост и увидели лодки, которые стояли у берега. Было уже поздно."},
        {"windows-1251", "Увечері ми перейшли через міст і побачили човни, які стояли біля берега. Було вже пізно, і їхні вогні згасли."},
        {"KOI8-R", "Вечером мы перешли через мост и увидели лодки, которые стояли у берега. Было уже поздно."},
        {"IBM866", "Вечером мы перешли через мост и увидели лодки, которые стояли у берега. Было уже поздно."},
        {"windows-1253", "Το βράδυ περάσαμε τη γέφυρα και είδαμε τις βάρκες που ήταν στην ακτή. Ήταν ήδη αργά."},
        {"windows-1255", "בערב עברנו על הגשר וראינו את הסירות שעמדו ליד החוף. כבר היה מאוחר."},
        {"windows-1256", "في المساء عبرنا الجسر ورأينا القوارب التي كانت على الشاطئ. كان الوقت متأخرا."},
        {"windows-874", "ตอนเย็นเราเดินข้ามสะพานและเห็นเรือที่จอดอยู่ริมฝั่ง มันดึกมากแล้ว"},
        {"IBM850", "Die Tür zum Garten ist offen, und draußen hört man die Vögel. Später gehen wir hinüber."},
        {"IBM437", "  ████▄  ▄██▄  ▒▒▓▓\r\n ═══════╗ readme ╔═══════\r\n ║ ░░▒▒▓▓██ ▀▀ ║\r\n"},
        {"Shift_JIS", "夜になって、私たちは橋を渡り、岸にとまっている船を見ました。もう遅い時間でした。"},
        {"EUC-JP", "夜になって、私たちは橋を渡り、岸にとまっている船を見ました。もう遅い時間でした。"},
        {"x-windows-949", "저녁에 우리는 다리를 건너 강가에 서 있는 배들을 보았습니다. 벌써 늦은 시간이었다."},
        {"GB18030", "晚上我们走过那座桥，看见了停在岸边的船。时间已经很晚了，灯也都灭了。"},
        {"Big5", "晚上我們走過那座橋，看見了停在岸邊的船。時間已經很晚了，燈也都滅了。"},
    };

    @Test
    public void languages() {
        List<String> wrong = new ArrayList<>();
        for (String[] t : TEXTS) {
            // As a whole, as subtitles among times, and only one short line.
            String short1 = t[1].substring(0, t[1].indexOf(' ', t[0].startsWith("IBM437") ? 9 : 24) < 0 ? t[1].length() : Math.min(t[1].length(), 60));
            String[] ways = {t[1], "1\r\n00:00:01,000 --> 00:00:04,000\r\n" + t[1].replace(". ", ".\r\n\r\n2\r\n00:00:05,000 --> 00:00:08,000\r\n"), short1};
            for (String w : ways) {
                byte[] b = w.getBytes(Charset.forName(t[0]));
                String got = new Guesser().charset(b, b.length);
                String back = got == null ? null : new String(b, Charset.forName(got));
                if (!w.equals(back)) wrong.add(t[0] + " as " + got + ": " + back);
            }
        }
        Check.same("[]", wrong.toString());
    }

    @Test
    public void nothingToFind() {
        Check.same(null, new Guesser().charset("plain".getBytes(), 5));
        byte[] b = new byte[200_000];
        for (int i = 0; i < b.length; i++) b[i] = (byte) (i * 7919 >> 3 | 0x80);
        new Guesser().charset(b, b.length);
    }
}
