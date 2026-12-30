package dev.crossbeat.music;

import dev.crossbeat.core.SongLyrics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The rows that a song's lines become, and which one is the current one. The lyrics are made up. */
final class VersesTest extends Test {
    private static final String LANTERNS = "[00:12.00]Paper lanterns on the tide\n[00:16.00]Somebody taught the moon to fold\n"
            + "[00:20.00]\n[00:30.00]Seven boats of candlelight\n[00:33.00]\n[00:35.00]None of them would do as told";

    private static Verses of(String text) {
        return new Verses(SongLyrics.of(text, "Paper Lanterns.lrc"));
    }

    private static List<Verses.Kind> kinds(Verses v) {
        List<Verses.Kind> out = new ArrayList<>();
        for (Verses.Verse x : v.all) out.add(x.kind);
        return out;
    }

    void onlyLongBreaksGetARow() {
        Verses v = of(LANTERNS);
        eq(Arrays.asList(Verses.Kind.REST, Verses.Kind.LINE, Verses.Kind.LINE, Verses.Kind.REST, Verses.Kind.LINE, Verses.Kind.LINE), kinds(v));
        eq(0L, v.all.get(0).start);
        eq(20_000L, v.all.get(3).start);
        // The rows still know which of the song's lines they are.
        eq(0, v.all.get(1).line);
        eq(3, v.all.get(4).line);
        eq(5, v.all.get(5).line);
        eq(-1, v.all.get(3).line);
    }

    void theCurrentRowFollowsTheTime() {
        Verses v = of(LANTERNS);
        eq(0, v.at(0));
        eq(0, v.at(11_999));
        eq(1, v.at(12_000));
        eq(2, v.at(19_999));
        eq(3, v.at(20_000));
        eq(4, v.at(30_000));
        // The short break after it isn't worth a row, so it stays.
        eq(4, v.at(34_999));
        eq(5, v.at(35_000));
        eq(5, v.at(3_600_000));
        eq(12_000L, v.until(0));
        eq(35_000L, v.until(4));
        eq(Long.MAX_VALUE, v.until(5));
    }

    void aSongCanBeginRightAway() {
        Verses v = of("[00:02.00]Good morning, kettle\n[00:05.00]Good morning, spoon");
        eq(Arrays.asList(Verses.Kind.LINE, Verses.Kind.LINE), kinds(v));
        eq(-1, v.at(1_999));
        eq(2_000L, v.until(-1));
        eq(0, v.at(2_000));
    }

    void linesOfTwoVoicesLightUpTogether() {
        Verses v = of("[00:01.00]Good morning, kettle\n[00:04.00]Are you coming down\n[00:04.00]Not before noon\n[00:09.00]Then I'll wait");
        eq(1, v.at(5_000));
        yes(v.together(1, 2));
        no(v.together(0, 1));
        no(v.together(-1, 0));
        eq(2, v.last(1));
        eq(9_000L, v.until(1));
        eq(9_000L, v.until(2));
        eq(3, v.at(9_000));
    }

    void aLineOfNotesIsABreak() {
        Verses v = of("[00:00.00]\u266A\n[00:06.00]Rain on the radio \u266A\n[00:09.00] \u266B \uD83C\uDFB5\n[00:15.00]Rain on the roof");
        eq(Arrays.asList(Verses.Kind.REST, Verses.Kind.LINE, Verses.Kind.REST, Verses.Kind.LINE), kinds(v));
    }

    void aBreakAtTheEndLeavesTheLastLine() {
        Verses v = of("[00:00.00]Goodnight, spoon\n[00:04.00]");
        eq(1, v.all.size());
        eq(0, v.at(60_000));
    }

    void aBreakFillsUp() {
        Verses v = of(LANTERNS);
        eq(0f, v.passed(3, 20_000));
        eq(0.5f, v.passed(3, 25_000));
        eq(1f, v.passed(3, 31_000));
    }

    void plainLyricsKeepTheirVersesApart() {
        Verses v = of("\nPaper lanterns on the tide\nSomebody taught the moon to fold\n\n\nSeven boats of candlelight\n");
        no(v.synced);
        eq(Arrays.asList(Verses.Kind.LINE, Verses.Kind.LINE, Verses.Kind.GAP, Verses.Kind.LINE), kinds(v));
        eq(-1, v.at(20_000));
        eq(Long.MAX_VALUE, v.until(-1));
        no(v.together(0, 1));
    }

    void movingByLinePassesTheBreaks() {
        Verses v = of(LANTERNS);
        eq(1, v.beside(-1, true));
        eq(4, v.beside(2, true));
        eq(2, v.beside(4, false));
        eq(-1, v.beside(1, false));
        eq(-1, v.beside(5, true));
    }

    void aSongWithoutLyricsHasNoRows() {
        eq(0, Verses.NONE.all.size());
        eq(-1, Verses.NONE.at(5_000));
        eq(Long.MAX_VALUE, Verses.NONE.until(-1));
    }
}
