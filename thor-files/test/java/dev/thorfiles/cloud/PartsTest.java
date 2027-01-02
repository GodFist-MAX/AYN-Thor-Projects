package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceContract;

import java.io.IOException;
import java.io.StringReader;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** The small parts: JSON, checksums, names and addresses. */
public class PartsTest {
    @Test
    public void readsJson() throws Exception {
        Json j = Json.parse(" {\"a\": [1, -2.5e3, \"12\", true, false, null, {}], \"b\": {\"c\": \"\\u00fc\\n\\\"\\\\\\/\\ud83c\\udfae\"}, \"big\": 18446744073709551615, \"no\": null} ");
        Check.same(7, j.at("a").list().size());
        Check.same(1L, j.at("a").list().get(0).number(0));
        Check.same(-2500L, j.at("a").list().get(1).number(0));
        Check.same(12L, j.at("a").list().get(2).number(0));
        Check.same("ü\n\"\\/🎮", j.at("b").text("c"));
        Check.same("18446744073709551615", j.text("big"));
        Check.same(-1L, j.number("big", -1));
        Check.that(!j.has("no") && !j.has("none") && j.has("a") && !j.yes("a"), "what is there");
        Check.same("", j.at("x").at("y").text("z"));
        Check.same(0, j.at("x").list().size());
        Check.same("{\"a\":1,\"b\":[\"\\u00fc\\ud83c\\udfae\",null,true],\"c\":{}}",
                Json.writeAscii(Json.of("a", 1, "b", Arrays.asList("ü🎮", null, true), "c", Json.of(), "d", null)));
        Check.same(Json.write(j), Json.write(Json.parse(Json.write(j))));
    }

    @Test
    public void refusesWhatIsntJson() throws Exception {
        for (String s : new String[] {"", "{", "[1,", "[1,]", "{\"a\"}", "{\"a\":1,}", "{a:1}", "'a'", "01", "1.", "-", "+1", "1e", "tru", "truee", "nul", "\"a", "\"\\x\"", "\"\\u12g4\"",
                "\"a\nb\"", "{} {}", "[1 2]", "<html></html>", "[" .repeat(5000), "{\"a\":".repeat(5000)}) {
            Check.fails(IOException.class, () -> Json.parse(s));
        }
    }

    @Test
    public void handsOverALongListBitByBit() throws Exception {
        StringBuilder b = new StringBuilder("{\"result\":0,\"metadata\":{\"name\":\"x\",\"contents\":[");
        for (int n = 0; n < 20_000; n++) b.append(n == 0 ? "" : ",").append("{\"name\":\"file ").append(n).append("\",\"contents\":[1]}");
        List<String> names = new ArrayList<>();
        Json all = Json.parse(new StringReader(b.append("]}}").toString()), "contents", j -> names.add(j.text("name")));
        Check.same(20_000, names.size());
        Check.same("file 19999", names.get(19_999));
        Check.same(0, all.at("metadata").at("contents").list().size(), "and doesn't keep it");
    }

    /** From Microsoft's page on the algorithm and its own test values. */
    @Test
    public void addsUpLikeOneDrive() throws Exception {
        String[][] all = {{"", "AAAAAAAAAAAAAAAAAAAAAAAAAAA="}, {"Sg==", "SgAAAAAAAAAAAAAAAQAAAAAAAAA="}, {"T6LYJIfDh81JrAK309H2JMJTXis=", "zBTHrspn3mEcohlJdIUAbjGNaNg="},
                {"NbYXsp5/K6mR+NmHwExjvWeWDJFnXTKWVlzYHoesp2E=", "wjuAuWDiq04qDt1R8hHWDDcwVoQ="},
                {"zz+Q4zi6wh0fCJUFU9yUOqEVxlIA93gybXHOtXIPwQQ44pW4fyh6BRgc1bOneRuSWp85hwlTJl8=", "+3Ef4D6yuoC8J+rbFqU1cegverE="}};
        for (String[] a : all) {
            byte[] data = Base64.getDecoder().decode(a[0]);
            MessageDigest d = Sum.digest(Sum.QUICK_XOR);
            Check.same(a[1], Base64.getEncoder().encodeToString(d.digest(data)));
            for (byte x : data) d.update(x);
            Check.that(Sum.ofBase64(Sum.QUICK_XOR, a[1]).fits(d), "byte by byte");
        }
        byte[] big = SourceContract.bytes(1_000_003, 3);
        MessageDigest d = Sum.digest(Sum.QUICK_XOR);
        for (int at = 0; at < big.length; at += 777) d.update(big, at, Math.min(777, big.length - at));
        Check.same(Sum.digest(Sum.QUICK_XOR).digest(big), d.digest());
    }

    /** The SHA-256 of the SHA-256s of its blocks of 4 MB, put one after another. */
    @Test
    public void addsUpLikeDropbox() throws Exception {
        for (int length : new int[] {0, 1, (4 << 20) - 1, 4 << 20, (4 << 20) + 1, 9_000_000}) {
            byte[] data = SourceContract.bytes(length, 1);
            MessageDigest all = MessageDigest.getInstance("SHA-256");
            for (int at = 0; at < length; at += 4 << 20) all.update(MessageDigest.getInstance("SHA-256").digest(Arrays.copyOfRange(data, at, Math.min(length, at + (4 << 20)))));
            MessageDigest d = Sum.digest(Sum.BLOCKS);
            for (int at = 0; at < length; at += 1_000_000) d.update(data, at, Math.min(1_000_000, length - at));
            Check.same(all.digest(), d.digest(), length + " bytes");
        }
    }

    @Test
    public void showsEveryName() throws Exception {
        for (String s : new String[] {"a/b", "", ".", "..", "a\nb\tc", "\u007f", "//", "normal.txt", "日本", ".hidden"}) {
            String shown = Names.shown(s);
            Check.that(!shown.isEmpty() && shown.indexOf('/') < 0 && !shown.equals(".") && !shown.equals("..") && shown.chars().noneMatch(c -> c < 32 || c == 127), shown);
            Check.same(s, Names.plain(shown, true));
            Check.same(!shown.equals(s), Names.strange(shown, true));
            // Where a name can't have these signs, they are what they look like.
            boolean line = s.chars().anyMatch(c -> c < 32 || c == 127);
            Check.same(line ? s : shown, Names.plain(shown, false));
            Check.same(line, Names.strange(shown, false));
        }
    }

    @Test
    public void marksItemsOfTheSameName() throws Exception {
        String id = "1a2B3c4D5e_-xY";
        Check.same("report [5e_-xY].pdf", Names.marked("report.pdf", false, id, 6));
        Check.same("a [e_-xY].tar.gz", Names.marked("a.tar.gz", false, id, 5));
        Check.same("v1.2 [5e_-xY]", Names.marked("v1.2", true, id, 6));
        Check.same("README [5e_-xY]", Names.marked("README", false, id, 6));
        Check.same(".hidden [5e_-xY]", Names.marked(".hidden", false, id, 6));
        Check.same("ends. [5e_-xY]", Names.marked("ends.", false, id, 6));
        for (String name : new String[] {"report.pdf", "a.tar.gz", "README", ".hidden", "a [b].txt", "x.y.z"}) {
            Check.same(Arrays.asList(name, "5e_-xY"), Arrays.asList(Names.unmarked(Names.marked(name, false, id, 6))), name);
        }
        for (String name : new String[] {"report.pdf", "a [b].pdf", "[5e_-xY].pdf", "a [5e_-xY", "a[5e_-xY].pdf"}) Check.same(null, Names.unmarked(name));
    }

    @Test
    public void putsAddressesTogether() throws Exception {
        Check.same("https://x.example/a?b=c%20d%2Be%26%3D%C3%BC~%2A&f=1", Request.url("https://x.example/a", "b", "c d+e&=ü~*", "none", null, "f", 1));
        Check.same("https://x.example/a?b=1&c=2", Request.url("https://x.example/a?b=1", "c", 2));
        Check.same("https://x.example/a", Request.url("https://x.example/a", "c", null));
        Check.same("x.example", Request.host("https://X.example/a@b"));
        Check.same("x.example", Request.host("https://x.example:443/"));
        for (String s : new String[] {"http://x.example/", "https://x.example@evil.example/", "ftp://x.example", ""}) Check.same("", Request.host(s), s);
    }
}
