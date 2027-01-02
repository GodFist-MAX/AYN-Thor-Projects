package dev.thorfiles.edit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * A text that is being edited: the text itself, the selection, and every step back. Only one thread changes it; others
 * may read the {@link Rope} that {@link #text()} gives them. Every change also goes to the log, from which the same
 * document comes back after Android ended the app.
 */
public final class TextDoc {
    public interface Watcher {
        /** The text changed. Lines from firstLine to firstLine + linesRemoved became firstLine to firstLine + linesAdded. */
        void changed(Change c);

        /** Only the caret or the selection moved. */
        void moved();

        /** Something else is different: saved or not, the encoding, the kind of line breaks. */
        default void state() {
        }
    }

    public static final class Change {
        public final int from, removed, added, firstLine, linesRemoved, linesAdded;

        Change(Rope before, Rope after, int from, int removed, int added) {
            this.from = from;
            this.removed = removed;
            this.added = added;
            firstLine = Math.min(before.lineAt(from), after.lineAt(from));
            int gone = before.lineAt(from + removed) - firstLine;
            int more = after.lines() - before.lines();
            // A \r that meets a \n makes two breaks one, which can move the edge of the change by a line.
            if (gone + more < 0) gone = -more;
            linesRemoved = gone;
            linesAdded = gone + more;
        }
    }

    /** What the log hears. */
    interface Log {
        void replace(int from, int to, String with, boolean joined, int caret);

        void edits(Edits e, int anchor, int caret);

        void ends(LineEnd to);

        void encoding(Encoding e);

        void undo();

        void redo();
    }

    public enum Kind { TYPE, DELETE, OTHER }

    private static final class Step {
        final Rope before;
        Rope after;
        int from, removed, added;
        final int anchorBefore, caretBefore;
        int anchorAfter, caretAfter;
        final LineEnd endBefore;
        LineEnd endAfter;
        final Kind kind;
        long time;

        Step(Rope before, int anchor, int caret, LineEnd end, Kind kind) {
            this.before = before;
            anchorBefore = anchor;
            caretBefore = caret;
            endBefore = endAfter = end;
            this.kind = kind;
        }
    }

    private static final int HISTORY = 3000;
    private static final long PAUSE_MS = 1500;

    private Rope text;
    private int anchor, caret;
    private LineEnd end;
    private Encoding encoding;
    private Rope savedText;
    private Encoding savedEncoding;
    private final ArrayDeque<Step> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private final List<Watcher> watchers = new ArrayList<>();
    private Log log;
    /** The next change starts a new step, also if it continues the last one. */
    private boolean broken = true;

    public TextDoc(Rope text, Encoding encoding, LineEnd end) {
        this.text = text;
        this.encoding = encoding;
        this.end = end;
        savedText = text;
        savedEncoding = encoding;
    }

    void setLog(Log log) {
        this.log = log;
    }

    public void watch(Watcher w) {
        watchers.add(w);
    }

    public void unwatch(Watcher w) {
        watchers.remove(w);
    }

    public Rope text() {
        return text;
    }

    public Encoding encoding() {
        return encoding;
    }

    public LineEnd end() {
        return end;
    }

    // ---------- selection ----------

    /** The end of the selection that stays when Shift and an arrow move the other one. */
    public int anchor() {
        return anchor;
    }

    public int caret() {
        return caret;
    }

    public int from() {
        return Math.min(anchor, caret);
    }

    public int to() {
        return Math.max(anchor, caret);
    }

    public boolean selected() {
        return anchor != caret;
    }

    public void select(int anchor, int caret) {
        anchor = snap(text, anchor);
        caret = snap(text, caret);
        if (anchor == this.anchor && caret == this.caret) return;
        this.anchor = anchor;
        this.caret = caret;
        broken = true;
        for (Watcher w : watchers.toArray(new Watcher[0])) w.moved();
    }

    public void moveTo(int at) {
        select(at, at);
    }

    /** Never between \r and \n, nor in the middle of a pair of surrogates. */
    static int snap(Rope t, int at) {
        at = Math.max(0, Math.min(at, t.length()));
        if (at == 0 || at == t.length()) return at;
        char c = t.charAt(at);
        if (c == '\n' && t.charAt(at - 1) == '\r' || Character.isLowSurrogate(c) && Character.isHighSurrogate(t.charAt(at - 1))) return at - 1;
        return at;
    }

    // ---------- changes ----------

    /** What is typed next becomes a step of its own, so that undo can go back to the text as it is now. */
    public void split() {
        broken = true;
    }

    /** Replaces a part of the text. Line breaks in the new text become the ones that this file uses. */
    public void replace(int from, int to, CharSequence with, Kind kind) {
        String s = end.in(with);
        if (from == to && s.isEmpty()) return;
        long now = System.currentTimeMillis();
        boolean join = joins(from, to, s, kind, now);
        apply(from, to, s, kind, join, now);
        if (log != null) log.replace(from, to, s, join, caret);
    }

    private boolean joins(int from, int to, String with, Kind kind, long now) {
        Step last = undo.peek();
        if (broken || last == null || kind == Kind.OTHER || last.kind != kind || last.after != text || now - last.time > PAUSE_MS) return false;
        if (text == savedText || to < last.from || from > last.from + last.added) return false;
        return kind == Kind.DELETE || with.indexOf(end.text) < 0 || with.length() > end.text.length();
    }

    /** One step for the log and its replay. */
    void apply(int from, int to, String with, Kind kind, boolean join, long now) {
        Rope before = text;
        Rope after = before.replace(from, to, with);
        Step s;
        if (join && !undo.isEmpty()) {
            s = undo.peek();
            // The joined step covers everything from the first to the last place that either of them touched.
            int start = Math.min(s.from, from), stop = Math.max(s.from + s.added, to);
            int removed = stop - start - s.added + s.removed;
            int added = stop - start - (to - from) + with.length();
            s.from = start;
            s.removed = removed;
            s.added = added;
        } else {
            s = new Step(before, anchor, caret, end, kind);
            s.from = from;
            s.removed = to - from;
            s.added = with.length();
            push(s);
        }
        s.after = after;
        s.time = now;
        text = after;
        anchor = caret = snap(after, from + with.length());
        s.anchorAfter = anchor;
        s.caretAfter = caret;
        broken = false;
        redo.clear();
        tell(new Change(before, after, from, to - from, with.length()));
    }

    private void push(Step s) {
        undo.push(s);
        if (undo.size() > HISTORY) undo.removeLast();
    }

    /** Makes many changes as one step. */
    public void edit(Edits e, int anchor, int caret) {
        if (e.count() == 0) {
            select(anchor, caret);
            return;
        }
        adopt(text, e.apply(text), e, anchor, caret);
    }

    /**
     * Takes over changes that another thread made from the text it was given. False if the text has changed since then.
     */
    public boolean adopt(Rope from, Rope result, Edits e, int anchor, int caret) {
        if (from != text) return false;
        take(result, e, anchor, caret, end);
        if (log != null) log.edits(e, this.anchor, this.caret);
        return true;
    }

    void take(Rope after, Edits e, int anchor, int caret, LineEnd endAfter) {
        Rope before = text;
        Step s = new Step(before, this.anchor, this.caret, end, Kind.OTHER);
        s.endAfter = end = endAfter;
        s.from = e.from(0);
        int stop = e.to(e.count() - 1);
        s.removed = stop - s.from;
        s.added = (int) (stop + e.grown()) - s.from;
        s.after = after;
        text = after;
        this.anchor = snap(after, anchor);
        this.caret = snap(after, caret);
        s.anchorAfter = this.anchor;
        s.caretAfter = this.caret;
        push(s);
        redo.clear();
        broken = true;
        tell(new Change(before, after, s.from, s.removed, s.added));
    }

    /** All line breaks that aren't of this kind, as changes. */
    public static Edits toEnds(Rope text, LineEnd to) {
        Edits e = new Edits();
        Rope.Walk walk = new Rope.Walk(text, 0);
        boolean cr = false;
        int at = 0;
        for (Rope.Leaf leaf = walk.next(); leaf != null; leaf = walk.next()) {
            String s = leaf.once();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (cr) {
                    cr = false;
                    if (c == '\n') {
                        if (to != LineEnd.CRLF) e.add(at + i - 1, at + i + 1, to.text);
                        continue;
                    }
                    if (to != LineEnd.CR) e.add(at + i - 1, at + i, to.text);
                }
                if (c == '\r') cr = true;
                else if (c == '\n' && to != LineEnd.LF) e.add(at + i, at + i + 1, to.text);
            }
            at += s.length();
        }
        if (cr && to != LineEnd.CR) e.add(at - 1, at, to.text);
        return e;
    }

    /** Ends every line this way, and new ones as well. */
    public void setEnd(LineEnd to) {
        Edits e = toEnds(text, to);
        adoptEnds(text, e.count() > 0 ? e.apply(text) : text, e, to);
    }

    /** The same with {@link #toEnds} done on another thread. False if the text has changed since then. */
    public boolean adoptEnds(Rope from, Rope result, Edits e, LineEnd to) {
        if (from != text) return false;
        if (e.count() > 0) take(result, e, e.moved(anchor, false), e.moved(caret, false), to);
        else end = to;
        if (log != null) log.ends(to);
        tellState();
        return true;
    }

    /** The encoding to save in. The text stays as it is. */
    public void setEncoding(Encoding e) {
        if (e.equals(encoding)) return;
        encoding = e;
        if (log != null) log.encoding(e);
        tellState();
    }

    // ---------- back and forth ----------

    public boolean canUndo() {
        return !undo.isEmpty();
    }

    public boolean canRedo() {
        return !redo.isEmpty();
    }

    public void undo() {
        if (undo.isEmpty()) return;
        Step s = undo.pop();
        redo.push(s);
        text = s.before;
        anchor = s.anchorBefore;
        caret = s.caretBefore;
        end = s.endBefore;
        broken = true;
        if (log != null) log.undo();
        tell(new Change(s.after, s.before, s.from, s.added, s.removed));
    }

    public void redo() {
        if (redo.isEmpty()) return;
        Step s = redo.pop();
        undo.push(s);
        text = s.after;
        anchor = s.anchorAfter;
        caret = s.caretAfter;
        end = s.endAfter;
        broken = true;
        if (log != null) log.redo();
        tell(new Change(s.before, s.after, s.from, s.removed, s.added));
    }

    private void tell(Change c) {
        for (Watcher w : watchers.toArray(new Watcher[0])) w.changed(c);
    }

    private void tellState() {
        for (Watcher w : watchers.toArray(new Watcher[0])) w.state();
    }

    // ---------- saved or not ----------

    public boolean unsaved() {
        return text != savedText || !encoding.equals(savedEncoding);
    }

    /** This text, in this encoding, is now in the file. */
    void markSaved(Rope text, Encoding encoding) {
        savedText = text;
        savedEncoding = encoding;
        tellState();
    }

    /** The text as it is in the file. */
    public Rope saved() {
        return savedText;
    }
}
