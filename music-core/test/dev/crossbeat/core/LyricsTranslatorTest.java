package dev.crossbeat.core;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/** The translator with a pretend engine. ML Kit itself needs a device. */
public final class LyricsTranslatorTest extends Test {
    private static final long DAY = AnswerCache.DAY;
    private static final String SPANISH = "Contando las luces de la ciudad\n\nTe espero en la orilla\nOh, oh, oh\nContando las luces de la ciudad";

    /** Translates "word" to "en:word", and keeps what it was asked for. */
    private static final class Pretend implements Engine {
        final List<String> asked = new ArrayList<>();
        final Map<String, Consumer<MusicException>> loading = new HashMap<>();
        final Map<String, Progress> progress = new HashMap<>();
        final Set<String> there = new HashSet<>();
        MusicException fails;
        Runnable onLine = () -> { };
        int open;

        @Override
        public long size(String language) {
            return language.length() * 1_000_000L;
        }

        @Override
        public void download(String language, Consumer<MusicException> done) {
            asked.add("download " + language);
            loading.put(language, done);
        }

        void finish(String language, MusicException problem) {
            if (problem == null) there.add(language);
            loading.remove(language).accept(problem);
        }

        @Override
        public void cancel(String language) {
            asked.add("cancel " + language);
        }

        @Override
        public void delete(String language) throws MusicException {
            asked.add("delete " + language);
            if (fails != null) throw fails;
            there.remove(language);
        }

        @Override
        public Map<String, Progress> downloads() {
            return progress;
        }

        @Override
        public Set<String> downloaded() {
            asked.add("downloaded");
            return there;
        }

        @Override
        public Session open(String from, String to) {
            asked.add(from + " to " + to);
            open++;
            return new Session() {
                @Override
                public String translate(String line) throws MusicException {
                    asked.add(line);
                    onLine.run();
                    if (fails != null) throw fails;
                    return line.startsWith("Oh") ? line.toUpperCase() + "!" : to + ":" + line;
                }

                @Override
                public void close() {
                    open--;
                }
            };
        }
    }

    private final Pretend engine = new Pretend();
    private long now = 1_800_000_000_000L;
    private LyricsTranslator translator;

    private LyricsTranslator start() {
        return translator = new LyricsTranslator(new Device(dir).install("com.example.music", "Music", "made-up"), engine, () -> now);
    }

    private static SongLyrics song(String text) {
        return SongLyrics.of(text, "Made up");
    }

    private LanguageModel model(String code) {
        for (LanguageModel m : translator.models()) if (m.code.equals(code)) return m;
        throw new AssertionError(code);
    }

    private void have(String... codes) {
        for (String code : codes) {
            translator.download(model(code));
            engine.finish(code, null);
        }
        engine.asked.clear();
    }

    private static String shown(List<LineExtra> extras) {
        StringBuilder out = new StringBuilder();
        for (LineExtra e : extras) out.append('[').append(e.translation).append('|').append(e.romanization).append(']');
        return out.toString();
    }

    private static String codes(List<LanguageModel> models) {
        StringBuilder out = new StringBuilder();
        for (LanguageModel m : models) out.append(m.code).append(' ');
        return out.toString().trim();
    }

    public void everyLineGetsItsTranslation() throws Exception {
        start();
        have("es");
        // A break has none, and neither has a line that says the same in both languages.
        eq("[en:Contando las luces de la ciudad|null][null|null][en:Te espero en la orilla|null][null|null][en:Contando las luces de la ciudad|null]",
                shown(translator.translate(song(SPANISH))));
        // The line that comes twice was translated once.
        eq("[es to en, Contando las luces de la ciudad, Te espero en la orilla, Oh, oh, oh]", engine.asked.toString());
        eq(0, engine.open);
    }

    public void keepsTheResultForAMonth() throws Exception {
        start();
        have("es");
        String first = shown(translator.translate(song(SPANISH)));
        engine.asked.clear();
        start();
        eq(first, shown(translator.translate(song(SPANISH))));
        eq("[]", engine.asked.toString());
        now += 31 * DAY;
        translator.translate(song(SPANISH));
        no(engine.asked.isEmpty());
        // Another target language is another result.
        have("fr");
        translator.setTarget("fr");
        yes(shown(translator.translate(song(SPANISH))).startsWith("[fr:Contando"));
    }

    public void withoutTheModelThereIsOnlyTheSound() throws Exception {
        start();
        SongLyrics korean = song("너와 나\nBaby, don't let me go");
        yes(translator.useful(korean));
        eq("ko", codes(translator.missing(korean)));
        eq("[null|Neowa na][null|null]", shown(translator.translate(korean)));
        eq("[]", engine.asked.toString());
        have("ko");
        eq("", codes(translator.missing(korean)));
        // The one without a translation wasn't kept.
        eq("[en:너와 나|Neowa na][null|null]", shown(translator.translate(korean)));
    }

    public void onlyWhatIsNeededIsMissing() throws Exception {
        start();
        SongLyrics spanish = song(SPANISH);
        eq("es", codes(translator.missing(spanish)));
        // Serbian can't be translated, so there's nothing to download for it.
        eq("", codes(translator.missing(song("Шта да бројим без тебе\nИмам само твој глас"))));
        translator.setTarget("de");
        eq("de es", codes(translator.missing(spanish)));
        eq(2_000_000L, translator.missing(spanish).get(0).sizeBytes);
        // From English there's nothing to download but the target.
        eq("de", codes(translator.missing(song("Paper lanterns on the tide\nI'm waiting for you"))));
        translator.setTarget("es");
        eq("", codes(translator.missing(spanish)));
    }

    public void theToggleIsForOtherLanguages() throws Exception {
        start();
        no(translator.useful(song("Paper lanterns on the tide\nI'm waiting for you")));
        no(translator.useful(song("La la la\n♪")));
        yes(translator.useful(song(SPANISH)));
        // Not a language that can be translated, but not everyone reads its letters.
        yes(translator.useful(song("Бројим светла ноћу")));
        translator.setTarget("es");
        no(translator.useful(song(SPANISH)));
        yes(translator.useful(song("Paper lanterns on the tide\nI'm waiting for you")));
        eq("[]", engine.asked.toString());
    }

    public void theTargetIsKept() throws Exception {
        eq("en", start().target());
        translator.setTarget("pt");
        eq("pt", start().target());
        fails(MusicException.INVALID, () -> translator.setTarget("tlh"));
        fails(MusicException.INVALID, () -> translator.setTarget(null));
        eq("pt", translator.target());
        Files.write(new File(dir, "com.example.music/translate/target").toPath(), utf8("../x"));
        eq("en", start().target());
    }

    public void aDownloadShowsHowFarItIs() throws Exception {
        start();
        eq(58, translator.models().size());
        eq(LanguageModel.State.MISSING, model("ja").state);
        translator.download(model("ja"));
        translator.download(model("ja"));
        eq("[download ja]", engine.asked.toString());
        eq(LanguageModel.State.DOWNLOADING, model("ja").state);
        eq(-1L, model("ja").doneBytes);
        engine.progress.put("ja", new Engine.Progress(700_000, false));
        eq(700_000L, model("ja").doneBytes);
        eq(null, model("ja").problem);
        engine.progress.put("ja", new Engine.Progress(700_000, true));
        eq(MusicException.OFFLINE, model("ja").problem.code);
        engine.finish("ja", null);
        eq(LanguageModel.State.READY, model("ja").state);
        eq(null, model("ja").problem);
        // Also for the next start of the app, without asking the engine.
        engine.asked.clear();
        start();
        eq(LanguageModel.State.READY, model("ja").state);
        eq("[]", engine.asked.toString());
    }

    public void aDownloadGoesOnAfterTheAppWasClosed() throws Exception {
        start();
        translator.download(model("ja"));
        engine.asked.clear();
        start();
        eq("[]", engine.asked.toString());
        eq(LanguageModel.State.DOWNLOADING, model("ja").state);
        eq("[download ja]", engine.asked.toString());
        engine.finish("ja", null);
        eq(LanguageModel.State.READY, model("ja").state);
    }

    public void aFailedDownloadSaysWhy() throws Exception {
        start();
        translator.download(model("ja"));
        engine.finish("ja", new MusicException(MusicException.STORAGE, "There isn't enough free space."));
        eq(LanguageModel.State.MISSING, model("ja").state);
        eq(MusicException.STORAGE, model("ja").problem.code);
        translator.download(model("ja"));
        eq(null, model("ja").problem);
    }

    public void aCancelledDownloadIsGone() throws Exception {
        start();
        translator.download(model("ja"));
        Consumer<MusicException> first = engine.loading.get("ja");
        translator.cancel(model("ja"));
        eq(LanguageModel.State.MISSING, model("ja").state);
        // It was nearly there, and came all the same.
        engine.there.add("ja");
        first.accept(null);
        eq(LanguageModel.State.MISSING, model("ja").state);
        eq("[]", engine.there.toString());
        // The end of a cancelled one says nothing about the one after it.
        translator.download(model("ja"));
        first.accept(new MusicException(MusicException.BAD_RESPONSE, "The language couldn't be downloaded."));
        eq(LanguageModel.State.DOWNLOADING, model("ja").state);
        engine.finish("ja", null);
        eq(LanguageModel.State.READY, model("ja").state);
    }

    public void modelsCanBeDeleted() throws Exception {
        start();
        have("es");
        translator.delete(model("es"));
        eq("[delete es]", engine.asked.toString());
        eq(LanguageModel.State.MISSING, model("es").state);
        have("es");
        engine.fails = new MusicException(MusicException.BAD_RESPONSE, "The language couldn't be deleted.");
        translator.delete(model("es"));
        eq(LanguageModel.State.READY, model("es").state);
        eq(MusicException.BAD_RESPONSE, model("es").problem.code);
    }

    public void aModelThatIsGoneCountsAsMissing() throws Exception {
        start();
        have("es");
        engine.there.clear();
        engine.fails = new MusicException(MusicException.BAD_RESPONSE, "The lyrics couldn't be translated.");
        eq("[null|null][null|null][null|null][null|null][null|null]", shown(translator.translate(song(SPANISH))));
        eq("es", codes(translator.missing(song(SPANISH))));
    }

    public void aModelThatComesInTheMeantimeCountsFromTheNextCallOn() throws Exception {
        start();
        have("ko");
        translator.download(model("es"));
        engine.onLine = () -> {
            if (engine.loading.containsKey("es")) engine.finish("es", null);
        };
        SongLyrics both = song("Te espero en la orilla de la ciudad\nContando las luces de la noche\n도시의 불빛을 세면서\n너와 나");
        yes(shown(translator.translate(both)).startsWith("[null|null][null|null][en:"));
        yes(shown(translator.translate(both)).startsWith("[en:Te espero"));
    }

    public void anotherFailureIsAnError() throws Exception {
        start();
        have("es");
        engine.fails = new MusicException(MusicException.TIMEOUT, "The translation took too long. Try again.");
        fails(MusicException.TIMEOUT, () -> translator.translate(song(SPANISH)));
        eq(0, engine.open);
        engine.fails = null;
        yes(shown(translator.translate(song(SPANISH))).startsWith("[en:Contando"));
    }

    public void stopsWhenItsThreadIsInterrupted() throws Exception {
        start();
        have("es");
        engine.onLine = () -> Thread.currentThread().interrupt();
        fails(MusicException.CANCELLED, () -> translator.translate(song(SPANISH)));
        yes(Thread.interrupted());
        eq("[es to en, Contando las luces de la ciudad]", engine.asked.toString());
        eq(0, engine.open);
    }

    public void theNextSongWaitsForItsTurnAndCanBeStoppedToo() throws Exception {
        start();
        have("es");
        CountDownLatch translating = new CountDownLatch(1), goOn = new CountDownLatch(1);
        engine.onLine = () -> {
            translating.countDown();
            try {
                goOn.await();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        };
        Thread first = new Thread(() -> {
            try {
                translator.translate(song(SPANISH));
            } catch (MusicException e) {
                throw new AssertionError(e);
            }
        });
        first.start();
        translating.await();
        List<String> second = Collections.synchronizedList(new ArrayList<>());
        Thread waiting = new Thread(() -> {
            try {
                translator.translate(song("Te espero en la orilla\nContando las luces de la ciudad"));
            } catch (MusicException e) {
                second.add(e.code + " " + Thread.currentThread().isInterrupted());
            }
        });
        waiting.start();
        waiting.interrupt();
        waiting.join();
        eq("[cancelled true]", second.toString());
        goOn.countDown();
        first.join();
        eq(0, engine.open);
    }

    public void aLineOfAnotherLanguageInTheSameSong() throws Exception {
        start();
        have("ko", "es");
        eq("[en:도시의 불빛을 세면서|Dosiui bulbicheul semyeonseo][null|null][en:너와 나|Neowa na][en:Te espero en la orilla de la ciudad|null]",
                shown(translator.translate(song("도시의 불빛을 세면서\nBaby, don't let me go\n너와 나\nTe espero en la orilla de la ciudad"))));
    }

    /** Many of its lines have no letter that tells them from Russian, which is written differently. */
    public void aSerbianSongIsSpelledTheSameInEveryLine() throws Exception {
        start();
        eq("[null|Čekam žute cvetove na hladnoj vodi][null|Čekam noćas kraj vode][null|Čekam žute cvetove hitro]",
                shown(translator.translate(song("Чекам жуте цветове на хладној води\nЧекам ноћас крај воде\nЧекам жуте цветове хитро"))));
        eq("[null|Chekam zhute tsvetove khitro]", shown(translator.translate(song("Чекам жуте цветове хитро"))));
        // Macedonian has some of the same letters, and its own language here.
        eq("[null|Noḱta e dolga, a jas te čekam]", shown(translator.translate(song("Ноќта е долга, а јас те чекам"))));
    }

    public void saysWhoTranslatesAndWhatGoesOut() throws Exception {
        start();
        eq("Translated by Google", translator.credit());
        yes(new File(core, "translate/assets/" + LyricsTranslator.CREDIT_IMAGE).isFile());
        // The README says the same about what Google gets.
        yes(text(new File(core, "README.md")).contains(translator.notice().substring(0, translator.notice().indexOf('\n'))));
    }
}
