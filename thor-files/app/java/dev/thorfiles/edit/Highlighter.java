package dev.thorfiles.edit;

import dev.thorfiles.fs.Stop;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Keeps track of what is open at the end of each line, so that any line can be colored without looking at all of the
 * text again. A change only costs the lines after it up to the first one that ends as it did before. The lines on the
 * screen are done at once, the rest on another thread.
 */
public final class Highlighter {
    /** Something that a line declares: a class, a method, a chapter. */
    public static final class Symbol {
        public final int line, depth;
        public final String name, what;

        Symbol(int line, int depth, String name, String what) {
            this.line = line;
            this.depth = depth;
            this.name = name;
            this.what = what;
        }
    }

    /** Lines up to this length are colored as a whole; longer ones piece by piece. */
    static final int LONG = 8192;
    /** Nothing behind this is colored in one line. */
    static final int LONGEST = 1 << 20;
    /** With more lines than this, only what is near the screen is colored. */
    static final int MOST_LINES = 3_000_000;
    private static final int NEAR = 400, CHUNK = 4000, SYMBOLS = 5000, BLOCK = 128, QUIET_MS = 600;
    /** No more letters than this are looked at on the screen's thread, however few lines they are. */
    private static final int SOON = 1 << 18;

    /** Runs something on the screen's thread, after a while or, with 0, as soon as it can. */
    public interface Later {
        void run(Runnable what, long ms);
    }

    private final Syntax syntax;
    private final Executor worker;
    private final Later screen;
    private final Runnable changed;
    private Rope text;
    /** The state at the end of each line that was looked at. */
    private final Gap states = new Gap();
    /** Up to here, the states are right. */
    private int right;
    /**
     * Behind right, the states are those from before the last changes. A line from here on that ends as it did then
     * makes all after it right again. Lines in front of it may follow from different changes.
     */
    private int settled;
    /** All lines had their state once. */
    private boolean full;
    private volatile int version;
    private boolean working, waiting, closed;
    private long quietSince;
    private List<Symbol> symbols = new ArrayList<>();
    private boolean symbolsOld = true;
    private Consumer<List<Symbol>> symbolsOut;
    /** States inside of very long lines, one for each piece. */
    private final Map<Integer, List<Syntax.State>> inside = new LinkedHashMap<>();

    /** changed is called on the screen's thread when colors may be different now. */
    public Highlighter(Syntax syntax, Rope text, Executor worker, Later screen, Runnable changed) {
        this.syntax = syntax;
        this.text = text;
        this.worker = worker;
        this.screen = screen;
        this.changed = changed;
        work();
    }

    public Syntax syntax() {
        return syntax;
    }

    public void close() {
        closed = true;
        version++;
    }

    /** Takes over a change of the text. */
    public void change(TextDoc.Change c, Rope after) {
        text = after;
        version++;
        inside.clear();
        symbolsOld = true;
        states.replace(c.firstLine, c.linesRemoved + 1, c.linesAdded + 1);
        guessed = -1;
        int more = c.linesAdded - c.linesRemoved;
        // Where the lines that were looked at since the last change meet older ones, nothing follows from anything.
        if (right < text.lines() - more) settled = Math.max(settled, right);
        if (settled > c.firstLine + c.linesRemoved) settled += more;
        settled = Math.max(settled, c.firstLine + c.linesAdded);
        right = Math.min(right, c.firstLine);
        quietSince = System.currentTimeMillis();
        work();
    }

    /** The colors of a line, or of the piece of a very long one that starts at a multiple of {@link #LONG}. */
    public void tokens(int line, String piece, int pieceStart, boolean last, Tokens out) {
        out.clear();
        if (syntax == Syntax.NONE || pieceStart >= LONGEST) return;
        Syntax.State before = before(line);
        if (pieceStart == 0) {
            syntax.run(piece, 0, piece.length(), before, !last, out);
            return;
        }
        List<Syntax.State> known = inside.get(line);
        if (known == null) {
            if (inside.size() > 8) inside.clear();
            inside.put(line, known = new ArrayList<>());
        }
        int n = pieceStart / LONG, start = text.lineStart(line);
        Tokens none = new Tokens();
        while (known.size() < n) {
            int k = known.size();
            String s = (k > 0 ? " " : "") + text.text(start + k * LONG, start + (k + 1) * LONG);
            none.clear();
            known.add(syntax.run(s, k > 0 ? 1 : 0, s.length(), k == 0 ? before : known.get(k - 1), true, none));
        }
        none.clear();
        syntax.run(" " + piece, 1, piece.length() + 1, known.get(n - 1), !last, none);
        for (int i = 0; i < none.count(); i++) out.add(none.from(i) - 1, none.to(i) - 1, none.kind(i));
    }

    /** What is open where a line starts. */
    private Syntax.State before(int line) {
        if (line == 0) return null;
        if (line > right && line - right <= NEAR && letters(right, line) <= SOON) advance(line);
        if (line <= right) return states.get(line - 1);
        // Most often it is still what it was before the change, or nothing is open.
        Syntax.State s = line - 1 < states.size() ? states.get(line - 1) : null;
        return s != null ? s : guess(line);
    }

    private int guessed = -1;
    private final Syntax.State[] guesses = new Syntax.State[BLOCK];

    /** Assumes that nothing is open a good way above. */
    private Syntax.State guess(int line) {
        int block = (line - 1) / BLOCK;
        if (guessed != block) {
            int from = Math.max(0, (block - 1) * BLOCK), to = Math.min(text.lines(), (block + 1) * BLOCK);
            if (letters(from, to) > SOON) return Syntax.State.CLEAR;
            Syntax.State s = Syntax.State.CLEAR;
            Tokens none = new Tokens();
            for (int i = from; i < to; i++) {
                s = end(text, i, i == 0 ? null : s, none);
                if (i >= block * BLOCK) guesses[i % BLOCK] = s;
            }
            guessed = block;
        }
        return guesses[(line - 1) % BLOCK];
    }

    private int letters(int from, int to) {
        return (to < text.lines() ? text.lineStart(to) : text.length()) - text.lineStart(from);
    }

    private void advance(int line) {
        Tokens none = new Tokens();
        while (right < line && right < text.lines()) {
            Syntax.State s = end(text, right, right == 0 ? null : states.get(right - 1), none);
            boolean same = full && right >= settled && s.equals(states.get(right));
            states.set(right++, s);
            if (same) right = text.lines();
        }
        finish();
    }

    private void finish() {
        if (right < text.lines()) return;
        full = true;
        settled = 0;
    }

    private Syntax.State end(Rope t, int line, Syntax.State s, Tokens out) {
        int from = t.lineStart(line);
        return end(syntax, t.text(from, Math.min(t.lineEnd(line), from + LONGEST)), s, out);
    }

    private static Syntax.State end(Syntax syntax, String l, Syntax.State s, Tokens out) {
        out.clear();
        if (l.length() <= LONG) return syntax.line(l, s, out);
        for (int at = 0; at < l.length(); at += LONG) {
            // What starts a line can't start behind its first piece.
            String p = (at > 0 ? " " : "") + l.substring(at, Math.min(l.length(), at + LONG));
            s = syntax.run(p, at > 0 ? 1 : 0, p.length(), s, at + LONG < l.length(), out);
            if (at > 0) out.clear();
        }
        return s;
    }

    // ---------- the rest, on another thread ----------

    private void work() {
        if (working || closed || syntax == Syntax.NONE || text.lines() > MOST_LINES) return;
        if (right >= text.lines()) {
            if (!symbolsOld || symbolsOut == null) return;
            long quiet = System.currentTimeMillis() - quietSince;
            if (quiet < QUIET_MS) {
                if (!waiting) {
                    waiting = true;
                    screen.run(() -> {
                        waiting = false;
                        work();
                    }, QUIET_MS - quiet + 1);
                }
                return;
            }
        }
        working = true;
        int v = version, from = right;
        Rope t = text;
        if (from >= t.lines()) {
            elsewhere(() -> {
                List<Symbol> list = list(t, v);
                screen.run(() -> {
                    working = false;
                    if (list != null && v == version) {
                        symbols = list;
                        symbolsOld = false;
                        if (symbolsOut != null) symbolsOut.accept(list);
                    } else {
                        work();
                    }
                }, 0);
            });
            return;
        }
        Syntax.State start = from == 0 ? null : states.get(from - 1);
        int n = Math.min(CHUNK, t.lines() - from);
        elsewhere(() -> {
            Syntax.State[] got = new Syntax.State[n];
            Tokens none = new Tokens();
            Syntax.State s = start;
            Rope.Lines lines = new Rope.Lines(t, from, LONGEST);
            boolean whole = true;
            for (int i = 0; i < n; i++) {
                if (v != version) {
                    whole = false;
                    break;
                }
                got[i] = s = end(syntax, lines.next(), from + i == 0 ? null : s, none);
            }
            boolean done = whole;
            screen.run(() -> {
                working = false;
                if (done && v == version && !closed) take(from, got);
                work();
            }, 0);
        });
    }

    /**
     * Runs on the other thread. The file of a large text can be closed while its lines are being read there, and that only
     * ends the colors. working stays true then, so nothing is tried again.
     */
    private void elsewhere(Runnable r) {
        worker.execute(() -> {
            try {
                r.run();
            } catch (RuntimeException | OutOfMemoryError | StackOverflowError e) {
                // The text shows without colors.
            }
        });
    }

    private void take(int from, Syntax.State[] got) {
        boolean different = false;
        for (int i = 0; i < got.length; i++) {
            int line = from + i;
            if (line < right) continue;
            boolean had = line < states.size() && states.get(line) != null, same = had && got[i].equals(states.get(line));
            if (!same && (had || got[i] != Syntax.State.CLEAR)) different = true;
            states.set(line, got[i]);
            right = line + 1;
            if (same && full && line >= settled) {
                right = text.lines();
                break;
            }
        }
        finish();
        if (different) changed.run();
    }

    // ---------- the outline ----------

    /** Hands over all names that the text declares, now and after each change, on the screen's thread. */
    public void outline(Consumer<List<Symbol>> out) {
        symbolsOut = out;
        if (out == null) return;
        if (!symbolsOld) out.accept(symbols);
        else work();
    }

    private List<Symbol> list(Rope t, int v) {
        return symbols(syntax, t, () -> v != version);
    }

    interface Check {
        boolean stopped();
    }

    static List<Symbol> symbols(Syntax syntax, Rope t, Check stop) {
        List<Symbol> out = new ArrayList<>();
        int[] indents = new int[64];
        int depth = 0;
        Syntax.State s = null;
        Tokens k = new Tokens();
        Rope.Lines lines = new Rope.Lines(t, 0, LONG);
        int i = -1;
        for (String l = lines.next(); l != null && out.size() < SYMBOLS; l = lines.next()) {
            i++;
            if ((i & 255) == 0 && stop.stopped()) return null;
            k.clear();
            s = syntax.line(l, s, k);
            if (k.nameFrom < 0) continue;
            int indent;
            if (k.what != null && k.what.startsWith("#") && !k.what.startsWith("#d")) {
                indent = k.what.length();
            } else {
                indent = 0;
                for (int c = 0; c < l.length() && Syntax.space(l.charAt(c)); c++) indent += l.charAt(c) == '\t' ? 4 : 1;
                indent++;
            }
            while (depth > 0 && indents[depth - 1] >= indent) depth--;
            out.add(new Symbol(i, depth, l.substring(k.nameFrom, Math.min(k.nameTo, k.nameFrom + 200)).trim(), k.what));
            if (depth < indents.length) indents[depth++] = indent;
        }
        return out;
    }

    /** One state for each line, in an array with a gap where the last change was. */
    private static final class Gap {
        private Syntax.State[] a = new Syntax.State[256];
        private int start, end = 256;

        int size() {
            return a.length - (end - start);
        }

        Syntax.State get(int i) {
            return a[i < start ? i : i + end - start];
        }

        void set(int i, Syntax.State s) {
            if (i < size()) {
                a[i < start ? i : i + end - start] = s;
            } else {
                move(size());
                while (size() <= i) {
                    room(1);
                    a[start++] = null;
                }
                a[i] = s;
            }
        }

        private void move(int to) {
            if (to < start) {
                int n = start - to;
                System.arraycopy(a, to, a, end - n, n);
                start -= n;
                end -= n;
            } else if (to > start) {
                int n = to - start;
                System.arraycopy(a, end, a, start, n);
                start += n;
                end += n;
            }
            Arrays.fill(a, start, Math.min(end, start + 64), null);
        }

        private void room(int n) {
            if (end - start >= n) return;
            int size = size(), more = Math.max(size + n + 256, size * 2), back = a.length - end;
            Syntax.State[] b = new Syntax.State[more];
            System.arraycopy(a, 0, b, 0, start);
            System.arraycopy(a, end, b, more - back, back);
            a = b;
            end = more - back;
        }

        /** Lines went and came. The last new one keeps the state of the last old one. */
        void replace(int at, int removed, int added) {
            if (at >= size()) return;
            removed = Math.min(removed, size() - at);
            Syntax.State last = get(at + removed - 1);
            move(at);
            end += removed;
            room(added);
            for (int i = 0; i < added; i++) a[start++] = i == added - 1 ? last : null;
        }
    }
}
