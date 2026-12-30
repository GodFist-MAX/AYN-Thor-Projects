package dev.crossbeat.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Android writes Chinese in pinyin, but it has one reading for each character. This puts in the others, where the
 * characters around one tell which it is: 乐 is lè in 快乐 and yuè in 音乐.
 */
final class Chinese {
    private static final Map<Pattern, String> READINGS = new LinkedHashMap<>();

    static {
        String[] readings = {
                "地(?=[方上下球图圖铁鐵平点點址区區带帶狱獄震位板])|(?<=[大天土陆陸草圣聖基各本当當外工空田荒雪满滿遍落一场場此目墓产產])地", "dì",
                "(?<=[以成认認作化变變视視行])[为為爲]", "wéi", "得(?=[到意罪以]|不到)|(?<=[获獲取难難赢贏求心所])得|得(?=不[^到])(?<=不得)", "dé", "得", "de",
                "[了瞭](?=解)|(?<=不)了", "liǎo", "(?<=[头頭長长黑白短秀理金毫])发|发(?=[丝梢型色香])", "fà", "[长長](?![大出成辈輩官得])(?<![成生增家队隊校市部班].)", "cháng",
                "(?<=[一两兩三几幾这這那每])只(?![是有能会會要想剩为為])", "zhī", "(?<=[首京古帝成])都|都(?=市)", "dū",
                "(?<=音)[乐樂]|[乐樂](?=[曲队隊章器团團谱譜手坛壇])", "yuè", "教(?=[我你他她会會书書孩英])", "jiāo", "[谁誰]", "shéi", "妳", "nǐ",
                "干(?=[净淨杯燥枯脆涸涉扰擾旱])|(?<=[饼餅])干|乾(?!坤)", "gān", "(?<=[相独獨])[处處]|[处處](?=[理女于於境世])", "chǔ",
                "(?<=[睡午一着著])[觉覺](?!得)", "jiào", "(?<=[真照])相|相(?=[片机機册冊貌声聲簿])", "xiàng", "似(?!的)", "sì",
                "假(?=期)|(?<=[放暑寒度请請])假", "jià", "[着著](?=[急迷火凉涼])|(?<=[睡不])[着著]", "zháo", "著(?=[名作])", "zhù", "待(?=在)", "dāi",
                "(?<=[银銀])行|(?<=[一两兩几幾])行(?=[泪淚字诗詩热熱])|行(?=[业業列])", "háng", "罗", "luó", "空(?=[白隙闲閒缺])|(?<=[有没沒])空(?![调調气氣])", "kòng",
                "[还還](?=[给給钱錢债債])|(?<=[归歸偿償])[还還]", "huán", "好(?=奇)", "hào", "[几幾](?=乎)", "jī",
                "重(?=[新复複逢来來生返回叠疊演现現温溫蹈播考建聚])", "chóng", "[种種](?=[下花树樹着著满滿])", "zhòng",
                "(?<=[回反响響呼适適供])[应應]|[应應](?=[对對付聘急])", "yìng", "答(?=[应應])", "dā", "[调調](?=[皮整节節味低高小大])|(?<=空)[调調]", "tiáo",
                "(?<=[摔跌推打滑醉病晕暈])倒|倒(?=[塌下闭閉])", "dǎo", "[尽盡](?![管快量早])", "jìn", "便(?=宜)", "pián", "(?<![子炸])[弹彈]", "tán", "要(?=求)", "yāo",
                "(?<![弯彎扭歪])曲(?!折)", "qǔ", "[当當](?=真)|(?<=[适適上])[当當]", "dàng", "啥", "shá", "(?<!仿)佛", "fó", "甚(?=至)", "shèn", "[迹蹟跡绩績]", "jì",
                "更(?=[新改换換])", "gēng", "差(?=[别別异異距错錯])", "chā", "(?<=[过過充缘緣])分|分(?=子)", "fèn", "(?<=[苦灾災磨落])[难難]", "nàn",
                "[场場](?=[梦夢雨雪风風大])", "cháng", "[数數](?=[着著不到一来來羊星])|(?<=倒)[数數]", "shǔ", "的(?=[确確])", "dí", "(?<=目)的", "dì",
                "[兴興](?=[奋奮起建])", "xīng", "(?<![心内內])脏", "zāng", "[宁寧](?=[愿願可])", "nìng", "挑(?=[战戰起逗衅釁])", "tiǎo", "薄(?![荷饼餅])", "bó",
                "模(?=[样樣一])", "mú", "(?<=[沉淹埋出])[没沒]", "mò", "少(?=[年女])|(?<=年)少", "shào", "朝(?=[夕阳陽霞朝暮露])|(?<=[今一])朝", "zhāo",
                "[铺鋪](?=[满滿着著在开開成])", "pū", "(?<=勉)[强強]", "qiǎng", "(?<=倔)[强強]", "jiàng", "背(?=[着著包负負])", "bēi", "漂(?!亮)", "piāo", "(?<=漂)泊", "bó"};
        for (int i = 0; i < readings.length; i += 2) READINGS.put(Pattern.compile(readings[i]), readings[i + 1]);
    }

    private Chinese() {
    }

    /** The line with the readings in place of those characters. */
    static String read(String line) {
        String[] readings = new String[line.length()];
        for (Map.Entry<Pattern, String> r : READINGS.entrySet()) {
            Matcher m = r.getKey().matcher(line);
            while (m.find()) if (readings[m.start()] == null) readings[m.start()] = r.getValue();
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < readings.length; i++) {
            if (readings[i] == null) out.append(line.charAt(i));
            else out.append(' ').append(readings[i]).append(' ');
        }
        return out.toString();
    }
}
