package dev.crossbeat.core;

import org.apache.lucene.analysis.ja.dict.CharacterDefinition;
import org.apache.lucene.analysis.ja.dict.ConnectionCosts;
import org.apache.lucene.analysis.ja.dict.Dictionary;
import org.apache.lucene.analysis.ja.dict.TokenInfoDictionary;
import org.apache.lucene.analysis.ja.dict.TokenInfoFST;
import org.apache.lucene.analysis.ja.dict.UnknownDictionary;
import org.apache.lucene.util.IntsRef;
import org.apache.lucene.util.fst.FST;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes Japanese in Latin letters, in Hepburn with macrons: "ashita wa umi made hashirō". How a character is read
 * depends on its word, so this finds the words first, with the dictionary IPADIC. Of all ways to cut the line into
 * words it takes the one with the lowest cost, and IPADIC has a cost for each word and for each two that meet.
 * Lucene's own tokenizer does the same, but it needs a class that Android 13 doesn't have.
 */
final class Japanese {
    /** Spellings that the dictionary doesn't have or reads differently, and others with the reading that is sung. */
    private static final Map<Pattern, String> SPELLINGS = new LinkedHashMap<>();
    /** The same for single words. */
    private static final Map<String, String> SOUNDS = new HashMap<>();
    private static final Map<String, String> LATIN = new HashMap<>();
    private static final Pattern COUNTED = Pattern.compile("(?<![\\d.,])\\d{1,4}(?=[\\p{IsHan}つヶ])");

    static {
        String alone = "(?<![一二三四五六七八九十百千何数])";
        String[] spellings = {
                // The dictionary would make "today's house" out of "today at home", and a Mr. Now out of "now you".
                "(今日|明日|昨日|今夜|今宵|今朝|昨夜|今年|来年|毎日|毎晩|今(?![日夜宵朝年度回週月更後頃晩時迄際生]))(?=[\\p{IsHan}&&[^中]])", "$1 ",
                "(?<![諸主])君(?![主臨子代])", "キミ", "(?<=んな)風", "フー", "(?<![\\p{IsHan}い])風(?!\\p{IsHan})", "カゼ", "夜風", "ヨカゼ", "春風", "ハルカゼ",
                "二十歳", "ハタチ", "二十日", "ハツカ", alone + "(?:一人|独り)", "ヒトリ", alone + "二人", "フタリ",
                alone + "二日", "フツカ", alone + "三日", "ミッカ", "四日", "ヨッカ", alone + "五日", "イツカ", alone + "六日", "ムイカ",
                alone + "七日", "ナノカ", alone + "八日", "ヨーカ", alone + "九日", "ココノカ", alone + "十日", "トーカ", "何人", "ナンニン",
                "一日中", "イチニチジュー", "一晩中", "ヒトバンジュー", "一年中", "イチネンジュー", "(?<=[のいた])(?<!いつの|束の|つかの)間", "アイダ",
                "[傍側](?=[にでへか])", "ソバ", "貴女", "アナタ", "其処", "ソコ", "身体", "カラダ", "頬", "ホホ", "蒲公英", "タンポポ",
                "愛おし", "いとおし", "失く", "なく", "行(?=っ[たてち]|こ)", "い", "来(?=られ)", "こ", "入ろう", "はいろう", "何(?=[だでてのとな])", "なん",
                "放(?=っとけ|っとい)", "ほ", "放(?=っておけ|っておい)", "ほう", "(?<=絵を)描", "か", "(?<=[雨雪][がはの])降り|降り(?=続|始|出|止|しき|そう)", "ふり"};
        for (int i = 0; i < spellings.length; i += 2) SPELLINGS.put(Pattern.compile(spellings[i]), spellings[i + 1]);

        String[] sounds = ("後 アト 間 アイダ 角 カド 端 ハシ 他 ホカ 金 カネ 奴 ヤツ 何 ナニ という トイウ"
                + " 日本 ニホン 日本人 ニホンジン 日本語 ニホンゴ").split(" ");
        for (int i = 0; i < sounds.length; i += 2) SOUNDS.put(sounds[i], sounds[i + 1]);

        String[] rows = ("アイウエオ - カキクケコ k ガギグゲゴ g サシスセソ s ザジズゼゾ z タチツテト t ダヂヅデド d ナニヌネノ n"
                + " ハヒフヘホ h バビブベボ b パピプペポ p マミムメモ m ラリルレロ r ァィゥェォ -").split(" ");
        for (int i = 0; i < rows.length; i += 2) {
            for (int v = 0; v < 5; v++) LATIN.put(rows[i].substring(v, v + 1), rows[i + 1].replace("-", "") + "aiueo".charAt(v));
        }
        String[] others = ("ヤ ya ユ yu ヨ yo ャ ya ュ yu ョ yo ワ wa ヮ wa ヲ o ヰ i ヱ e ン n ヴ vu ヵ ka ヶ ka"
                + " シ shi ジ ji チ chi ヂ ji ツ tsu ヅ zu フ fu ウィ wi ウェ we ウォ wo イェ ye クァ kwa クィ kwi クェ kwe クォ kwo グァ gwa"
                + " シェ she ジェ je チェ che スィ si ズィ zi ティ ti ディ di トゥ tu ドゥ du テュ tyu デュ dyu ツァ tsa ツィ tsi ツェ tse ツォ tso"
                + " ファ fa フィ fi フェ fe フォ fo フュ fyu ヴァ va ヴィ vi ヴェ ve ヴォ vo ヴュ vyu").split(" ");
        for (int i = 0; i < others.length; i += 2) LATIN.put(others[i], others[i + 1]);
        for (String i : "キ ギ シ ジ チ ヂ ニ ヒ ビ ピ ミ リ".split(" ")) {
            String start = LATIN.get(i).replace("i", "");
            if (start.length() == 1 && !start.equals("j")) start += "y";
            for (int v = 0; v < 3; v++) LATIN.put(i + "ャュョ".charAt(v), start + "auo".charAt(v));
        }
    }

    /** A word on the way through the line. */
    private static final class Word {
        final int start, end, id;
        final Dictionary dictionary;
        final Word before;
        final int cost;
        String text, kind = "", form = "";
        /** In katakana, or null for what isn't Japanese or has no known reading. */
        String sound;

        Word(int start, int end, int id, Dictionary dictionary, Word before, int cost) {
            this.start = start;
            this.end = end;
            this.id = id;
            this.dictionary = dictionary;
            this.before = before;
            this.cost = cost;
        }

        /** What the way up to here costs when it goes on with a word of this kind. */
        int then(int next) {
            return cost + ConnectionCosts.getInstance().get(dictionary == null ? 0 : dictionary.getRightId(id), next);
        }

        boolean is(String... kinds) {
            for (String k : kinds) if (kind.startsWith(k)) return true;
            return false;
        }
    }

    private Japanese() {
    }

    /** @param line with Latin punctuation and spaces, as {@link Romanization} makes it */
    static String romaji(String line) {
        line = numbers(line);
        for (Map.Entry<Pattern, String> s : SPELLINGS.entrySet()) line = s.getKey().matcher(line).replaceAll(s.getValue());
        StringBuilder out = new StringBuilder();
        for (String part : line.split(" ")) out.append(out.length() == 0 ? "" : " ").append(part(part));
        return out.toString();
    }

    private static String part(String text) {
        StringBuilder out = new StringBuilder();
        List<Word> words = words(text);
        for (int i = 1; i < words.size(); i++) count(words.get(i - 1), words.get(i));
        for (int i = 0; i < words.size(); ) {
            Word first = words.get(i);
            if (i > 0 && (first.sound != null || words.get(i - 1).sound != null)) out.append(' ');
            if (first.sound == null) {
                out.append(first.text);
                i++;
                continue;
            }
            StringBuilder kana = new StringBuilder();
            do kana.append(words.get(i).sound);
            while (++i < words.size() && words.get(i).sound != null && joins(words.get(i - 1), words.get(i)));
            boolean place = first.is("名詞-固有名詞-地域") && first.text.length() > 1;
            out.append(place ? Romanization.capital(latin(kana.toString())) : latin(kana.toString()));
        }
        return out.toString();
    }

    /** Digits in characters where something is counted, because those have readings: 3月 is "sangatsu". */
    private static String numbers(String line) {
        Matcher m = COUNTED.matcher(line);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            StringBuilder number = new StringBuilder();
            for (int i = 0, left = m.group().length() - 1; left >= 0; i++, left--) {
                int digit = m.group().charAt(i) - '0';
                if (digit > 1 || digit == 1 && left == 0) number.append("一二三四五六七八九".charAt(digit - 1));
                if (digit > 0 && left > 0) number.append("十百千".charAt(left - 1));
            }
            m.appendReplacement(out, number.length() == 0 ? "零" : number.toString());
        }
        return m.appendTail(out).toString();
    }

    /** Whether the second word is written together with the first, as an ending is. */
    private static boolean joins(Word a, Word b) {
        boolean verb = a.is("動詞", "形容詞", "助動詞");
        if (a.is("接頭詞") || a.is("名詞-数") && b.is("名詞-数") || b.is("名詞-接尾", "動詞-接尾", "形容詞-接尾")) return true;
        if (b.is("助動詞")) return verb && !b.form.matches("特殊・(ダ|デス)|文語・ベシ|形容詞.*");
        if (b.is("助詞-接続助詞")) return verb && b.text.matches("て|で|ば|ちゃ|じゃ|ながら|つつ|ても|でも");
        if (b.is("助詞-並立助詞")) return b.text.matches("たり|だり");
        return b.is("動詞-非自立", "形容詞-非自立") ? verb : b.text.matches("ん|[ーァィゥェォぁぃぅぇぉ].*");
    }

    /** A number and what it counts change each other: ichi and hon are "ippon", san and hyaku are "sanbyaku". */
    private static void count(Word number, Word counter) {
        if (number.sound == null || counter.sound == null || !number.is("名詞-数")) return;
        if (!counter.is("名詞-接尾-助数詞") && !counter.text.matches("[百千兆]")) return;
        String n = number.sound, c = counter.sound;
        int h = "ハヒフヘホ".indexOf(c.charAt(0));
        if (n.matches("イチ|ハチ|ジュー") && c.matches("[カキクケコサシスセソタチツテト].*") || n.matches("ロク|ヒャク") && c.matches("[カキクケコ].*")
                || n.matches("イチ|ハチ|ジュー|ロク|ヒャク") && h >= 0) {
            number.sound = n.substring(0, n.length() - 1) + "ッ";
            if (h >= 0) counter.sound = "パピプペポ".charAt(h) + c.substring(1);
        } else if (n.endsWith("ン") && h >= 0) {
            counter.sound = (counter.text.matches("[分歩発泊].*") ? "パピプペポ" : "バビブベボ").charAt(h) + c.substring(1);
        } else if (n.matches("サン|ナン") && counter.text.equals("千")) {
            counter.sound = "ゼン";
        } else if (counter.text.matches("時|時間") || n.equals("ヨン") && counter.text.matches("[人年]")) {
            number.sound = n.replace("ヨン", "ヨ").replace("ナナ", "シチ").replace("キュー", "ク");
        }
    }

    private static String latin(String kana) {
        StringBuilder out = new StringBuilder();
        char before = 0;
        for (int i = 0; i < kana.length(); ) {
            String next = i + 1 < kana.length() ? LATIN.get(kana.substring(i, i + 2)) : null;
            int length = next == null ? 1 : 2;
            char c = kana.charAt(i);
            if (next == null) next = LATIN.getOrDefault(String.valueOf(c), "");
            i += length;
            int vowel = out.length() == 0 ? -1 : "aiueo".indexOf(out.charAt(out.length() - 1));
            if (vowel >= 0 && (c == 'ー' || vowel == "ァ-ゥェォ".indexOf(c))) {
                out.setCharAt(out.length() - 1, "āīūēō".charAt(vowel));
            } else if (!next.isEmpty()) {
                if (before == 'ッ' && "aiueon".indexOf(next.charAt(0)) < 0) out.append(next.startsWith("ch") ? 't' : next.charAt(0));
                if (before == 'ン' && "aiueoy".indexOf(next.charAt(0)) >= 0) out.append('\'');
                out.append(next);
            }
            before = c;
        }
        return out.toString();
    }

    private static List<Word> words(String text) {
        char[] c = text.toCharArray();
        List<List<Word>> ends = new ArrayList<>();
        for (int i = 0; i <= c.length; i++) ends.add(new ArrayList<>());
        ends.get(0).add(new Word(0, 0, 0, null, null, 0));
        TokenInfoDictionary dictionary = TokenInfoDictionary.getInstance();
        UnknownDictionary unknown = UnknownDictionary.getInstance();
        CharacterDefinition kinds = CharacterDefinition.getInstance();
        TokenInfoFST fst = dictionary.getFST();
        FST.BytesReader in = fst.getBytesReader();
        FST.Arc<Long> first = fst.getFirstArc(new FST.Arc<>()), arc = new FST.Arc<>();
        IntsRef ids = new IntsRef();
        for (int start = 0; start < c.length; start++) {
            if (ends.get(start).isEmpty()) continue;
            boolean any = false;
            long found = 0;
            arc.copyFrom(first);
            try {
                for (int i = start; i < c.length && fst.findTargetArc(c[i], arc, arc, i == start, in) != null; i++) {
                    found += arc.output();
                    if (!arc.isFinal()) continue;
                    dictionary.lookupWordIds((int) (found + arc.nextFinalOutput()), ids);
                    add(ends, start, i + 1, ids, dictionary);
                    any = true;
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            if (any && !kinds.isInvoke(c[start])) continue;
            // It may be a word that isn't in there, such as a name. Then letters of one kind belong together.
            int end = start + (Character.isHighSurrogate(c[start]) && start + 1 < c.length ? 2 : 1);
            int kind = kinds.getCharacterClass(c[start]);
            if (kinds.isGroup(c[start])) while (end < c.length && kinds.getCharacterClass(c[end]) == kind) end++;
            unknown.lookupWordIds(kind, ids);
            add(ends, start, end, ids, unknown);
        }
        Word best = null;
        for (Word w : ends.get(c.length)) if (best == null || w.then(0) < best.then(0)) best = w;
        LinkedList<Word> out = new LinkedList<>();
        for (Word w = best; w != null && w.before != null; w = w.before) {
            w.text = text.substring(w.start, w.end);
            w.kind = w.dictionary.getPartOfSpeech(w.id);
            if (w.dictionary.getInflectionType(w.id) != null) w.form = w.dictionary.getInflectionType(w.id);
            w.sound = sound(w, c);
            out.addFirst(w);
        }
        return out;
    }

    private static void add(List<List<Word>> ends, int start, int end, IntsRef ids, Dictionary dictionary) {
        for (int i = 0; i < ids.length; i++) {
            int id = ids.ints[ids.offset + i], left = dictionary.getLeftId(id), least = 0;
            Word before = null;
            for (Word w : ends.get(start)) {
                int cost = w.then(left);
                if (before == null || cost < least) {
                    before = w;
                    least = cost;
                }
            }
            ends.get(end).add(new Word(start, end, id, dictionary, before, least + dictionary.getWordCost(id)));
        }
    }

    private static String sound(Word w, char[] line) {
        if (w.is("名詞-接尾") ? w.text.matches("[色物]") : !w.is("名詞-数") && SOUNDS.containsKey(w.text)) {
            return w.text.equals("色") ? "イロ" : w.text.equals("物") ? "モノ" : SOUNDS.get(w.text);
        }
        if (w.text.equals("う") && w.is("助動詞")) return "ー";
        StringBuilder kana = new StringBuilder();
        for (char c : w.text.toCharArray()) kana.append(c >= 'ぁ' && c <= 'ゖ' ? (char) (c + 0x60) : c);
        String kanaOnly = "[ァ-ヺー]+", spelled = kana.toString();
        boolean known = w.dictionary == TokenInfoDictionary.getInstance();
        if (w.text.matches(kanaOnly) || !known && spelled.matches(kanaOnly)) return spelled;
        String said = known ? w.dictionary.getPronunciation(w.id, line, w.start, w.end - w.start) : null;
        // The dictionary writes "chīsai", and only words from other languages have that ī.
        return said == null || !said.matches(kanaOnly) ? null : said.replaceAll("([イキギシジチニヒビピミリ])ー", "$1イ");
    }
}
