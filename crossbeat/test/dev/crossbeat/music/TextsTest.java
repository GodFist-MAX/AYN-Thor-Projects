package dev.crossbeat.music;

final class TextsTest extends Test {
    void times() {
        eq("0:00", Texts.time(0));
        eq("0:00", Texts.time(-5000));
        eq("0:09", Texts.time(9_999));
        eq("3:07", Texts.time(187_000));
        eq("59:59", Texts.time(3_599_000));
        eq("1:02:07", Texts.time(3_727_000));
    }

    void lists() {
        eq("Ines Varro · Glasshouse", Texts.join("Ines Varro", "", null, "Glasshouse"));
        eq("", Texts.join("", null));
        eq("", Texts.list());
        eq("1 sound", Texts.list("", "1 sound"));
        eq("2 likes and 1 sound", Texts.list("2 likes", "", "1 sound"));
        eq("2 likes, 3 favorites, and 1 sound", Texts.list("2 likes", "3 favorites", "1 sound"));
    }

    void searchFindsTheBeginningOfAnyWord() {
        String song = Texts.plain("Été (Slow Rain) by Zoë K.");
        yes(Texts.words(song, "ete"));
        yes(Texts.words(song, "slow zo"));
        yes(Texts.words(song, "rai"));
        no(Texts.words(song, "low"));
        no(Texts.words(song, "slow sun"));
        // "ab" inside a word doesn't hide the one that begins with it.
        yes(Texts.words("cab abbey", "ab"));
        yes(Texts.words(song, ""));
    }
}
