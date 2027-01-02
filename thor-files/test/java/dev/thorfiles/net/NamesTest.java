package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException.Kind;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/** Names have to come back to the server exactly as they came from it, whatever is in them. */
public final class NamesTest {
    @Test
    public void whatComesInGoesOutUnchanged() {
        Random random = new Random(7);
        for (int i = 0; i < 20_000; i++) {
            byte[] b = new byte[random.nextInt(24)];
            random.nextBytes(b);
            // Mostly valid text with something odd in it here and there.
            if (i % 2 == 0) {
                byte[] text = "ä日😀 é".getBytes(StandardCharsets.UTF_8);
                for (int k = 0; k < b.length; k++) if (random.nextInt(8) > 0) b[k] = text[k % text.length];
            }
            same(b, Names.encode(Names.decode(b)), "the bytes");
            same(b, Names.encode(Names.unescape(Names.escape(Names.decode(b)))), "the bytes through an address");
        }
    }

    @Test
    public void whatIsNoUtf8() {
        same("ä日😀", Names.decode("ä日😀".getBytes(StandardCharsets.UTF_8)));
        // A short form that is too long, half of a pair, a number beyond Unicode, and a sign that breaks off.
        for (int[] bytes : new int[][] {{0xc0, 0xaf}, {0xe0, 0x80, 0xaf}, {0xed, 0xa0, 0x80}, {0xf4, 0x90, 0x80, 0x80}, {0xf0, 0x9f, 0x98}, {0xe4}}) {
            byte[] b = new byte[bytes.length];
            for (int i = 0; i < b.length; i++) b[i] = (byte) bytes[i];
            String name = Names.decode(b);
            same(b.length, name.length(), "one sign for each byte");
            that(!name.contains("/") && !Names.whole(name), "no slash, and not whole");
        }
        that(Names.whole("ä日😀") && Names.whole(""), "whole names");
        that(!Names.whole("\ud83d") && !Names.whole("a\udc80b"), "half of a pair");
    }

    @Test
    public void addresses() {
        same("/a%20b%25/%C3%A4%3F%23%5C%3B", Names.escape("/a b%/ä?#\\;"));
        same("a b%/ä", Names.unescape("a%20b%25%2F%c3%a4"));
        same("100%", Names.unescape("100%"));
        same("%4 %zz %", Names.unescape("%4 %zz %"));
        same("\udce4", Names.unescape("%E4"));
    }

    @Test
    public void olderCharacterSets() throws Exception {
        Charset old = Charset.forName("windows-1252");
        byte[] b = Names.encode("Grüße €", old);
        same(7, b.length, "one byte for each sign");
        same("Grüße €", Names.decode(b, 0, b.length, old));
        fails(Kind.BAD_NAME, () -> Names.encode("日本", old));
    }
}
