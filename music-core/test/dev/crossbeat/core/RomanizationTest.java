package dev.crossbeat.core;

import java.lang.Character.UnicodeScript;

public final class RomanizationTest extends Test {
    private static void is(String want, String language, String line) {
        eq(want, Romanization.of(line, language, UnicodeScript.LATIN));
    }

    public void japaneseTakesTheReadingFromTheWord() {
        is("Kimi no koe o chizu ni shite aruita", "ja", "君の声を地図にして歩いた");
        is("Watashi wa kyō mo hitori de sora o miagete iru", "ja", "私は今日も一人で空を見上げている");
        is("Ashita wa umi made hashirō", "ja", "明日は海まで走ろう");
        is("Nemuranai machi no akari o kazoenagara", "ja", "眠らない街の灯りを数えながら");
        is("Kippu o katte zasshi o yonda", "ja", "切符を買って雑誌を読んだ");
        is("Kon'ya wa tsuki ga kirei desu ne", "ja", "今夜は月が綺麗ですね");
        // Only characters, so it's the song that makes it Japanese.
        is("Ashita", "ja", "明日");
    }

    public void japaneseHasTheReadingsThatSongsUse() {
        is("Ima kimi ni aitai", "ja", "今君に会いたい");
        is("Futari de itta Tōkyō no yoru", "ja", "二人で行った東京の夜");
        is("Ame ga furisō da", "ja", "雨が降りそうだ");
        is("Soba ni ite, ichinichijū", "ja", "傍にいて、一日中");
        is("Nan de naiteru no?", "ja", "何で泣いてるの？");
    }

    public void japaneseCountsAsItIsSaid() {
        is("Ippo zutsu, sanbyakunen", "ja", "一歩ずつ、三百年");
        is("Sangatsu kokonoka", "ja", "3月9日");
        is("Hyakkai, sanpunkan, yonin de", "ja", "100回、3分間、4人で");
    }

    public void japaneseKeepsWhatIsNotJapanese() {
        is("“Kimi no koe” (Baby, let's go!)", "ja", "「君の声」（Baby, let's go!）");
        is("Disuko pātī, wō ā", "ja", "ディスコパーティー、ウォー　ああ");
    }

    /** Most of these are the examples of the standard itself. */
    public void koreanIsWrittenAsItIsSaid() {
        String[] words = ("백마 baengma 종로 jongno 왕십리 wangsimni 신라 silla 별내 byeollae 해돋이 haedoji 같이 gachi 굳히다 guchida 좋고 joko 놓다 nota"
                + " 잡혀 japyeo 낳지 nachi 묵호 mukho 집현전 jiphyeonjeon 압구정 apgujeong 벚꽃 beotkkot 한밭 hanbat 울릉 ulleung 없어 eopseo 앉아 anja"
                + " 읽고 ilgo 읽는 ingneun 밟고 bapgo 않아 ana 않는 anneun 잃어 ireo 있는 inneun 못해 motae 꽃잎 kkonnip 생각해 saenggakhae").split(" ");
        for (int i = 0; i < words.length; i += 2) eq(words[i + 1], Korean.romaja(words[i]));
        is("Dosiui bulbicheul semyeonseo, Baby tonight!", "ko", "도시의 불빛을 세면서, Baby tonight!");
    }

    public void chineseTakesTheReadingFromTheWordsAround() {
        is("Wǒ jué de hěn kuài lè, tīng yīn yuè", "zh", "我觉得很快乐，听音乐");
        is("Zhǐ dēng lóng piāo zài shuǐ shàng... “nǐ hǎo!”", "zh", "纸灯笼漂在水上……“你好！”");
        is("Màn cháng de yè", "zh", "漫長的夜");
    }

    public void cyrillicGoesByTheLanguage() {
        is("Ya schitayu ogni, yeshchyo ne spit moyo okno", "ru", "Я считаю огни, ещё не спит моё окно");
        is("Rakhuyu vohni mista", "uk", "Рахую вогні міста");
        is("Brojim svetla noću", null, "Бројим светла ноћу");
        is("Ćao", null, "Ћао");
        is("Čekam žute cvetove hitro", "sr", "Чекам жуте цветове хитро");
        // A Russian line in a Serbian song.
        is("Ya schitayu ogni", "sr", "Я считаю огни");
    }

    public void otherScripts() {
        is("Metráo ta fóta tis pólis", "el", "Μετράω τα φώτα της πόλης");
        is("Tsa da varsk'vlavebi", "ka", "ცა და ვარსკვლავები");
        is("Main āsmān ke tāre gintā hūn", "hi", "मैं आसमान के तारे गिनता हूँ");
        is("Merī dharkan, acchā sapnā", "hi", "मेरी धड़कन, अच्छा सपना");
        is("Shaharer ālo", "bn", "শহরের আলো");
        is("Nakarattin vilakkukal", "ta", "நகரத்தின் விளக்குகள்");
        is("Nagarattile vilakkukal", null, "നഗരത്തിലെ വിളക്കുകൾ");
    }

    public void nothingWhereItDoesNotHelp() {
        is(null, "es", "Contando las luces");
        is(null, null, "♪ 1, 2, 3");
        // These don't write their vowels, or not in the order they're said.
        is(null, "ar", "أعد أضواء المدينة");
        is(null, "he", "אני סופר את אורות העיר");
        is(null, "th", "ฉันนับแสงไฟในเมือง");
        // Who reads Ukrainian can read Russian letters.
        eq(null, Romanization.of("Я считаю огни", "ru", UnicodeScript.CYRILLIC));
    }
}
