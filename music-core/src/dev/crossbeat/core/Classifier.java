package dev.crossbeat.core;

import java.text.Normalizer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Tells songs, dancing, and AI dancing apart by the words in a caption and its hashtags. It knows the usual words
 * of several languages. A word it doesn't know, or none at all, never becomes a guess.
 */
public final class Classifier {
    // Each is looked for within a word, because hashtags run words together and many languages add endings or don't
    // put spaces between words. ^ and $ are the ends of the word. What follows as NOT_… is a part of another word.
    private static final Pattern DANCE = pattern("dance|dancing|danca|dancinha|danse|danza|choreo|choregraph|^coreo|coreograf|twerk"
            + "|^baile(?![ye])|^bailar|bailando|^(?:bboy(?:s|ing)?|bgirls?|krump(?:ing)?|ballett?|balletto|ballerin[ao]|ballare)$"
            + "|^(?:tanz(?:en|t|end)?|taniec|tanczyc?|joget|menari|tarian)$|танц|танец|رقص|नृत्य|डांस|เต้น"
            + "|踊|ダンス|댄스|^춤|춤추|舞蹈|跳舞|街舞|热舞|熱舞|广场舞|廣場舞");
    private static final Pattern NOT_DANCE = pattern("(?:ab[ou]n|gui|ten|atten|rid|avoi|accor|concor|discor|impe|re[od]un|depen|scen|inten|correspon|ca)dance"
            + "|(?:sun|byte|see)dance|mudan[cz]a|andan[cz]a|abbondanza|fidanza|ตื่นเต้น");
    private static final Pattern SONG = pattern("^song|songs?$|songwrit|songcover|music|musik|musique|muzyk|muzik|singer|singing|vocal|lyric|karaoke|remix|mashup"
            + "|acoustic|acapella|acappella|guitar|piano|soundtrack|kpop|jpop|cancion|cantante|cantando|cantora|chanson|canzon"
            + "|^(?:sings?|sang|sung|rappers?|cantar|cantare|chanter|singen|gesang|lagu|nyanyi|menyanyi|sark[ıi]|piosenka)$|песн|музык|певиц"
            + "|اغني|أغني|موسيق|गाना|संगीत|เพลง|歌|音楽|音乐|音樂|新曲|楽曲|作曲|노래|음악");
    private static final Pattern NOT_SONG = pattern("songkran|musically|musicly|歌舞伎");
    /** As a hashtag these say what a video is. In a sentence they are too common, or a word of another language. */
    private static final Pattern DANCE_TAG = pattern("^dans$"), SONG_TAG = pattern("^(?:covers?|rap|band|album|concert|dj|edm|techno|hiphop|lied)$");

    /** In small letters "ai" and "ia" are everyday words or endings in several languages, so capitals count. */
    private static final Pattern AI_CAPITALS = Pattern.compile("(?<![A-Za-z])(?:A\\.I\\.|IA(?![A-Za-z]))|(?<![A-Z])AI(?![A-Za-z]|\\.[A-Z])|(?<![A-Z])AI(?=[A-Z][a-z])");
    private static final Pattern AI_WORDS = pattern("\\bai (?:danc|choreo|generated|video|animat|made|creat|art\\b|music\\b|song|cover|filter|avatar|model|effect)|\\b(?:with|by|using|generative|gen) ai\\b"
            + "|artificial intelligence|inteligencia artificial|intelligence artificielle|intelligenza artificiale|kunstliche intelligenz|인공지능|人工智能|人工知能|искусственн\\S* интеллект");
    private static final Pattern AI_TAG = pattern("^ai(?![a-z])|(?<![a-z])ai$|^ia$|^ia(?:danc|video|generat)"
            + "|^ai(?:danc|choreo|gen|video|animat|art$|artist|artwork|music|song|cover|girl|model|filter|edit|creat|made|avatar|influencer|character|film|movie|trend|effect|clip|content)"
            + "|(?:dance|dancing|video|art|music|with|by|generative|gen|kling|hailuo|vidu|pixverse|runway|luma|viggle|pika|sora)ai$"
            + "|aigenerated|madewithai|aigc|artificialintelligence|inteligenciaartificial|intelligenceartificielle|intelligenzaartificiale|kunstlicheintelligenz|인공지능|人工智能|人工知能"
            + "|deepfake|viggle|^kling$|hailuo|pixverse|seedance");

    /** What a text says. SAID is that there is one at all. */
    private static final int SAID = 1, SONG_IN_IT = 2, DANCE_IN_IT = 4, AI_IN_IT = 8;
    /** Most captions share the same few words, and looking at one takes a while. */
    private static final Map<String, Integer> WORDS = new ConcurrentHashMap<>(), TAGS = new ConcurrentHashMap<>();
    private static final int MAX_KNOWN = 5000, MAX_LENGTH = 40;

    private Classifier() {
    }

    /**
     * AI dancing goes before dancing, and dancing before songs.
     *
     * @param caption  or null
     * @param hashtags with or without the #, or null
     * @param isAi     what an extension says about it, or null when nobody said
     */
    public static Category classify(String caption, List<String> hashtags, Boolean isAi) {
        String text = Words.plain(caption);
        int says = Boolean.TRUE.equals(isAi) ? AI_IN_IT : 0;
        if (!text.isEmpty()) {
            says |= SAID;
            if (AI_WORDS.matcher(text).find() || AI_CAPITALS.matcher(caption).find()) says |= AI_IN_IT;
            for (String word : text.split(" ")) says |= known(WORDS, word, Classifier::word);
        }
        if (hashtags != null) for (String hashtag : hashtags) says |= known(TAGS, hashtag, Classifier::tag);
        if ((says & DANCE_IN_IT) != 0) return (says & AI_IN_IT) != 0 ? Category.AI_DANCE : Category.DANCE;
        if ((says & SONG_IN_IT) != 0) return Category.SONG;
        return (says & SAID) != 0 ? Category.OTHER : Category.UNKNOWN;
    }

    private static int known(Map<String, Integer> words, String word, Function<String, Integer> look) {
        if (word.length() > MAX_LENGTH) return look.apply(word);
        if (words.size() >= MAX_KNOWN) words.clear();
        return words.computeIfAbsent(word, look);
    }

    private static int word(String word) {
        return (has(word, DANCE, NOT_DANCE) ? DANCE_IN_IT : 0) | (has(word, SONG, NOT_SONG) ? SONG_IN_IT : 0);
    }

    private static int tag(String hashtag) {
        String tag = Words.joined(hashtag);
        if (tag.isEmpty()) return 0;
        return SAID | word(tag) | (DANCE_TAG.matcher(tag).find() ? DANCE_IN_IT : 0) | (SONG_TAG.matcher(tag).find() ? SONG_IN_IT : 0)
                | (AI_TAG.matcher(tag).find() || AI_CAPITALS.matcher(hashtag).find() ? AI_IN_IT : 0);
    }

    private static boolean has(String word, Pattern yes, Pattern not) {
        return yes.matcher(word).find() && yes.matcher(not.matcher(word).replaceAll("·")).find();
    }

    /** Brings the letters to the form that {@link Words#plain} gives. */
    private static Pattern pattern(String regex) {
        return Pattern.compile(Normalizer.normalize(Normalizer.normalize(regex, Normalizer.Form.NFKD), Normalizer.Form.NFC));
    }
}
