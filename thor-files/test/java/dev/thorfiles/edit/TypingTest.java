package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.text.BreakIterator;
import java.util.Random;

/** In the texts here, | is the caret and ^ the other end of the selection. */
public final class TypingTest {
    private interface Key {
        void press(Typing t);
    }

    private static TextDoc doc(String s, LineEnd end) {
        int c = s.indexOf('|'), a = s.indexOf('^');
        if (a >= 0 && a < c) c--;
        else if (a > c) a--;
        String t = s.replace("|", "").replace("^", "");
        TextDoc d = new TextDoc(Rope.of(t), Encoding.UTF_8, end);
        d.select(a < 0 ? c : a, c);
        return d;
    }

    private static String shown(TextDoc d) {
        StringBuilder b = new StringBuilder(d.text().toString());
        int a = d.anchor(), c = d.caret();
        if (a == c) return b.insert(c, '|').toString();
        return a < c ? b.insert(c, '|').insert(a, '^').toString() : b.insert(a, '^').insert(c, '|').toString();
    }

    private static void check(String language, String before, Key key, String after) {
        TextDoc d = doc(before, LineEnd.LF);
        key.press(new Typing(d, Languages.named(language)));
        Check.same(after, shown(d), language + " <" + before + ">");
        d.undo();
        Check.same(before, shown(d), "undone");
        String crlf = before.replace("\n", "\r\n");
        d = doc(crlf, LineEnd.CRLF);
        key.press(new Typing(d, Languages.named(language)));
        Check.same(after.replace("\n", "\r\n"), shown(d), "with other line ends");
    }

    @Test
    public void newLines() {
        check("Java", "  int a;|", Typing::newLine, "  int a;\n  |");
        check("Java", "if (x) {|", Typing::newLine, "if (x) {\n    |");
        check("Java", "  if (x) { // why|", Typing::newLine, "  if (x) { // why\n      |".replace("      |", "    |"));
        check("Java", "{\n  f(|)", Typing::newLine, "{\n  f(\n    |\n  )");
        check("Java", "a {|}", Typing::newLine, "a {\n    |\n}");
        check("Java", "// a {|", Typing::newLine, "// a {\n|");
        check("Java", "  /** a|", Typing::newLine, "  /** a\n   * |");
        check("Java", "   * a|", Typing::newLine, "   * a\n   * |");
        check("Java", "a|  b", Typing::newLine, "a\n|b");
        check("Python", "def a():|", Typing::newLine, "def a():\n    |");
        check("Ruby", "def a|", Typing::newLine, "def a\n    |");
        check("Ruby", "def a; end|", Typing::newLine, "def a; end\n|");
        check("Shell", "if x; then|", Typing::newLine, "if x; then\n    |");
        check("Shell", "until|", Typing::newLine, "until\n|");
        check("Markdown", "- a|", Typing::newLine, "- a\n- |");
        check("Markdown", "9. a|", Typing::newLine, "9. a\n10. |");
        check("Markdown", "- [x] a|", Typing::newLine, "- [x] a\n- [ ] |");
        check("Markdown", "- a\n- |", Typing::newLine, "- a\n|");
        check("Plain text", "a (|", Typing::newLine, "a (\n    |");
        check("Java", "ab^cd|", Typing::newLine, "ab\n|");
    }

    @Test
    public void bracketsMoveOut() {
        check("Java", "  a {\n    b\n    |", t -> t.type("}"), "  a {\n    b\n  }|");
        check("Java", "a {\n  b |", t -> t.type("}"), "a {\n  b }|");
        check("Java", "x\n  |", t -> t.type("}"), "x\n  }|");
    }

    @Test
    public void tabs() {
        check("Java", "a\n  b\n    c\n|", Typing::tab, "a\n  b\n    c\n  |");
        check("Java", "a\n  b\n    c|", Typing::tab, "a\n  b\n    c |");
        check("Java", "{\n\tb\n\tc\n|", Typing::tab, "{\n\tb\n\tc\n\t|");
        check("Java", "^a\n\n  b\n|  c", Typing::tab, "^  a\n\n    b\n|  c");
        check("Java", "|a\n  b^", Typing::tab, "|  a\n    b^");
        check("Java", "  a|b\n    c", Typing::untab, "a|b\n    c");
        check("Java", "{\n\t\t^a\n b|", Typing::untab, "{\n\t^a\nb|");
    }

    @Test
    public void comments() {
        check("Java", "  a|b", Typing::comment, "  // a|b");
        check("Java", "  // a|b", Typing::comment, "  a|b");
        check("Java", "^  a\n\n    b|", Typing::comment, "^  // a\n\n  //   b|");
        check("Java", "^  // a\n  //   b|", Typing::comment, "^  a\n    b|");
        check("CSS", "  a|b", Typing::comment, "  /* a|b */");
        check("CSS", "  /* a|b */", Typing::comment, "  a|b");
        check("HTML", "<b>|</b>", Typing::comment, "<!-- <b>|</b> -->");
    }

    @Test
    public void wholeLines() {
        check("Java", "a\nb|\nc", t -> t.moveLines(true), "a\nc\nb|");
        check("Java", "a\nb\n|c", t -> t.moveLines(false), "a\n|c\nb");
        check("Java", "a\n^b\nc|\nd\n", t -> t.moveLines(false), "^b\nc|\na\nd\n");
        check("Java", "a|b", Typing::copyLines, "ab\na|b");
        check("Java", "ab\nc|d\nef", Typing::deleteLines, "ab\ne|f");
        check("Java", "ab\nc|d", Typing::deleteLines, "a|b");
        check("Plain text", "^b\nC\na|\n0", Typing::sortLines, "^a\nb\nC|\n0");
        check("Plain text", "a \n\t\nb|  ", t -> Check.same(3, t.trimEnds()), "a\n\nb|");
        check("Plain text", "a b|c d", t -> t.letters(true), "a BC| d".replace("BC|", "B|C"));
        TextDoc d = doc("a", LineEnd.LF);
        Check.that(!new Typing(d, Syntax.NONE).moveLines(true), "nowhere to go");
    }

    /** Before version 20, Java itself takes an emoji and the color of its skin for two characters. Android has to know better. */
    private static boolean knowsSkinColors() {
        BreakIterator i = BreakIterator.getCharacterInstance();
        i.setText("\uD83D\uDC4D\uD83C\uDFFD");
        return i.next() == 4 || System.getProperty("java.vm.name").equals("Dalvik");
    }

    @Test
    public void wordsAndCharacters() {
        check("Java", "ab cd_1|", t -> t.backspace(true), "ab |");
        check("Java", "ab  |", t -> t.backspace(true), "|");
        check("Java", "a|  b.c", t -> t.delete(true), "a|b.c");
        check("Java", "|ab  c", t -> t.delete(true), "|c");
        check("Java", "{\n    {\n        |a", t -> t.backspace(false), "{\n    {\n    |a");
        check("Java", "a\n|b", t -> t.backspace(false), "a|b");
        check("Java", "a|\nb", t -> t.delete(false), "a|b");
        if (knowsSkinColors()) check("Plain text", "a\uD83D\uDC4D\uD83C\uDFFD|", t -> t.backspace(false), "a|");
        check("Plain text", "a|e\u0301b", t -> t.delete(false), "a|b");
        TextDoc d = doc("foo.bar baz|", LineEnd.LF);
        Typing t = new Typing(d, Syntax.NONE);
        int[][] want = {{0, 0, 3}, {3, 0, 3}, {5, 4, 7}, {7, 4, 7}, {11, 8, 11}};
        for (int[] w : want) {
            int[] got = t.word(w[0]);
            Check.same(w[1] + "-" + w[2], got[0] + "-" + got[1], "word at " + w[0]);
        }
        Check.same(4, t.wordLeft(7));
        Check.same(3, t.wordRight(0));
        Check.same(0, t.home(5));
    }

    @Test
    public void brackets() {
        String s = "class A { // }\n  String b = \"}\" + f(c[1]);\n}";
        Rope text = Rope.of(s);
        Highlighter h = new Highlighter(Languages.named("Java"), text, r -> { }, (r, ms) -> { }, () -> { });
        int[] p = Typing.pair(text, h, 8);
        Check.same(8, p[0]);
        Check.same(s.length() - 1, p[1]);
        p = Typing.pair(text, h, s.length());
        Check.same(8, p[1]);
        int f = s.indexOf("f(") + 1;
        Check.same(s.indexOf(");"), Typing.pair(text, h, f)[1]);
        Check.that(Typing.pair(text, h, 3) == null, "no bracket here");
        Check.that(Typing.pair(text, h, s.indexOf("\"}\"") + 1) == null, "its partner isn't in the string");
    }

    @Test
    public void indentIsFound() {
        Check.same("2 false", found("a\n  b\n    c\n  d\n"));
        Check.same("4 true", found("a\n\tb\n\t\tc\n"));
        Check.same("4 false", found("nothing\n"));
        Check.same("4 false", found("/**\n * a\n */\nclass {\n    int a;\n    b {\n        c\n"));
    }

    private static String found(String s) {
        Typing.Indent i = Typing.Indent.guess(Rope.of(s));
        return i.size + " " + i.tabs;
    }

    @Test
    public void anyKeyAnywhere() {
        String bits = "ab {}()[]\n\n\r\t  /*-1.\u00E4\u4E2D\uD83D\uDE00\u0301\"";
        String[] languages = {"Java", "Markdown", "Ruby", "CSS", "Plain text", "YAML"};
        for (int seed = 0; seed < 300; seed++) {
            Random r = new Random(seed);
            StringBuilder b = new StringBuilder();
            for (int i = r.nextInt(200); i > 0; i--) b.append(bits.charAt(r.nextInt(bits.length())));
            TextDoc d = new TextDoc(Rope.of(b), Encoding.UTF_8, LineEnd.values()[r.nextInt(3)]);
            Typing t = new Typing(d, Languages.named(languages[r.nextInt(languages.length)]));
            Key[] keys = {Typing::newLine, Typing::tab, Typing::untab, Typing::comment, k -> k.moveLines(true), k -> k.moveLines(false), Typing::copyLines, Typing::deleteLines, Typing::selectLines, Typing::sortLines,
                    Typing::trimEnds, k -> k.letters(true), k -> k.backspace(false), k -> k.backspace(true), k -> k.delete(false), k -> k.delete(true), k -> k.type("}"), k -> k.type("x")};
            String first = d.text().toString();
            for (int i = 0; i < 60; i++) {
                int n = d.text().length();
                if (r.nextInt(3) > 0) d.select(r.nextInt(n + 1), r.nextInt(n + 1));
                int at = r.nextInt(n + 1);
                at = TextDoc.snap(d.text(), at);
                Check.that(t.left(at) < at || at == 0, "left moves");
                Check.that(t.right(at) > at || at == n, "right moves");
                Check.that(t.wordLeft(at) < at || at == 0, "a word to the left");
                Check.that(t.wordRight(at) > at || at == n, "a word to the right");
                int[] w = t.word(at);
                Check.that(w[0] <= at && at <= w[1], "the word is around");
                keys[r.nextInt(keys.length)].press(t);
            }
            while (d.canUndo()) d.undo();
            Check.same(first, d.text().toString(), "all undone, seed " + seed);
        }
    }
}
