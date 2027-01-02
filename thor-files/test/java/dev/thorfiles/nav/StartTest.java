package dev.thorfiles.nav;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class StartTest {
    private static final String TEXT = "Grüße aus Łódź, 東京 and the coast";

    @Test
    public void readsTheUsualEncodings() {
        Check.same(TEXT, Start.of(TEXT.getBytes(StandardCharsets.UTF_8), true).text, "UTF-8");
        Check.same(TEXT, Start.of(("\uFEFF" + TEXT).getBytes(StandardCharsets.UTF_8), true).text, "UTF-8 with a mark");
        Check.same(TEXT, Start.of(("\uFEFF" + TEXT).getBytes(StandardCharsets.UTF_16LE), true).text, "UTF-16, small end first");
        Check.same(TEXT, Start.of(("\uFEFF" + TEXT).getBytes(StandardCharsets.UTF_16BE), true).text, "UTF-16, big end first");
        Check.same("Grüße – 5 €", Start.of("Grüße – 5 €".getBytes(Charset.forName("windows-1252")), true).text, "Windows");
        Check.same("", Start.of(new byte[0], true).text, "nothing");
    }

    /** A cut in the middle of a character is not a reason to take the text for something else. */
    @Test
    public void aCutDoesNotChangeTheEncoding() {
        byte[] all = TEXT.getBytes(StandardCharsets.UTF_8);
        for (int n = 0; n <= all.length; n++) {
            String s = Start.of(Arrays.copyOf(all, n), false).text;
            Check.that(TEXT.startsWith(s), "cut after " + n + " bytes: " + s);
            Check.that(s.getBytes(StandardCharsets.UTF_8).length > n - 4, "too little after " + n + " bytes");
        }
    }

    @Test
    public void knowsWhatIsNoText() {
        Check.same(null, Start.of(new byte[]{'P', 'K', 3, 4, 0, 0}, true), "a file with zero bytes");
        Check.that(Start.of(new byte[]{(byte) 0xFF, (byte) 0xFE, 'a', 0}, true) != null, "UTF-16 has zero bytes too");
    }
}
