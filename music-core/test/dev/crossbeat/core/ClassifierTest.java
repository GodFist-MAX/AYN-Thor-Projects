package dev.crossbeat.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class ClassifierTest extends Test {
    /** The words with a # are hashtags, and all of it is the caption, as in a share. */
    private static Category of(String caption) {
        return Classifier.classify(caption, TikTokStore.hashtags(caption), null);
    }

    private static void all(Category want, String... captions) {
        List<String> wrong = new ArrayList<>();
        for (String c : captions) if (of(c) != want) wrong.add(c + " is " + of(c));
        eq(Collections.emptyList(), wrong);
    }

    private static void tags(Category want, String... tags) {
        List<String> wrong = new ArrayList<>();
        for (String t : tags) {
            Category c = Classifier.classify(null, Collections.singletonList(t), null);
            if (c != want) wrong.add(t + " is " + c);
        }
        eq(Collections.emptyList(), wrong);
    }

    void withoutTextNothingIsClaimed() {
        eq(Category.UNKNOWN, Classifier.classify(null, null, null));
        eq(Category.UNKNOWN, Classifier.classify("", Collections.emptyList(), null));
        eq(Category.UNKNOWN, Classifier.classify(" \uD83D\uDE00 ", Arrays.asList("", "#"), true));
    }

    void dancing() {
        all(Category.DANCE, "My first dance video", "learning this choreography", "#dance", "new #dancechallenge", "#hiphopdance", "#shuffledance to a song", "Bailando con amigos",
                "#coreografia nova", "DANÇA comigo", "#dancinha", "la danse", "tanzen lernen", "#dans", "danser avec toi", "dancefloor", "#mybestdancemoves", "новый танец", "#танцы", "踊ってみた", "#ダンス", "신나는 댄스 챌린지", "#춤", "#舞蹈", "رقص");
        tags(Category.DANCE, "dancer", "DanceTok", "#dancers", "balletdancer", "bboy", "twerktok", "danza", "choreo");
    }

    void aiDancing() {
        all(Category.AI_DANCE, "AI dance", "This AI cat is dancing", "dancing cat #ai", "#aidance", "#aidancing", "#danceai", "#MyAIDance", "#DanceWithAI", "my dog's dance made with ai", "#dance #aigenerated", "#dance #madewithai",
                "AI生成ダンス", "#klingai #dance", "dance #viggle", "A.I. dancers", "danse générée par IA", "#dança #ia", "baile con inteligencia artificial", "댄스 #인공지능", "#dance #aivideo", "跳舞 人工智能");
        eq(Category.AI_DANCE, Classifier.classify("dance", null, true));
        eq(Category.DANCE, Classifier.classify("dance", null, false));
    }

    void songs() {
        all(Category.SONG, "my new song", "#newmusic", "singing in the car", "#cover", "#acousticcover of an old one", "lyrics in the comments", "#karaoke", "#音楽", "新曲です", "#노래", "ma nouvelle chanson",
                "#cancion", "canción nueva", "#música", "новая песня", "#rap", "guitar #songwriter");
        eq(Category.SONG, Classifier.classify("a song", null, true));
    }

    void everythingElse() {
        all(Category.OTHER, "my cat", "#food #recipe", "What a day!", "#fyp #foryou", "123");
    }

    void everydayWordsArentDancing() {
        tags(Category.OTHER, "abundance", "guidance", "careerguidance", "attendance", "goodriddance", "avoidance", "sundancefilm", "tendance", "tendances", "independance", "abondance", "bytedance",
                "mudança", "mudanza", "fidanzata", "krumpli", "clubgirl", "distanzen", "tanzania", "bailey", "baileesmith", "맞춤제작", "ตื่นเต้น", "danny", "scoreoftheday");
        all(Category.OTHER, "in abundance", "need some guidance", "perfect attendance", "eine Tendenz", "je suis dans la rue", "맞춤 케이크", "Bailey eats");
    }

    void everydayWordsArentAi() {
        tags(Category.DANCE, "thaidance", "dubaidance", "mumbaidancers", "shanghaidance", "balidance", "samuraidance", "bonsaidance", "haircutdance", "maidance", "THAIDANCE");
        all(Category.DANCE, "dance in Dubai", "ai se eu te pego dance", "dance avec j'ai", "Thai dance", "dança aí", "dance #thai", "dance #dubai", "dance #hawaii", "dance #senpai", "dance #aiden", "dance #aikido", "dance #aint",
                "dance #airport", "dance IAN", "dance SAID", "DANCE IN SHANGHAI", "dance, A. Ivanov");
    }

    void everydayWordsArentSongs() {
        tags(Category.OTHER, "songkran", "musically", "discover", "discovery", "covergirl", "recover", "trap", "giftwrapper", "masongreenwood", "歌舞伎町");
        all(Category.OTHER, "discover new places", "cover your ears", "to sin", "undercover", "the band is on my wrist");
    }
}
