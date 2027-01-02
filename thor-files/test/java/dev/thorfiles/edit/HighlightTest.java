package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class HighlightTest {
    /** One letter for each kind of token, in their order. */
    private static final String LETTERS = " c\"\\0KTFVC@<ak#lSE+-!w";

    private static String colors(Syntax s, String text) {
        StringBuilder out = new StringBuilder();
        Syntax.State st = null;
        Tokens t = new Tokens();
        for (String l : text.split("\n", -1)) {
            t.clear();
            st = s.line(l, st, t);
            for (int i = 0; i < l.length(); i++) out.append(LETTERS.charAt(t.at(i)));
            out.append('\n');
        }
        return out.toString().replaceAll("(?m) +$", "");
    }

    /** Lines in turn: the text, and below it the letters of its colors. */
    private static void check(String file, String... lines) {
        StringBuilder text = new StringBuilder(), want = new StringBuilder();
        for (int i = 0; i < lines.length; i += 2) {
            text.append(i > 0 ? "\n" : "").append(lines[i]);
            want.append(lines[i + 1]).append('\n');
        }
        Check.same(want.toString(), colors(Languages.of(file, text), text.toString()), file);
    }

    private static String names(String file, String text) {
        StringBuilder b = new StringBuilder();
        for (Highlighter.Symbol s : Highlighter.symbols(Languages.of(file, text), Rope.of(text), () -> false)) {
            b.append("  ".repeat(s.depth)).append(s.name).append('@').append(s.line).append('\n');
        }
        return b.toString();
    }

    @Test
    public void java() {
        check("A.java",
                "public int x = 0x1F; // c",
                "KKKKKK TTT     0000  cccc",
                "/* a",
                "cccc",
                "b */ @Override String s = \"a\\n\" + 'c';",
                "cccc @@@@@@@@@ TTTTTT     \"\"\\\\\"   \"\"\"",
                "String t = \"\"\"",
                "TTTTTT     \"\"\"",
                " if \"x\" \"\"\"; if (MAX)",
                "\"\"\"\"\"\"\"\"\"\"\"  KK  CCC");
        Check.same("Player@1\n  size@2\n  Player@3\n  names@4\n  Inner@6\n    run@7\n", names("A.java",
                "package dev.demo;\npublic class Player {\n  private static int size() {\n  public Player(int a) {\n  List<String> names() {\n    if (a && b(c)) {\n  class Inner {\n    public void run() {\n      foo(a);\n      return bar(b) {\n"));
    }

    @Test
    public void scriptsAndTemplates() {
        check("a.js",
                "let a = `x ${b + `y ${c}`} z`, r = /a[/]\"b/g;",
                "KKK     \"\"\"\\\\    \"\"\"\\\\ \\\"\\\"\"\"      \"\"\"\"\"\"\"\"\"",
                "x = a / b / 2; // c",
                "        0  cccc".replace("        0", "            0"));
        check("a.py",
                "f\"a {b + 'c'} {{d}}\" # e",
                "\"\"\"\"\\    \"\"\"\\\"\"\"\"\"\"\" ccc",
                "'''x",
                "\"\"\"\"",
                "y''' + None",
                "\"\"\"\"   CCCC");
        check("a.sh",
                "cat <<EOF # c",
                "FFF @@@@@ ccc",
                "if $x",
                "\"\"\"\"\"",
                "EOF",
                "@@@",
                "if [ \"$x\" ]",
                "KK   \"VV\"");
        Check.same("go@0\nA@1\n  draw@2\n", names("a.js", "const go = (a) => a;\nclass A {\n  draw(x) {\n    if (x) {\n"));
    }

    @Test
    public void rustAndC() {
        check("a.rs",
                "fn f<'a>(c: &'a str) { 'x'; '\\n' }",
                "KK F VV      VV TTT    \"\"\"  \"\"\"\"",
                "let r = r#\"a \"b\" \"#; /* a /* b */ c */ let",
                "KKK     \"\"\"\"\"\"\"\"\"\"\"  ccccccccccccccccc KKK");
        check("a.cpp",
                "#include <vector> // c",
                "@@@@@@@@ \"\"\"\"\"\"\"\" cccc",
                "auto r = R\"x(a )\" )x\";",
                "KKKK     \"\"\"\"\"\"\"\"\"\"\"\"");
    }

    @Test
    public void dataAndMarkup() {
        check("a.json",
                "{\"a\": \"b\", \"c\": [1, true]}",
                " kkk  \"\"\"  kkk   0  CCCC");
        check("a.html",
                "<p class=\"x\">a&amp;b</p><!-- c",
                "<< aaaaa \"\"\"< \\\\\\\\\\ <<<<cccccc",
                "--><script>let a = 1; // </b>",
                "ccc<<<<<<<<KKK     0  ccccccc",
                "</script>",
                "<<<<<<<<<");
        check("a.css", "a:hover { color: #fff }", "<FFFFFF   kkkkk  0000");
        check("a.yaml", "a: |", "k  K", "  b: c", "\"\"\"\"\"\"", "d: 12 # e", "k  00 ccc", "- true", "K CCCC");
        check("a.ini", "[a]", "###", "b = true ; c", "k   CCCC ccc");
        check("a.md", "# T", "###", "a **b** `c` [d](e)", "  SSSSS \"\"\" SSSlll", "```js", "@@@@@", "let a", "KKK", "```", "@@@");
        check("a.diff", "+a", "++", "-b", "--", " c", "");
        Check.same("One@0\n  Two@2\nThree@3\n", names("a.md", "# One\ntext\n## Two\n# Three\n"));
    }

    @Test
    public void filesFindTheirLanguage() {
        String[][] want = {{"a.kt", "Kotlin"}, {"Makefile", "Makefile"}, {"CMakeLists.txt", "CMake"}, {"build.gradle.kts", "Kotlin"}, {".bashrc", "Shell"}, {"b.PY", "Python"}, {"x.json.bak", "JSON"},
                {"Dockerfile.dev", "Dockerfile"}, {"a.txt", "Plain text"}, {"unknown", "Plain text"}};
        for (String[] w : want) Check.same(w[1], Languages.of(w[0], "").name, w[0]);
        Check.same("Python", Languages.of("tool", "#!/usr/bin/env python3\n").name);
        Check.same("XML", Languages.of("x", "<?xml version=\"1.0\"?>").name);
        Check.same("Objective-C", Languages.of("a.m", "#import <UIKit/UIKit.h>").name);
        for (String n : Languages.names()) Check.same(n, Languages.named(n).name);
    }

    /** Runs what waits, in any order of the two threads that the test likes. */
    private static final class Threads {
        final ArrayDeque<Runnable> worker = new ArrayDeque<>(), screen = new ArrayDeque<>();

        void some(Random r, int most) {
            for (int i = r.nextInt(most); i > 0; i--) {
                ArrayDeque<Runnable> q = r.nextBoolean() ? worker : screen;
                if (!q.isEmpty()) q.poll().run();
            }
        }

        void all() {
            while (!worker.isEmpty() || !screen.isEmpty()) (worker.isEmpty() ? screen : worker).poll().run();
        }
    }

    @Test
    public void changesEndInTheSameColorsAsAFreshLook() {
        String[] pieces = {"/*", "*/", "\"\"\"", "\n", "\n", "\n", "int a;\n", "// x\n", "\"", "abc ", "{", "}\r\n"};
        for (int seed = 0; seed < 60; seed++) {
            Random r = new Random(seed);
            StringBuilder b = new StringBuilder();
            for (int i = r.nextInt(9000); i > 0; i--) b.append(pieces[r.nextInt(20) == 0 ? r.nextInt(3) : 3 + r.nextInt(9)]);
            TextDoc doc = new TextDoc(Rope.of(b), Encoding.UTF_8, LineEnd.LF);
            Threads t = new Threads();
            Syntax java = Languages.named("Java");
            Highlighter h = new Highlighter(java, doc.text(), t.worker::add, (x, ms) -> t.screen.add(x), () -> { });
            doc.watch(new TextDoc.Watcher() {
                @Override
                public void changed(TextDoc.Change c) {
                    h.change(c, doc.text());
                }

                @Override
                public void moved() {
                }
            });
            Tokens got = new Tokens();
            for (int i = 0; i < 40; i++) {
                int n = doc.text().length(), from = r.nextInt(n + 1), to = Math.min(n, from + (r.nextInt(6) == 0 ? r.nextInt(3000) : r.nextInt(4)));
                if (r.nextInt(6) == 0) doc.undo();
                else doc.replace(from, to, pieces[r.nextInt(pieces.length)] + (r.nextInt(5) == 0 ? "x\ny\n" : ""), TextDoc.Kind.OTHER);
                t.some(r, 6);
                if (r.nextInt(3) == 0) {
                    int line = r.nextInt(doc.text().lines());
                    h.tokens(line, doc.text().line(line), 0, true, got);
                }
                if (r.nextInt(12) == 0) t.all();
            }
            t.all();
            Syntax.State st = null;
            Tokens want = new Tokens();
            for (int line = 0; line < doc.text().lines(); line++) {
                String s = doc.text().line(line);
                want.clear();
                st = java.line(s, st, want);
                h.tokens(line, s, 0, true, got);
                Check.same(want.count(), got.count(), "seed " + seed + ", line " + line + " <" + s + ">");
                for (int k = 0; k < want.count(); k++) Check.same(want.kind(k), got.kind(k), "seed " + seed + ", line " + line);
            }
        }
    }

    /** As when a large text is closed in its first seconds. */
    @Test
    public void aFileThatIsClosedMeanwhileOnlyEndsTheColors() throws Exception {
        byte[] b = "int a; // one line\n".repeat(20_000).getBytes(StandardCharsets.US_ASCII);
        for (int reads = 0; reads < 40; reads++) {
            int[] left = {Integer.MAX_VALUE};
            Rope text = Load.as(new Bytes() {
                @Override
                public long size() {
                    return b.length;
                }

                @Override
                public void read(long at, byte[] into, int off, int len) throws IOException {
                    if (left[0]-- <= 0) throw new ClosedChannelException();
                    System.arraycopy(b, (int) at, into, off, len);
                }
            }, Encoding.UTF_8, false, null, Stop.NEVER).text;
            Threads t = new Threads();
            Highlighter h = new Highlighter(Languages.named("Java"), text, t.worker::add, (x, ms) -> t.screen.add(x), () -> { });
            left[0] = reads;
            t.all();
            h.close();
        }
    }

    @Test
    public void longLinesAreColoredPieceByPiece() {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; b.length() < 100_000; i++) b.append("{\"key").append(i).append("\": \"a \\\" b\", \"n\": ").append(i).append("}, ");
        b.append("]\n{\"last\": 1}");
        Rope text = Rope.of(b);
        Threads t = new Threads();
        Highlighter h = new Highlighter(Languages.named("JSON"), text, t.worker::add, (x, ms) -> t.screen.add(x), () -> { });
        String line = text.line(0);
        Tokens whole = new Tokens(), piece = new Tokens();
        Languages.named("JSON").line(line, null, whole);
        int wrong = 0;
        for (int at = 0; at < line.length(); at += Highlighter.LONG) {
            String p = line.substring(at, Math.min(line.length(), at + Highlighter.LONG));
            h.tokens(0, p, at, at + Highlighter.LONG >= line.length(), piece);
            for (int i = 0; i < p.length(); i++) if (piece.at(i) != whole.at(at + i)) wrong++;
        }
        Check.that(wrong < 200, wrong + " characters differ near the cuts");
        t.all();
        h.tokens(1, text.line(1), 0, true, piece);
        Check.same(Tokens.KEY, piece.at(1));
    }

    /** The screen asks for the last line of a file before anything above it was looked at. */
    @Test
    public void theScreenDoesntWaitForVeryLongLines() throws Exception {
        String row = "{\"id\": 1, \"name\": \"item\"}, ".repeat(3000) + "\n";
        byte[] b = row.repeat(200).getBytes(StandardCharsets.US_ASCII);
        long[] read = {0};
        Rope text = Load.as(new Bytes() {
            @Override
            public long size() {
                return b.length;
            }

            @Override
            public void read(long at, byte[] into, int off, int len) {
                read[0] += len;
                System.arraycopy(b, (int) at, into, off, len);
            }
        }, Encoding.UTF_8, false, null, Stop.NEVER).text;
        for (int line : new int[] {199, 100, 3}) {
            Highlighter h = new Highlighter(Languages.named("JSON"), text, r -> { }, (r, ms) -> { }, () -> { });
            read[0] = 0;
            Tokens k = new Tokens();
            h.tokens(line, row.substring(0, Highlighter.LONG), 0, false, k);
            Check.same(Tokens.KEY, k.at(2));
            Check.that(read[0] < 2 << 20, read[0] + " bytes are read for line " + line);
        }
    }

    /** Above a line of usual length, a good part is looked at. */
    @Test
    public void aRemarkFromFarAboveStillCounts() {
        Rope text = Rope.of("int a = 1; // one of many lines, each about sixty letters long\n".repeat(4980) + "/* a remark\n" + "that goes on\n".repeat(50));
        Highlighter h = new Highlighter(Languages.of("x.c", ""), text, r -> { }, (r, ms) -> { }, () -> { });
        Tokens k = new Tokens();
        h.tokens(4990, text.line(4990), 0, true, k);
        Check.same(1, k.count());
        Check.same(text.line(4990).length(), k.to(0));
    }

    @Test
    public void everyLanguageTakesAnyText() {
        Random r = new Random(8);
        String bits = "\"'`/*\\{}[]()<>#$%@!-=:;.,|&~^?+ \tabcXYZ019\n\u00E4\uD83D\uDE00";
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            StringBuilder b = new StringBuilder();
            for (int k = r.nextInt(60); k > 0; k--) b.append(bits.charAt(r.nextInt(bits.length() - 3)));
            lines.add(b.toString().replace("\n", ""));
        }
        for (String n : Languages.names()) {
            Syntax s = Languages.named(n);
            Syntax.State st = null;
            Tokens t = new Tokens();
            for (String l : lines) {
                t.clear();
                st = s.line(l, st, t);
                int last = 0;
                for (int i = 0; i < t.count(); i++) {
                    Check.that(t.from(i) >= last && t.to(i) > t.from(i) && t.to(i) <= l.length(), n + ": pieces in order in <" + l + ">");
                    last = t.to(i);
                }
                Check.that(st != null, n + " gives a state");
                Check.that(st.depth() < 40, n + " doesn't pile up");
            }
        }
    }

    @Test
    public void isFast() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 40_000; i++) b.append("    public static int method").append(i).append("(String name, int value) { return name.length() + value * 2; } // line\n");
        long t = System.nanoTime();
        Check.same(40_000, names("A.java", b.toString()).split("\n").length * 8);
        long ms = (System.nanoTime() - t) / 1_000_000;
        Check.that(ms < 20_000, "4 MB took " + ms + " ms");
    }
}
