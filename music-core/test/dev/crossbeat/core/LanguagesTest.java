package dev.crossbeat.core;

import java.util.ArrayList;
import java.util.List;

public final class LanguagesTest extends Test {
    /** @param want the code for each line, with - for none */
    private static void are(String want, String... lines) {
        StringBuilder got = new StringBuilder();
        List<LyricsLine> song = new ArrayList<>();
        for (String l : lines) song.add(new LyricsLine(-1, l));
        for (String code : Languages.of(song)) got.append(' ').append(code == null ? "-" : code);
        eq(want, got.toString().trim());
    }

    public void lettersOfTheirOwnTellTheLanguage() {
        are("ko ko", "도시의 불빛을 세면서", "너와 나");
        are("el", "Μετράω τα φώτα της πόλης");
        are("he th ka hi ta", "אני סופר את אורות העיר", "ฉันนับแสงไฟในเมือง", "ცა და ვარსკვლავები", "आसमान के तारे गिनता हूँ", "நகரத்தின் விளக்குகள்");
    }

    public void aLineOfCharactersIsJapaneseInAJapaneseSong() {
        are("ja ja ja", "君の声を地図にして歩いた", "明日", "海");
        are("zh zh", "数着城市的灯火", "明日");
    }

    public void everydayWordsTellLanguagesThatShareTheirLetters() {
        are("en en", "Paper lanterns on the tide", "I'm counting all the lights with you");
        are("es es", "Contando las luces de la ciudad", "Te espero en la orilla");
        are("fr fr", "Je compte les lumières de la ville", "Reviens avec moi ce soir");
        are("de de", "Ich zähle die Lichter der Stadt", "Komm mit mir an den Fluss");
        are("pt pt", "Eu conto as luzes da cidade", "Não quero dormir sem você");
        are("ru ru", "Я считаю огни", "Ты ещё не спишь");
        are("uk uk", "Рахую вогні міста", "Ти ще не спиш і я з тобою");
        are("ar fa ur", "أعد أضواء المدينة في الليل", "من چراغ‌های شهر را می‌شمارم", "میں شہر کی روشنیاں گنتا ہوں");
    }

    public void theSongTellsWhatALineAloneDoesNot() {
        are("es es es es", "Contando las luces de la ciudad", "Te espero en la orilla", "Oh, oh, oh", "Luna");
        are("en en en en en en", "Paper lanterns on the tide", "I'm counting all the lights with you", "C'est la vie", "La la la", "Hold on to me", "Shine");
    }

    public void aSongCanHaveTwoLanguages() {
        are("ko en ko en", "도시의 불빛을 세면서", "Baby, don't let me go", "너와 나", "I will wait for you");
        are("es es en en", "Contando las luces de la ciudad", "Te espero en la orilla", "I'm waiting for you tonight", "Everybody dance with me now");
    }

    /** They share most of their everyday words. */
    public void serbianIsNotMacedonian() {
        are("-", "Шта да бројим без тебе");
        are("- - -", "Шта да бројим без тебе", "Имам само твој глас", "Чекам те до зоре");
        are("mk mk mk", "Што да бројам без тебе", "Имам само една светилка", "Те чекам до зори");
    }

    /** They're told from the languages they look like. */
    public void languagesThatMlKitCannotTranslateAreNone() {
        are("- -", "Kimi no koe wo chizu ni shite aruita", "Ashita wa umi made hashirou");
        are("- -", "Бројим светла ноћу", "Ти и ја смо сами");
        are("-", "ਸ਼ਹਿਰ ਦੀਆਂ ਬੱਤੀਆਂ");
        are("- - -", "", "♪ ♪", "La la la");
    }

    public void allOfThemByName() {
        List<Language> all = Languages.all();
        eq(59, all.size());
        eq("Afrikaans", all.get(0).name);
        eq("Welsh", all.get(58).name);
    }
}
