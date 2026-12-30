package dev.crossbeat.core;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Reading lyrics from a text, and which line is sung when. The lyrics in all tests are made up. */
final class LrcTest extends Test {
    /** The lines as "start text", with a bar between them. */
    static String lines(List<LyricsLine> lines) {
        List<String> out = new ArrayList<>();
        for (LyricsLine l : lines) out.add((l.startMs + " " + l.text).trim());
        return String.join("|", out);
    }

    private static String lines(String text) {
        return lines(Lrc.lines(text));
    }

    void timesComeInManyForms() {
        eq("500 Paper boats|61230 go by|62003 slowly|63040 now|6000000 The end",
                lines("[00:00.5]Paper boats\r\n[01:01.23] go by \r[1:2.003]slowly\n[01:03:04]now\u2028[100:00]The end"));
        // Players sort them, so files often have a chorus with all of its times in one place.
        eq("1000 Row|2000 Rest|5000 Row|9000 Row", lines("[00:01.00][00:09.00] [00:05.00]Row\n[00:02.00]Rest"));
        // Word by word, as karaoke players have it.
        eq("1000 Paper boats go by|4000 slowly", lines("[00:01.00] <00:01.00> Paper <00:01.50> boats <00:02.00> go by\n[00:04.00]slowly"));
        eq("1000 Paper boats", lines("\ufeff[00:01.00]Paper [00:01.50]boats"));
    }

    void whatAFileSaysAboutItselfIsNoLine() {
        String head = "[ti:Paper Boats]\n[ar:The Samples]\n[by: someone]\n[length: 03:01]\n[#: a remark]\n";
        eq("1000 One|2000 Two", lines(head + "[00:01.00]One\n[00:02.00]Two\nA line without a time"));
        eq("-1 One|-1|-1 [Chorus: Ann]|-1 Two", lines(head + "\nOne\n\n\n[Chorus: Ann]\n Two \n\n"));
        eq("", lines(head));
        eq("", lines("[00:01.00]\n[00:02.00] "));
        eq("", lines(" \n\t\n"));
        eq("", lines((String) null));
    }

    void anOffsetMovesTheWholeFile() {
        eq("500 One|1500 Two", lines("[offset:+500]\n[00:01.00]One\n[00:02.00]Two"));
        eq("1250 One|2250 Two", lines("[00:01.00]One\n[00:02.00]Two\n[Offset: -250]"));
        eq("0 One|1000 Two", lines("[offset:1000]\n[00:00.50]One\n[00:02.00]Two"));
        eq("1000 One|2000 Two", lines("[offset:soon]\n[00:01.00]One\n[00:02.00]Two"));
    }

    void breaksStayAndEqualTimesAreNoTimes() {
        eq("1000 One|2000|5000 Two", lines("[00:01.00]One\n[00:02.00]\n[00:05.00]Two"));
        // Some tools write this when they don't know any.
        eq("-1 One|-1 Two", lines("[00:00.00]One\n[00:00.00]Two"));
        no(Lrc.isSynced("[00:00.00]One\n[00:00.00]Two"));
        yes(Lrc.isSynced("[00:00.00]One"));
        no(Lrc.isSynced("One\nTwo"));
        no(Lrc.isSynced(null));
    }

    void oversizedTextsAreCut() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Lrc.MAX_LINES + 50; i++) b.append("[00:01.00]").append("[00:02.00]".repeat(i % 3)).append("La\n");
        eq(Lrc.MAX_LINES, Lrc.lines(b.toString()).size());
        eq(Lrc.MAX_LINES, Lrc.lines("La\n".repeat(Lrc.MAX_LINES + 50)).size());
        eq(Lrc.MAX_LINE, Lrc.lines("[00:01.00]" + "x".repeat(100_000)).get(0).text.length());
        eq(1, Lrc.lines("[9999:00.00]" + "[".repeat(50_000)).size());
        eq("1000 a b", lines("[00:01.00]a\u202e\u0007 \ufeff b"));
    }

    void eitherTextCanHaveTheTimes() {
        eq("1000 La", lines(Lrc.lines(new Lyrics("[00:01.00]La", "Plain"))));
        eq("1000 La", lines(Lrc.lines(new Lyrics(null, "[00:01.00]La"))));
        eq("1000 La", lines(Lrc.lines(new Lyrics("No times", "[00:01.00]La"))));
        eq("-1 Plain", lines(Lrc.lines(new Lyrics("No times", "Plain"))));
        eq("-1 No times", lines(Lrc.lines(new Lyrics("No times", null))));
        eq("", lines(Lrc.lines(new Lyrics(null, null))));
        eq("One\n\nTwo\n", Lrc.withoutTimes("[00:01.00]One\n[00:02.00]\n[00:05.00]Two"));
    }

    void theLettersTellSomeLanguages() {
        String[][] all = {{"ja", "\u7d19\u306e\u821f\u304c\u5ddd\u3092\u3086\u304f"}, {"zh", "\u7eb8\u8239\u6162\u6162\u6f02\u8fc7\u5c0f\u6cb3"}, {"ko", "\uc885\uc774\ubc30\uac00 \uc9c0\ub098\uac00\ub124"}, {"th", "\u0e40\u0e23\u0e37\u0e2d\u0e01\u0e23\u0e30\u0e14\u0e32\u0e29"}, {"el", "\u03c7\u03ac\u03c1\u03c4\u03b9\u03bd\u03b7 \u03b2\u03ac\u03c1\u03ba\u03b1"},
                {"he", "\u05e1\u05d9\u05e8\u05ea \u05e0\u05d9\u05d9\u05e8"}, {null, "Paper boats go by"}, {null, "\u0411\u0443\u043c\u0430\u0436\u043d\u044b\u0439 \u043a\u043e\u0440\u0430\u0431\u043b\u0438\u043a"}, {null, "123 !?"},
                // A few words of English don't make it another language, nor one line of Korean in an English song.
                {"ja", "\u7d19\u306e\u821f\u304c\u5ddd\u3092\u3086\u304f baby"}, {null, "Paper boats go by all day, and nobody minds them, \ubc30"}};
        for (String[] a : all) eq(a[0], Lrc.language(Lrc.lines(a[1])));
    }

    void aPositionHasItsLine() {
        SongLyrics l = SongLyrics.of("[00:01.00]One\n[00:03.00]Two\n[00:03.00]Too\n[00:05.00]Three", "Test");
        eq(SongLyrics.State.SYNCED, l.state);
        long[][] all = {{0, -1, 1000}, {999, -1, 1000}, {1000, 0, 3000}, {2999, 0, 3000}, {3000, 1, 5000}, {4999, 1, 5000}, {5000, 3, -1}, {900_000, 3, -1}};
        for (long[] a : all) {
            eq((int) a[1], l.lineAt(a[0]));
            eq(a[2], l.nextChangeAt(a[0]));
        }
        eq(3000L, l.startOf(2));

        SongLyrics later = shifted(l, 1500), sooner = shifted(l, -1500);
        eq(-1, later.lineAt(2499));
        eq(0, later.lineAt(2500));
        eq(2500L, later.nextChangeAt(0));
        eq(6500L, later.startOf(3));
        eq(0, sooner.lineAt(0));
        eq(1500L, sooner.nextChangeAt(0));
        eq(0L, sooner.startOf(0));
    }

    private static SongLyrics shifted(SongLyrics l, long ms) {
        return new SongLyrics(l.state, l.lines, l.source, l.sourceName, l.match, l.language, ms, l.chosen, l.problem);
    }

    void plainLyricsHaveNoCurrentLine() {
        for (String text : new String[]{"One\nTwo", ""}) {
            SongLyrics l = SongLyrics.of(text, "Test");
            eq(text.isEmpty() ? SongLyrics.State.NONE : SongLyrics.State.PLAIN, l.state);
            eq(-1, l.lineAt(5000));
            eq(-1L, l.nextChangeAt(0));
            if (!text.isEmpty()) eq(-1L, l.startOf(0));
        }
    }

    void lyricsAsJsonForAPage() throws Exception {
        LyricsMatch m = new LyricsMatch("lrclib:7", "Paper Boats", "The Samples", "Dawn", 181_000, false, "LRCLIB", new Lyrics("[00:01.00]One", "One"));
        SongLyrics l = new SongLyrics(SongLyrics.State.SYNCED, Lrc.lines(m.lyrics), SongLyrics.Source.LRCLIB, m.sourceName, m, "ko", -250, true,
                new MusicException(MusicException.OFFLINE, "Nobody is there."));
        JSONObject o = Json.parse(l.toJson().toString());
        eq("synced", o.getString("state"));
        eq("[{\"startMs\":1000,\"text\":\"One\"}]", o.getJSONArray("lines").toString());
        eq("lrclib", o.getString("source"));
        eq("Paper Boats", o.getJSONObject("match").getString("title"));
        no(o.getJSONObject("match").has("lyrics"));
        eq(-250, o.getInt("shiftMs"));
        eq("offline", o.getJSONObject("problem").getString("code"));
        JSONObject none = Json.parse(SongLyrics.of("", "Test").toJson().toString());
        for (String key : new String[]{"source", "sourceName", "match", "language", "problem"}) yes(none.has(key) && none.isNull(key));

        // The page sends a match back when the user picks it.
        LyricsMatch back = LyricsMatch.fromJson(Json.parse(m.toJson().toString()));
        eq(m.toJson().toString(), back.toJson().toString());
        yes(back.synced);
        for (String bad : new String[]{"{}", "{\"id\":\"1\",\"sourceName\":\"LRCLIB\"}", "{\"id\":\"1\",\"sourceName\":\"LRCLIB\",\"lyrics\":{\"plainLyrics\":\" \"}}"})
            eq(null, LyricsMatch.fromJson(Json.parse(bad)));
        yes(LyricsMatch.fromJson(Json.parse("{\"id\":\"1\",\"sourceName\":\"LRCLIB\",\"instrumental\":true}")).instrumental);
        eq(null, LyricsMatch.fromJson(null));
    }
}
