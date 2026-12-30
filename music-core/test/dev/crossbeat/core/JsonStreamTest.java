package dev.crossbeat.core;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

final class JsonStreamTest extends Test {
    private static JsonStream json(byte[] data) throws IOException {
        return new JsonStream(new ByteArrayInputStream(data));
    }

    private static boolean valid(String text) throws IOException {
        JsonStream j = json(utf8(text));
        try {
            j.skip();
            j.end();
            return true;
        } catch (JsonStream.Malformed e) {
            return false;
        }
    }

    void takesWhatIsJson() throws Exception {
        for (String s : new String[]{"{}", "[]", " [ ] ", "0", "-1.5e+10", "1E5", "\"\"", "true", "false", "null", "[1,2,[3,{\"a\":[]}],\"x\"]",
                "{\"a\":1,\"b\":{\"c\":null}}", "\"\\\"\\\\\\/\\b\\f\\n\\r\\t\\u00e9\"", "\r\n\t{\"a\" : \"b\"}\n", "{\"\":\"\"}"}) yes(valid(s));
    }

    void refusesWhatIsnt() throws Exception {
        for (String s : new String[]{"", " ", "{", "[", "]", "}", "[1,]", "[,1]", "{\"a\"}", "{\"a\":}", "{\"a\":1,}", "{a:1}", "{'a':1}", "[1 2]", "{\"a\":1 \"b\":2}",
                "tru", "nul", "NaN", "01x", "1.", "-", ".5", "1e", "\"open", "\"\\x\"", "\"\\u12g4\"", "{} {}", "[] x", "{\"a\":1]", "[1}", "undefined", "/* c */ {}"}) no(valid(s));
    }

    void readsKeysAndTexts() throws Exception {
        JsonStream j = json(utf8("{\"k\\u00e9y\":\"v\\ud83c\\udfb5\",\"long\":\"123456\",\"list\":[\"a\",{\"b\":1},3],\"end\":\"x\"}"));
        eq((int) '{', j.peek());
        j.open();
        eq("kéy", j.nextKey(10));
        eq("v\uD83C\uDFB5", j.text(10));
        eq("lo", j.nextKey(2));
        eq(null, j.text(5));
        eq("list", j.nextKey(10));
        j.open();
        yes(j.nextItem());
        eq("a", j.text(5));
        yes(j.nextItem());
        j.skip();
        yes(j.nextItem());
        j.skip();
        no(j.nextItem());
        eq("end", j.nextKey(10));
        eq("x", j.text(5));
        eq(null, j.nextKey(10));
        j.end();
    }

    void readsUtf8AndMarksWhatIsBroken() throws Exception {
        eq("aé歌\uD83C\uDFB5", json(utf8("\"aé歌\uD83C\uDFB5\"")).text(20));
        eq("a\uFFFDb", json(new byte[]{'"', 'a', (byte) 0xff, 'b', '"'}).text(20));
        eq("\uFFFDb", json(new byte[]{'"', (byte) 0xe6, 'b', '"'}).text(20));
        // An overlong slash and half of a surrogate pair aren't characters.
        eq("\uFFFD\uFFFD", json(new byte[]{'"', (byte) 0xc0, (byte) 0xaf, '"'}).text(20));
        eq("\uFFFD", json(new byte[]{'"', (byte) 0xed, (byte) 0xa0, (byte) 0x80, '"'}).text(20));
        eq("x", json(new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf, '"', 'x', '"'}).text(20));
    }

    void nestingHasALimit() throws Exception {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < JsonStream.MAX_DEPTH; i++) deep.append('[');
        StringBuilder closed = new StringBuilder(deep);
        for (int i = 0; i < JsonStream.MAX_DEPTH; i++) closed.append(']');
        yes(valid(closed.toString()));
        no(valid("[" + closed + "]"));
        for (int i = 0; i < 200_000; i++) deep.append("[{\"a\":");
        no(valid(deep.toString()));
    }

    void readsInPiecesOfAnySize() throws Exception {
        byte[] data = fixture("tiktok-current.json");
        InputStream slow = new FilterInputStream(new ByteArrayInputStream(data)) {
            private int n;

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return super.read(b, off, Math.min(len, 1 + n++ % 3));
            }
        };
        JsonStream j = new JsonStream(slow);
        j.skip();
        j.end();
    }
}
