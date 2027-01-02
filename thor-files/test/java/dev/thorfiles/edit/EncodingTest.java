package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;

public final class EncodingTest {
    private static final Encoding.Guess NO_GUESS = (b, n) -> null;

    static Load.Result load(byte[] b) throws IOException {
        return Load.load(new Bytes.InMemory(b), NO_GUESS, null, Stop.NEVER);
    }

    static byte[] save(Rope t, Encoding e) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Save.write(t, e, out, Stop.NEVER);
        Check.same((long) out.size(), Save.size(t, e, Stop.NEVER), "size that is told before");
        return out.toByteArray();
    }

    /** A text that the charset can hold, long enough for many parts. */
    private static String sample(Charset c, Random r) {
        String letters = "aZ 09{}\t\"äöüßéñ€ŁżжЩяΩλאבعربไทยかなカナ漢字한국\uD83D\uDE00𠮷";
        StringBuilder can = new StringBuilder();
        letters.codePoints().filter(p -> c.newEncoder().canEncode(new String(Character.toChars(p)))).forEach(can::appendCodePoint);
        int[] points = can.toString().codePoints().toArray();
        String[] ends = {"\n", "\r\n", "\r"};
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 9000; i++) {
            if (r.nextInt(30) == 0) b.append(ends[r.nextInt(3)]);
            else b.appendCodePoint(points[r.nextInt(points.length)]);
        }
        return b.toString();
    }

    @Test
    public void everyEncodingComesBackAsItWas() throws IOException {
        Random r = new Random(1);
        for (Encoding e : Encoding.choices()) {
            String s = sample(e.charset, r);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            b.write(e.mark);
            b.write(s.getBytes(e.charset));
            byte[] file = b.toByteArray();
            Load.Result got = Load.as(new Bytes.InMemory(file), e, false, null, Stop.NEVER);
            Check.same(s, got.text.toString(), e.label());
            Check.same(e, got.encoding, e.label() + " encoding");
            Check.same(Rope.breaks(s), got.text.breaks(), e.label() + " breaks");
            Check.same(0L, got.broken, e.label() + " broken");
            Check.that(Arrays.equals(file, save(got.text, e)), e.label() + " file is the same");
            // Cut and changed in many places, it still is what the charset itself would write.
            StringBuilder want = new StringBuilder(s);
            Rope t = got.text;
            for (int i = 0; i < 60; i++) {
                int from = TextDoc.snap(t, r.nextInt(t.length())), to = TextDoc.snap(t, Math.min(t.length(), from + r.nextInt(200)));
                want.replace(from, to, "q");
                t = t.replace(from, to, "q");
            }
            Check.same(want.toString(), t.toString(), e.label() + " changed");
            b.reset();
            b.write(e.mark);
            b.write(want.toString().getBytes(e.charset));
            Check.that(Arrays.equals(b.toByteArray(), save(t, e)), e.label() + " changed file");
        }
    }

    @Test
    public void marksAndUnicodeAreFound() throws IOException {
        String s = "Grüße\r\naus Köln\r\n";
        for (Encoding e : new Encoding[]{Encoding.UTF_8, Encoding.UTF_8_MARK, Encoding.UTF_16LE, Encoding.UTF_16BE,
                Encoding.named("UTF-32LE", true), Encoding.named("UTF-32BE", true), Encoding.named("UTF-16LE", false), Encoding.named("UTF-16BE", false)}) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            b.write(e.mark);
            b.write(s.getBytes(e.charset));
            Load.Result got = load(b.toByteArray());
            Check.same(e, got.encoding);
            Check.same(s, got.text.toString());
            Check.same(LineEnd.CRLF, got.end);
            Check.same(false, got.mixedEnds);
            Check.that(Arrays.equals(b.toByteArray(), save(got.text, got.encoding)), e.label());
        }
    }

    @Test
    public void brokenBytesStayWhatTheyAre() throws IOException {
        Random r = new Random(5);
        byte[] b = ("eins zwei drei ä ö ü ß € ".repeat(2000)).getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < 100; i++) b[r.nextInt(b.length)] = (byte) (0x80 + r.nextInt(0x80));
        Load.Result got = load(b);
        Check.same(Encoding.UTF_8, got.encoding);
        Check.that(got.broken > 50, "broken places are counted");
        Check.same(new String(b, StandardCharsets.UTF_8), got.text.toString());
        Check.that(Arrays.equals(b, save(got.text, got.encoding)), "the same file");
        Rope t = got.text.replace(3, 4, "X");
        b[3] = 'X';
        Check.that(Arrays.equals(b, save(t, got.encoding)), "only one byte is different");
    }

    @Test
    public void mostFilesWithZerosAreNoText() throws IOException {
        byte[] b = new byte[5000];
        new Random(2).nextBytes(b);
        Check.same(null, load(b));
        Check.same(null, load(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13, 'I', 'H', 'D', 'R', 0, 0}));
        Check.same("", load(new byte[0]).text.toString());
        Check.same("\u001B[1mbold\u001B[0m\n", load("\u001B[1mbold\u001B[0m\n".getBytes(StandardCharsets.US_ASCII)).text.toString());
    }

    @Test
    public void lateSpecialCharactersAreNoticed() throws IOException {
        byte[] b = ("plain ascii line\n".repeat(40_000) + "Übergröße für alle\n").getBytes(Charset.forName("windows-1252"));
        Load.Result got = load(b);
        Check.same("windows-1252", got.encoding.charset.name());
        Check.that(got.guessed, "guessed");
        Check.that(got.text.toString().endsWith("Übergröße für alle\n"), got.text.toString().substring(680_000));
    }

    @Test
    public void guessIsUsedForOldFiles() throws IOException {
        byte[] b = "Привет, мир\n".getBytes(Charset.forName("windows-1251"));
        Load.Result got = Load.load(new Bytes.InMemory(b), (x, n) -> "windows-1251", null, Stop.NEVER);
        Check.same("Привет, мир\n", got.text.toString());
        Check.that(got.guessed, "guessed");
    }

    @Test
    public void charactersWithoutAPlaceAreReported() throws IOException {
        Encoding latin = Encoding.named("ISO-8859-1", false);
        Rope t = Rope.of("abc".repeat(3000) + "ä\uD83D\uDE00z");
        Save.Unknown u = Check.fails(Save.Unknown.class, () -> Save.size(t, latin, Stop.NEVER));
        Check.same(9001, u.at);
        Check.same("\uD83D\uDE00", u.character);
        Check.same(9004L, Save.size(t.replace(9001, 9003, "ß"), latin, Stop.NEVER) + 1);
    }

    @Test
    public void pairsMayBeCutByParts() throws IOException {
        String s = "a\uD83D\uDE00".repeat(5000);
        Rope t = Rope.of(s).replace(0, 1, "").replace(1, 1, "");
        Check.that(Arrays.equals(t.toString().getBytes(StandardCharsets.UTF_8), save(t, Encoding.UTF_8)), "same bytes");
        Rope half = Rope.of("x\uD83D").replace(2, 2, "\uDE00y");
        Check.that(Arrays.equals("x\uD83D\uDE00y".getBytes(StandardCharsets.UTF_8), save(half, Encoding.UTF_8)), "joined");
        Check.that(Arrays.equals("x\uFFFDy".getBytes(StandardCharsets.UTF_8), save(Rope.of("x\uD83Dy"), Encoding.UTF_8)), "half a pair");
    }

    @Test
    public void lineEnds() throws IOException {
        Load.Result mixed = load("a\r\nb\r\nc\nd\re".getBytes(StandardCharsets.US_ASCII));
        Check.same(LineEnd.CRLF, mixed.end);
        Check.that(mixed.mixedEnds, "mixed");
        for (LineEnd e : LineEnd.values()) {
            Rope t = TextDoc.toEnds(mixed.text, e).apply(mixed.text);
            Check.same("a" + e.text + "b" + e.text + "c" + e.text + "d" + e.text + "e", t.toString());
            Check.same("x" + e.text + "y" + e.text + e.text + "z", e.in("x\r\ny\n\rz"));
        }
        // A \r\n that lies across two parts.
        String s = "x".repeat(Original.PART - 1) + "\r\n" + "y".repeat(100) + "\n";
        Load.Result got = load(s.getBytes(StandardCharsets.US_ASCII));
        Check.same(2, got.text.breaks());
        Check.same("x".repeat(Original.PART - 1) + "\n" + "y".repeat(100) + "\n", TextDoc.toEnds(got.text, LineEnd.LF).apply(got.text).toString());
    }
}
