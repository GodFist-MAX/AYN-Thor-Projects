package dev.thorfiles.scan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * A regular expression for names. Capitals don't matter. The time that it takes only grows with the length of the name,
 * whatever the expression is. Java's own needs years for "(a+)+b", Android's never ends with "(a|)*?-", and nothing can
 * stop them meanwhile.
 *
 * <p>It follows all ways through the expression at the same time. So it can't look around, or look for what a group has
 * found before, and it says so to whoever tries.
 */
final class Expression {
    /** What is wrong with an expression, in a sentence for the user. */
    static final class Bad extends Exception {
        Bad(String message) {
            super(message);
        }
    }

    private static final int STEPS = 1000, DEPTH = 50, TIMES = 1000, FOR_EVER = -1;
    private static final char FORK = 0, LETTER = 1, END = 2, START = '^', FINISH = '$', BORDER = 'b', NO_BORDER = 'B';

    /** One step of the way: a character that has to come, a fork, or something that has to be true at this place. */
    private static final class Step {
        final int id;
        final char does;
        final Chars chars;
        final Step other;
        Step next;

        Step(int id, char does, Chars chars, Step next, Step other) {
            this.id = id;
            this.does = does;
            this.chars = chars;
            this.next = next;
            this.other = other;
        }
    }

    /** Some characters, or with "not" all others. */
    private static final class Chars {
        private final boolean[] latin = new boolean[256];
        private final IntPredicate in;
        private final boolean not;

        Chars(IntPredicate in, boolean not) {
            this.in = in;
            this.not = not;
            for (int c = 0; c < 256; c++) latin[c] = test(c);
        }

        boolean has(int c) {
            return c < 256 ? latin[c] : test(c);
        }

        private boolean test(int c) {
            return (in.test(c) || in.test(Character.toLowerCase(c)) || in.test(Character.toUpperCase(c))) != not;
        }
    }

    /** A piece of the expression. It makes its steps, which lead to the given one, and returns the first of them. */
    private interface Part {
        Step build(Step next) throws Bad;
    }

    private final String s;
    private final Step first;
    private int at, depth, steps, builds;
    /** The character that was read last with a "\" in front of it, or -1 if that stands for several. */
    private int single;

    Expression(String s) throws Bad {
        this.s = s;
        Part all = either();
        if (at < s.length()) throw new Bad("There is a “)” without a “(” in front of it. For the sign itself, write “\\)”.");
        first = all.build(step(END, null, null, null));
    }

    private Step step(char does, Chars chars, Step next, Step other) throws Bad {
        if (++steps > STEPS) throw new Bad("This expression is too long, or it repeats too much.");
        return new Step(steps - 1, does, chars, next, other);
    }

    // Reading it.

    private boolean sees(String what) {
        return s.startsWith(what, at);
    }

    private boolean eats(String what) {
        boolean is = sees(what);
        if (is) at += what.length();
        return is;
    }

    private int take() {
        int c = s.codePointAt(at);
        at += Character.charCount(c);
        return c;
    }

    private Part either() throws Bad {
        if (++depth > DEPTH) throw new Bad("There are too many “(” inside each other.");
        List<Part> all = new ArrayList<>();
        do all.add(row());
        while (eats("|"));
        depth--;
        return next -> {
            Step way = all.get(all.size() - 1).build(next);
            for (int i = all.size() - 2; i >= 0; i--) way = step(FORK, null, all.get(i).build(next), way);
            return way;
        };
    }

    private Part row() throws Bad {
        List<Part> all = new ArrayList<>();
        while (at < s.length() && !sees("|") && !sees(")")) all.add(repeated());
        return next -> {
            // "((){1000}){1000}" has no steps at all and still a million pieces.
            if (++builds > 10 * STEPS) throw new Bad("This expression repeats too much.");
            for (int i = all.size() - 1; i >= 0; i--) next = all.get(i).build(next);
            return next;
        };
    }

    private Part repeated() throws Bad {
        Part p = one();
        int began = at, least, most;
        if (eats("*")) {
            least = 0;
            most = FOR_EVER;
        } else if (eats("+")) {
            least = 1;
            most = FOR_EVER;
        } else if (eats("?")) {
            least = 0;
            most = 1;
        } else {
            int[] times = times();
            if (times == null) return p;
            least = times[0];
            most = times[1];
        }
        String sign = s.substring(began, at);
        // A "?" behind it only says which of several finds is wanted. The names are the same.
        if (!eats("?") && sees("+")) throw new Bad("“" + sign + "+” doesn't work here, but “" + sign + "” does.");
        int after = at;
        if (eats("*") || eats("+") || eats("?") || times() != null) throw new Bad("“" + sign + "” and “" + s.substring(after, at) + "” can't follow each other.");
        return next -> {
            Step way = next;
            if (most == FOR_EVER) {
                way = step(FORK, null, null, next);
                way.next = p.build(way);
            }
            for (int i = least; i < most; i++) way = step(FORK, null, p.build(way), next);
            for (int i = 0; i < least; i++) way = p.build(way);
            return way;
        };
    }

    /** "{2}", "{2,}" or "{2,5}", or null if it is something else. Then the sign only stands for itself. */
    private int[] times() throws Bad {
        int close = s.indexOf('}', at);
        if (!sees("{") || close < 0) return null;
        String in = s.substring(at + 1, close);
        if (!in.matches("[0-9]{1,9}(,[0-9]{0,9})?")) return null;
        at = close + 1;
        int comma = in.indexOf(',');
        int least = Integer.parseInt(comma < 0 ? in : in.substring(0, comma));
        int most = comma < 0 ? least : comma == in.length() - 1 ? FOR_EVER : Integer.parseInt(in.substring(comma + 1));
        if (Math.max(least, most) > TIMES) throw new Bad("“{" + in + "}” is more often than a name can have it.");
        if (most != FOR_EVER && most < least) throw new Bad("In “{" + in + "}” the smaller number has to come first.");
        return new int[]{least, most};
    }

    private Part one() throws Bad {
        int from = at;
        if (eats("*") || eats("+") || eats("?") || times() != null) {
            throw new Bad("“" + s.substring(from, at) + "” repeats what stands in front of it, and there is nothing. For any text, write “.*”.");
        }
        int c = take();
        switch (c) {
            case '(':
                return group();
            case '[':
                return letter(set());
            case '.':
                return letter(new Chars(x -> true, false));
            case '^':
                return test(START);
            case '$':
                return test(FINISH);
            case '\\':
                if (eats("b")) return test(BORDER);
                if (eats("B")) return test(NO_BORDER);
                if (eats("A")) return test(START);
                if (eats("z") || eats("Z")) return test(FINISH);
                return letter(new Chars(escape(), false));
            default:
                return letter(new Chars(same(c), false));
        }
    }

    private Part letter(Chars c) {
        return next -> step(LETTER, c, next, null);
    }

    private Part test(char what) {
        return next -> step(what, null, next, null);
    }

    private Part group() throws Bad {
        if (eats("?i)")) return next -> next; // Capitals don't matter anyway.
        if (sees("?") && !eats("?:") && !eats("?i:")) {
            int close = s.indexOf('>', at);
            String name = close < 0 ? "" : s.substring(at, close + 1);
            if (!name.matches("\\?<[A-Za-z][A-Za-z0-9]*>")) {
                String sign = s.substring(at, Math.min(s.length(), at + (sees("?<") ? 3 : 2)));
                throw new Bad("“(" + sign + "” doesn't work here. For a group, write “(” alone.");
            }
            at = close + 1;
        }
        Part p = either();
        if (!eats(")")) throw new Bad("There is a “(” without a “)”. For the sign itself, write “\\(”.");
        return p;
    }

    private Chars set() throws Bad {
        boolean not = eats("^");
        List<IntPredicate> all = new ArrayList<>();
        // A "]" at the very start stands for itself.
        while (all.isEmpty() || !eats("]")) {
            if (sees("[:")) throw new Bad("“[:” doesn't work here. For any letter, write “\\p{L}”.");
            int began = at;
            IntPredicate one = member();
            int from = single;
            if (from >= 0 && sees("-") && !sees("-]")) {
                at++;
                member();
                int to = single;
                String range = s.substring(began, at);
                if (to < 0) throw new Bad("“" + range + "” has no end. For a “-”, write “\\-”.");
                if (to < from) throw new Bad("“" + range + "” is the wrong way round.");
                one = c -> c >= from && c <= to;
            }
            all.add(one);
        }
        return new Chars(c -> {
            for (IntPredicate p : all) if (p.test(c)) return true;
            return false;
        }, not);
    }

    private IntPredicate member() throws Bad {
        if (at >= s.length()) throw new Bad("There is a “[” without a “]”. For the sign itself, write “\\[”.");
        int c = take();
        if (c == '\\') return escape();
        single = c;
        return same(c);
    }

    /** What stands behind a "\". */
    private IntPredicate escape() throws Bad {
        if (at >= s.length()) throw new Bad("After “\\” something has to follow. For the sign itself, write “\\\\”.");
        int c = take();
        single = -1;
        switch (c) {
            case 'd':
                return Character::isDigit;
            case 'D':
                return x -> !Character.isDigit(x);
            case 'w':
                return Expression::isWord;
            case 'W':
                return x -> !isWord(x);
            case 's':
                return Expression::isSpace;
            case 'S':
                return x -> !isSpace(x);
            case 'p':
            case 'P':
                IntPredicate type = type();
                return c == 'p' ? type : type.negate();
            case 't':
                single = '\t';
                break;
            case 'n':
                single = '\n';
                break;
            case 'r':
                single = '\r';
                break;
            case 'x':
                single = code(2);
                break;
            case 'u':
                single = code(4);
                break;
            default:
                if (c >= '0' && c <= '9' || c == 'k') throw new Bad("“\\" + (char) c + "” for what a group has found doesn't work here.");
                if (c < 128 && Character.isLetter(c)) throw new Bad("“\\" + (char) c + "” has no meaning here.");
                single = c;
        }
        return same(single);
    }

    /** "{L}", "{Lu}" or "L": what kind of character it is. */
    private IntPredicate type() throws Bad {
        int close = s.indexOf('}', at);
        String t = sees("{") && close > 0 ? s.substring(at + 1, close) : at < s.length() ? s.substring(at, at + 1) : "";
        int types = 0;
        String[] all = {"Lu", "Ll", "Lt", "Lm", "Lo", "Mn", "Me", "Mc", "Nd", "Nl", "No", "Zs", "Zl", "Zp", "Cc", "Cf", "", "Co", "Cs", "Pd", "Ps",
                "Pe", "Pc", "Po", "Sm", "Sc", "Sk", "So", "Pi", "Pf"};
        for (int i = 0; i < all.length; i++) if (!t.isEmpty() && all[i].startsWith(t)) types |= 1 << i + 1;
        if (types == 0) throw new Bad("“\\p{" + t + "}” has no meaning here. “\\p{L}” is any letter, “\\p{N}” any number.");
        at += sees("{") ? t.length() + 2 : t.length();
        int mine = types;
        return c -> (mine >> Character.getType(c) & 1) != 0;
    }

    private int code(int digits) throws Bad {
        int close = s.indexOf('}', at);
        boolean open = digits == 2 && sees("{") && close > 0;
        String hex = open ? s.substring(at + 1, close) : s.substring(at, Math.min(s.length(), at + digits));
        if (!hex.matches(open ? "[0-9A-Fa-f]{1,6}" : "[0-9A-Fa-f]{" + digits + "}")) {
            throw new Bad("After “\\" + (digits == 2 ? "x" : "u") + "” " + (digits == 2 ? "two" : "four") + " digits or letters from A to F have to follow.");
        }
        at += hex.length() + (open ? 2 : 0);
        return Integer.parseInt(hex, 16);
    }

    private static IntPredicate same(int c) {
        int folded = fold(c);
        return x -> fold(x) == folded;
    }

    private static int fold(int c) {
        return Character.toLowerCase(Character.toUpperCase(c));
    }

    private static boolean isWord(int c) {
        return c == '_' || Character.isLetterOrDigit(c) || Character.getType(c) == Character.NON_SPACING_MARK;
    }

    private static boolean isSpace(int c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    // Using it.

    /** Looks for it in one name after the other. Each thread needs its own. */
    final class Finder {
        /** The steps that are possible at this place, each one once. */
        private Step[] now = new Step[steps], before = new Step[steps];
        private final int[] seen = new int[steps];
        private int many, turn;

        /** Whether it is anywhere in the first characters of this array. */
        boolean in(char[] s, int length) {
            return run(s, 0, length, true) >= 0;
        }

        /** Where it is, from and to, or null. Of several places, this is the first one, and as much of it as possible. */
        int[] where(String name) {
            char[] s = name.toCharArray();
            // This one has to try each start on its own, and is only good for marking something.
            if (s.length * steps > 50_000) return null;
            for (int from = 0; from < s.length; from++) {
                int to = run(s, from, s.length, false);
                if (to > from) return new int[]{from, to};
            }
            return null;
        }

        /** With "any", it can begin anywhere, and the first end is enough. Returns the end, or -1. */
        private int run(char[] s, int from, int length, boolean any) {
            int end = -1;
            turn++;
            many = 0;
            for (int i = from, next; ; i = next) {
                if ((any || i == from) && go(first, s, i, length)) {
                    end = i;
                    if (any) return end;
                }
                if (i >= length || many == 0 && !any) return end;
                int c = s[i];
                next = i + 1;
                if (Character.isHighSurrogate((char) c) && next < length && Character.isLowSurrogate(s[next])) {
                    c = Character.toCodePoint((char) c, s[next++]);
                }
                Step[] old = now;
                int n = many;
                now = before;
                before = old;
                many = 0;
                turn++;
                for (int k = 0; k < n; k++) {
                    if (!old[k].chars.has(c) || !go(old[k].next, s, next, length)) continue;
                    end = next;
                    if (any) return end;
                }
            }
        }

        /** Goes on to the next characters that are possible. Says whether the end can be here. */
        private boolean go(Step step, char[] s, int i, int length) {
            boolean end = false;
            while (step != null && seen[step.id] != turn) {
                seen[step.id] = turn;
                switch (step.does) {
                    case LETTER:
                        now[many++] = step;
                        return end;
                    case END:
                        return true;
                    case FORK:
                        end |= go(step.next, s, i, length);
                        step = step.other;
                        break;
                    default:
                        if (!isTrue(step.does, s, i, length)) return end;
                        step = step.next;
                }
            }
            return end;
        }

        private boolean isTrue(char what, char[] s, int i, int length) {
            if (what == START) return i == 0;
            if (what == FINISH) return i == length;
            boolean before = i > 0 && isWord(Character.codePointBefore(s, i)), after = i < length && isWord(Character.codePointAt(s, i, length));
            return before != after == (what == BORDER);
        }
    }

    @Override
    public String toString() {
        return s;
    }
}
