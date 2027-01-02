package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public final class SubtitlesTest {
    private static String shown(Subtitles s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.count(); i++) {
            Subtitles.Cue c = s.get(i);
            b.append(c.from).append('-').append(c.to).append(c.top ? "^" : "").append(' ').append(c.text.replace("\n", "|"));
            for (int k = 0; k < c.styles.length; k += 4) {
                b.append(" {").append(c.styles[k]).append('-').append(c.styles[k + 1]).append(' ').append(c.styles[k + 2]);
                if (c.styles[k + 3] != 0) b.append(' ').append(Integer.toHexString(c.styles[k + 3]));
                b.append('}');
            }
            b.append('\n');
        }
        return b.toString();
    }

    @Test
    public void srt() {
        Check.same("1000-2500 Hello|there\n3000-4000 <3 & more\n", shown(Subtitles.parse("\uFEFF1\r\n00:00:01,000 --> 00:00:02,500\r\nHello\r\nthere\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\n<3 &amp; more\r\n", "srt")));
    }

    @Test
    public void srtThatIsNotAsItShouldBe() {
        // No empty line, no number, other marks between the parts of a time, an end before the start, an empty line in a text.
        String s = "00:00:01.5 --> 00:00:02:500\nA\n2\n0:0:3,0-->0:0:4,0 X1:10 X2:20\nB\n\nstill B\n\n\n3\n00:10 --> 00:05\nC\n4\n00:00:05,000 --> 00:00:06,000\n\n5\n1:00:00,000 --> 1:00:01,000\n12\n";
        Check.same("1500-2500 A\n3000-4000 B|still B\n10000-11560 C\n3600000-3601000 12\n", shown(Subtitles.parse(s, "srt")));
        Check.that(Subtitles.parse("just text\n", "srt") == null, "no times, no subtitles");
        Check.that(Subtitles.parse("", "srt") == null, "nothing at all");
    }

    @Test
    public void marks() {
        String s = "1\n00:00:01,000 --> 00:00:02,000\n<i>a</i> {\\an8}<font color=\"#ffff00\">b <b>c</b></font>d <unknown>\n";
        Check.same("1000-2000^ a b cd  {0-1 2} {2-4 0 ffffff00} {4-5 1 ffffff00}\n", shown(Subtitles.parse(s, "srt")));
    }

    @Test
    public void webVtt() {
        String s = "WEBVTT - a title\n\nNOTE nothing\n\nSTYLE\n::cue { color: red }\n\nfirst\n00:01.000 --> 00:02.000 line:0 align:start\n<v Ann>Hi</v>\n\nNOTE\nnot shown\n\n00:03.000 --> 00:04.000\n<c.yellow>x</c> &lt;y&gt;\n";
        Check.same("1000-2000^ Hi\n3000-4000 x <y>\n", shown(Subtitles.parse(s, "vtt")));
    }

    @Test
    public void ass() {
        String s = "[Script Info]\nTitle: x\n[V4+ Styles]\nFormat: Name, Bold, Italic, Alignment\nStyle: Sign,0,-1,8\nStyle: Default,0,0,2\n[Events]\nFormat: Layer, Start, End, Style, Text\n"
                + "Dialogue: 0,0:00:03.00,0:00:04.00,Default,a, b\\N{\\c&H0000FF&}red{\\c} <x>\nDialogue: 0,0:00:01.00,0:00:02.00,Sign,top\nDialogue: 0,0:00:01.00,0:00:02.00,Sign,{\\p1}m 0 0 l 1 1\nComment: 0,0:00:01.00,0:00:02.00,Sign,no\n";
        Check.same("1000-2000^ top {0-3 2}\n3000-4000 a, b|red <x> {5-8 0 ffff0000}\n", shown(Subtitles.parse(s, "ass")));
    }

    @Test
    public void songs() {
        Check.same("1000-2000 one\n2000-5500 two\n5500-15500 one\n", shown(Subtitles.parse("[ar:x]\n[00:01.00][00:05.50]one\n[00:02.00]<00:02.10>two\n", "lrc")));
    }

    @Test
    public void whatIsShownWhen() {
        Random r = new Random(5);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 500; i++) {
            int from = r.nextInt(100_000), to = from + 1 + r.nextInt(r.nextInt(20) == 0 ? 50_000 : 3000);
            b.append(i).append('\n').append(time(from)).append(" --> ").append(time(to)).append("\nt").append(i).append("\n\n");
        }
        Subtitles s = Subtitles.parse(b.toString(), "srt");
        Check.same(500, s.count());
        for (int i = 0; i < 2000; i++) {
            long at = r.nextInt(160_000);
            int want = 0;
            for (int k = 0; k < s.count(); k++) if (s.get(k).from <= at && s.get(k).to > at) want++;
            Check.same(Math.min(8, want), s.at(at).size(), "at " + at);
        }
        Check.same(-1, s.last(-1));
        Check.same(499, s.last(1_000_000));
    }

    private static String time(int ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000);
    }

    @Test
    public void nothingBreaksIt() {
        Random r = new Random(1);
        String bits = "0123456789:,.-->\n\n <>/{}\\&;abi[]Dialogue: ";
        for (int i = 0; i < 3000; i++) {
            StringBuilder b = new StringBuilder(i % 3 == 0 ? "[Events]\n" : "");
            for (int k = r.nextInt(300); k > 0; k--) b.append(r.nextInt(12) == 0 ? "\n00:00:01,000 --> 00:00:02,000\n" : String.valueOf(bits.charAt(r.nextInt(bits.length()))));
            Subtitles.parse(b.toString(), new String[]{"srt", "ass", "lrc", "vtt"}[i % 4]);
        }
    }

    private static List<FileItem> files(String... names) {
        List<FileItem> out = new ArrayList<>();
        for (String n : names) out.add(FileItem.file("/" + n, 5, 0));
        return out;
    }

    private static String found(List<Subtitles.Match> all) {
        StringBuilder b = new StringBuilder();
        for (Subtitles.Match m : all) b.append(m.file.name).append(' ');
        return b.toString().trim();
    }

    @Test
    public void filesNextToTheFilm() {
        List<FileItem> beside = files("Film.mkv", "Film.de.srt", "Film.en.forced.srt", "Film.en.srt", "Film 2.srt", "film.srt", "Other.srt", "Film2.srt", "Film.txt");
        Check.same("film.srt Film.en.srt Film.en.forced.srt Film 2.srt Film.de.srt", found(Subtitles.match("Film.mkv", beside, files("2_English.srt"), "en")).replace("2_English.srt ", ""));
        Check.same("2_English.srt 3_German.srt", found(Subtitles.match("Film.mkv", files("Film.mkv"), files("3_German.srt", "2_English.srt"), "en")));
        Check.same("", found(Subtitles.match("A.mkv", files("A.mkv", "B.mkv"), files("2_English.srt"), "en")));
        Check.that(Subtitles.match("Film.mkv", beside, files(), "en").get(1).label.contains("SRT"), "the label says which kind it is");
    }
}
