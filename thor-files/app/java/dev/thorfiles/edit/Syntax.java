package dev.thorfiles.edit;

import java.util.Objects;

/** How a language is written, as far as its colors need it. It looks at one line at a time. */
public abstract class Syntax {
    /**
     * What is still open at the end of a line, such as a comment or a string. Never changes, so many lines share one.
     * Null stands for the very start of a file.
     */
    public static final class State {
        /** Nothing is open. */
        static final State CLEAR = new State(0, 0, null, null, null);

        final int kind, n;
        final String end;
        final Syntax inner;
        /** What goes on when this is over. */
        final State up;

        State(int kind, int n, String end, Syntax inner, State up) {
            this.kind = kind;
            this.n = n;
            this.end = end;
            this.inner = inner;
            this.up = up;
        }

        int depth() {
            int d = 0;
            for (State s = this; s != null; s = s.up) d++;
            return d;
        }

        @Override
        public boolean equals(Object o) {
            if (o == this) return true;
            if (!(o instanceof State)) return false;
            State s = (State) o;
            return s.kind == kind && s.n == n && s.inner == inner && Objects.equals(s.end, end) && Objects.equals(s.up, up);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, n, end, up);
        }
    }

    public final String name;
    /** How a comment to the end of the line starts; null if there is none. */
    public String comment;
    /** How a comment in the middle starts and ends; null if there is none. */
    public String open, close;
    /** A line that ends with one of these makes the next one start further in. Spaces are between them. */
    public String deeper = "{ ( [";
    /** So does a line that starts with one of these words, unless it ends with "end" or the like. */
    public String starters = "";

    Syntax(String name) {
        this.name = name;
    }

    /**
     * Colors the characters of s from one position to another, which is the end of the line, or, if more is set, just a
     * place where a very long line was cut. Gives the state for what follows.
     */
    abstract State run(String s, int from, int to, State state, boolean more, Tokens out);

    public final State line(String s, State state, Tokens out) {
        return run(s, 0, s.length(), state, false, out);
    }

    static boolean at(String s, int i, int to, String what) {
        return i + what.length() <= to && s.startsWith(what, i);
    }

    static int spaces(String s, int i, int to) {
        while (i < to && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
        return i;
    }

    static boolean letter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_' || c > 127 && Character.isLetter(c);
    }

    static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    static boolean space(char c) {
        return c == ' ' || c == '\t';
    }

    /** Plain text. */
    static final Syntax NONE = new Syntax("Plain text") {
        @Override
        State run(String s, int from, int to, State state, boolean more, Tokens out) {
            return State.CLEAR;
        }
    };
}
