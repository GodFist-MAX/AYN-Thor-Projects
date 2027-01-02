package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Random;

/** A text inside files. */
public class TextSearchTest {
    private static final Charset WINDOWS = Charset.forName("windows-1252");

    private final Place place = new Place("text");

    private String find(String text, byte[] file) throws Exception {
        Search.Find f = new TextSearch(text).in(place.file("/f", file), "/f", Stop.NEVER);
        return f == null ? null : f.toString();
    }

    private String find(String text, String file) throws Exception {
        return find(text, file.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] join(int[] sign, byte[] text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int b : sign) out.write(b);
        out.write(text, 0, text.length);
        return out.toByteArray();
    }

    @Test
    public void encodings() throws Exception {
        String text = "Zeile 1\r\nViele Grüße aus Köln – 5 € 😀\r\nEnde", want = "2: Viele [Grüße aus Köln] – 5 € 😀", q = "GRUSSE aus koln";
        Check.same(want, find(q, text));
        Check.same(want, find(q, join(new int[]{0xef, 0xbb, 0xbf}, text.getBytes(StandardCharsets.UTF_8))));
        Check.same(want, find(q, text.getBytes(StandardCharsets.UTF_16LE)));
        Check.same(want, find(q, text.getBytes(StandardCharsets.UTF_16BE)));
        Check.same(want, find(q, join(new int[]{0xff, 0xfe}, text.getBytes(StandardCharsets.UTF_16LE))));
        Check.same(want, find(q, join(new int[]{0xfe, 0xff}, text.getBytes(StandardCharsets.UTF_16BE))));
        Check.same(want.replace(" 😀", ""), find(q, text.replace(" 😀", "").getBytes(WINDOWS)));
        Check.same("2: Viele Grüße aus Köln – 5 € [😀]", find("😀", text));
        Check.same("2: Viele Grüße aus Köln [–] 5 €", find("-", text.replace(" 😀", "").getBytes(WINDOWS)));
        Check.same("2: Viele Grüße aus Köln – 5 [€]", find("€", text.replace(" 😀", "").getBytes(WINDOWS)));
        Check.same("1: [Привет]", find("привет", join(new int[]{0xff, 0xfe}, "Привет".getBytes(StandardCharsets.UTF_16LE))));
        Check.same("1: 日本[語]", find("語", "日本語"));
        // All letters that the encoding of Windows has.
        StringBuilder all = new StringBuilder("a");
        for (int i = 0x80; i < 0x100; i++) if (Character.isLetterOrDigit(new String(new byte[]{(byte) i}, WINDOWS).charAt(0))) all.append(new String(new byte[]{(byte) i}, WINDOWS));
        for (int i = 1; i < all.length(); i++) Check.that(find("." + all.charAt(i), (" ." + all.charAt(i) + " ").getBytes(WINDOWS)) != null, "" + all.charAt(i));
    }

    @Test
    public void whatIsNoText() throws Exception {
        byte[] binary = "some text in a program".getBytes(StandardCharsets.UTF_8);
        binary[4] = 0;
        Check.same(null, find("text", binary));
        Check.same(null, find("text", ""));
        Check.same(null, find("text", "tex"));
        Check.same(null, find("a", new byte[100]));
        byte[] photo = new byte[20_000];
        new Random(1).nextBytes(photo);
        photo[5000] = 'X';
        Check.same(null, find("x", photo));
        // One wrong byte in the middle doesn't make a text something else.
        byte[] one = "a caf\u00e9 \u00e9 text".getBytes(StandardCharsets.UTF_8);
        one[5] = (byte) 0xff;
        Check.same("1: a cafÿ© é [text]", find("TEXT", one));
    }

    @Test
    public void linesAndWhatIsAround() throws Exception {
        for (String end : new String[]{"\n", "\r\n", "\r"}) {
            Check.same("3: [three] is here", find("three", "one" + end + "two" + end + "  three is here" + end + "four"));
            Check.same("2: a [long word] ends", find("long word", "one" + end + "a long" + end + "\tword ends" + end).replaceAll("long +word", "long word"));
            Check.same("4: [x]", find("x", end + end + end + "x"));
        }
        String a = String.join(" ", Collections.nCopies(3000, "word")), b = String.join("", Collections.nCopies(500, "z"));
        String f = find("needle", a + " needle " + b + "\nnext");
        Check.that(f.startsWith("1: …") && f.endsWith("z…") && f.contains(" [needle] z"), f);
        Check.that(f.length() > 180 && f.length() < 230, f.length() + ": " + f);
        Check.same("1: a [Cafe\u0301] b", find("café", "a Cafe\u0301 b"));
        Check.same("1: Stra[ß]e", find("ss", "Straße"));
        Check.same("1: gro[ß]", find("s", "groß"));
        Check.same("1: gr[oß]", find("os", "groß"));
        Check.same("1: 😀[x]😀", find("x", "😀x😀"));
        String many = String.join("", Collections.nCopies(400, "😀"));
        f = find("x", many + "x" + many);
        Check.same(f, new String(f.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8), "no half letter");
    }

    /** Wherever a piece ends, in the middle of a letter or of the text, nothing is missed. */
    @Test
    public void inPieces() throws Exception {
        Random random = new Random(4);
        String[] letters = {"a", "b", "A", "é", "e\u0301", "ß", "s", " ", "  ", "\n", "\r\n", "\t", "–", "日", "😀", "ab", "."};
        int found = 0;
        for (int i = 0; i < 30_000; i++) {
            StringBuilder file = new StringBuilder(), what = new StringBuilder();
            for (int n = random.nextInt(40); n > 0; n--) file.append(letters[random.nextInt(letters.length)]);
            for (int n = 1 + random.nextInt(4); n > 0; n--) what.append(letters[random.nextInt(letters.length)]);
            String t = file.toString(), q = TextSearch.plain(what.toString());
            if (q.isEmpty()) continue;
            boolean wide = random.nextInt(4) == 0;
            byte[] bytes = wide ? join(new int[]{0xff, 0xfe}, t.getBytes(StandardCharsets.UTF_16LE)) : t.getBytes(StandardCharsets.UTF_8);
            Search.Find f = new TextSearch(what.toString(), 4 + random.nextInt(12)).in(place.file("/f", bytes), "/f", Stop.NEVER);
            String say = "\"" + what + "\" in \"" + t + "\"";
            Check.same(TextSearch.plain(t).contains(q), f != null, say);
            if (f == null) continue;
            found++;
            Check.that(TextSearch.plain(f.text.substring(f.from, f.to)).contains(q), say + ": " + f);
            Check.that(!TextSearch.plain(f.text.substring(Math.min(f.to, f.from + 2), f.to)).contains(q) || q.length() == 1, say + " marks no more than it has to: " + f);
            int end = 1;
            while (!TextSearch.plain(t.substring(0, end)).contains(q)) end++;
            int start = end - 1;
            while (!TextSearch.plain(t.substring(start, end)).contains(q)) start--;
            Check.same(t.substring(0, start).replace("\r\n", "\n").chars().filter(c -> c == '\n').count() + 1, (long) f.line, say + ": " + f);
        }
        Check.that(found > 5000, found + " found");
    }

    @Test
    public void bigFiles() throws Exception {
        byte[] line = "A line of a log that goes on and on, number 12345\n".getBytes(StandardCharsets.UTF_8);
        long size = 300_000_000;
        byte[] last = "the needle".getBytes(StandardCharsets.UTF_8);
        place.file("/big", size, 5, p -> p >= size - last.length ? last[(int) (p - size + last.length)] : line[(int) (p % line.length)]);
        long began = System.nanoTime();
        Search.Find f = new TextSearch("needle").in(place, "/big", Stop.NEVER);
        Check.same((int) ((size - last.length) / line.length) + 1, f.line);
        Check.that(f.text.endsWith("the needle"), f.toString());
        System.out.println("  " + size / 1_000_000 + " MB in " + (System.nanoTime() - began) / 1_000_000 + " ms");

        StopSwitch stop = new StopSwitch();
        long[] stopped = {0};
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            stopped[0] = System.nanoTime();
            stop.stop();
        });
        t.start();
        Check.fails(StoppedException.class, () -> new TextSearch("nothing").in(place, "/big", stop));
        long ms = (System.nanoTime() - stopped[0]) / 1_000_000;
        Check.that(ms < 100, "it stopped after " + ms + " ms");
    }

    @Test
    public void typedOn() {
        TextSearch ca = new TextSearch("ca"), cat = new TextSearch(" Cát "), a = new TextSearch("a");
        Check.that(cat.contains(ca) && cat.contains(a) && !ca.contains(cat) && !new TextSearch("dog").contains(ca), "which file can't have it");
        Check.same("a b c", TextSearch.plain(" A\t\tb \n c "));
        Check.same("", TextSearch.plain(" \n\u00a0 "));
    }
}
