package dev.thorfiles.edit;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.CompletionInfo;
import android.view.inputmethod.CorrectionInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.SurroundingText;

/** What a keyboard app does with the text of a {@link CodeView}. It only ever gets to see what is around the caret. */
final class Typist extends BaseInputConnection {
    private static final int AROUND = 4000;

    private final CodeView view;

    Typist(CodeView view) {
        super(view, true);
        this.view = view;
    }

    private interface Change {
        void run(TextDoc d);
    }

    /** What a keyboard app asked for can come when the view is gone already and the file is closed. It gets an empty text then. */
    private TextDoc doc() {
        return view.isAttachedToWindow() ? view.doc() : new TextDoc(Rope.EMPTY, Encoding.UTF_8, LineEnd.LF);
    }

    private boolean change(Change c) {
        if (!view.isAttachedToWindow()) return false;
        view.byKeyboard = true;
        beginBatchEdit();
        try {
            c.run(doc());
        } finally {
            view.byKeyboard = false;
            endBatchEdit();
        }
        view.invalidate();
        return true;
    }

    private void open(int from, int to) {
        boolean some = from < to;
        view.openFrom = some ? from : -1;
        view.openTo = some ? to : -1;
    }

    @Override
    public boolean beginBatchEdit() {
        view.batch++;
        return true;
    }

    @Override
    public boolean endBatchEdit() {
        if (view.batch > 0 && --view.batch == 0) view.tellKeyboard();
        return view.batch > 0;
    }

    @Override
    public void closeConnection() {
        super.closeConnection();
        view.batch = 0;
        open(0, 0);
        view.invalidate();
    }

    // Reading.

    @Override
    public CharSequence getTextBeforeCursor(int n, int flags) {
        TextDoc d = doc();
        return d.text().text(Math.max(0, d.from() - Math.min(n, AROUND)), d.from());
    }

    @Override
    public CharSequence getTextAfterCursor(int n, int flags) {
        TextDoc d = doc();
        return d.text().text(d.to(), Math.min(d.text().length(), d.to() + Math.min(n, AROUND)));
    }

    @Override
    public CharSequence getSelectedText(int flags) {
        TextDoc d = doc();
        return !d.selected() || d.to() - d.from() > AROUND * 10 ? null : d.text().text(d.from(), d.to());
    }

    @Override
    public SurroundingText getSurroundingText(int before, int after, int flags) {
        TextDoc d = doc();
        int a = Math.max(0, d.from() - Math.min(before, AROUND)), z = Math.min(d.text().length(), d.to() + Math.min(after, AROUND));
        if (z - a > AROUND * 20) return null;
        return new SurroundingText(d.text().text(a, z), d.from() - a, d.to() - a, a);
    }

    @Override
    public int getCursorCapsMode(int types) {
        TextDoc d = doc();
        CharSequence s = getTextBeforeCursor(200, 0);
        return d.from() == 0 ? TextUtils.getCapsMode("", 0, types) : TextUtils.getCapsMode(s, s.length(), types);
    }

    @Override
    public ExtractedText getExtractedText(ExtractedTextRequest request, int flags) {
        TextDoc d = doc();
        int a = Math.max(0, d.from() - AROUND), z = Math.min(d.text().length(), d.to() + AROUND);
        if (z - a > AROUND * 20) return null;
        ExtractedText t = new ExtractedText();
        t.text = d.text().text(a, z);
        t.startOffset = a;
        t.partialStartOffset = t.partialEndOffset = -1;
        t.selectionStart = d.from() - a;
        t.selectionEnd = d.to() - a;
        return t;
    }

    // Writing.

    @Override
    public boolean commitText(CharSequence text, int caret) {
        return change(d -> {
            String s = text.toString();
            boolean open = view.openFrom >= 0;
            if (!open && s.equals("\n")) {
                view.typing().newLine();
            } else if (!open && s.length() == 1) {
                view.typing().type(s);
            } else {
                put(d, s, caret);
            }
            open(0, 0);
        });
    }

    /** Takes the place of what is still open, or of the selection. Gives where it starts. */
    private int put(TextDoc d, String s, int caret) {
        int from = view.openFrom >= 0 ? view.openFrom : d.from(), to = view.openFrom >= 0 ? view.openTo : d.to();
        d.replace(from, to, d.end().in(s), TextDoc.Kind.TYPE);
        int end = d.caret();
        if (caret != 1) d.moveTo(caret > 0 ? end + caret - 1 : from + caret);
        return from;
    }

    @Override
    public boolean setComposingText(CharSequence text, int caret) {
        return change(d -> {
            String s = text.toString();
            int from = put(d, s, 1);
            int end = d.caret();
            if (caret != 1) d.moveTo(caret > 0 ? end + caret - 1 : from + caret);
            open(from, end);
        });
    }

    @Override
    public boolean setComposingRegion(int a, int b) {
        return change(d -> {
            int n = d.text().length();
            open(Math.max(0, Math.min(n, Math.min(a, b))), Math.max(0, Math.min(n, Math.max(a, b))));
        });
    }

    @Override
    public boolean finishComposingText() {
        if (view.openFrom < 0) return true;
        return change(d -> open(0, 0));
    }

    @Override
    public boolean deleteSurroundingText(int before, int after) {
        return delete(before, after, false);
    }

    @Override
    public boolean deleteSurroundingTextInCodePoints(int before, int after) {
        return delete(before, after, true);
    }

    private boolean delete(int before, int after, boolean points) {
        return change(d -> {
            int from = d.from(), to = d.to();
            if (view.openFrom >= 0) {
                from = Math.min(from, view.openFrom);
                to = Math.max(to, view.openTo);
            }
            Rope t = d.text();
            int a = from, z = to;
            if (points) {
                for (int i = 0; i < before && a > 0; i++) a = TextDoc.snap(t, a - 1);
                for (int i = 0; i < after && z < t.length(); i++) z += Character.isHighSurrogate(t.charAt(z)) && z + 1 < t.length() ? 2 : 1;
            } else {
                a = TextDoc.snap(t, Math.max(0, from - before));
                z = Math.min(t.length(), to + after);
            }
            if (z > to) {
                int anchor = d.anchor(), caret = d.caret();
                d.replace(to, z, "", TextDoc.Kind.DELETE);
                d.select(anchor, caret);
            }
            if (a < from) {
                int by = from - a, anchor = d.anchor(), caret = d.caret();
                d.replace(a, from, "", TextDoc.Kind.DELETE);
                d.select(anchor - by, caret - by);
                if (view.openFrom >= 0) open(view.openFrom - by, view.openTo - by);
            }
        });
    }

    @Override
    public boolean setSelection(int a, int b) {
        return change(d -> {
            d.select(a, b);
            view.reveal(b, false);
        });
    }

    @Override
    public boolean sendKeyEvent(KeyEvent e) {
        return view.key(e) || super.sendKeyEvent(e);
    }

    @Override
    public boolean performEditorAction(int action) {
        return change(d -> view.typing().newLine());
    }

    @Override
    public boolean performContextMenuAction(int id) {
        switch (id) {
            case android.R.id.selectAll:
                return view.command(KeyEvent.KEYCODE_A, false);
            case android.R.id.cut:
                return view.command(KeyEvent.KEYCODE_X, false);
            case android.R.id.copy:
                return view.command(KeyEvent.KEYCODE_C, false);
            case android.R.id.paste:
            case android.R.id.pasteAsPlainText:
                return view.command(KeyEvent.KEYCODE_V, false);
            case android.R.id.undo:
                return view.command(KeyEvent.KEYCODE_Z, false);
            case android.R.id.redo:
                return view.command(KeyEvent.KEYCODE_Y, false);
            default:
                return false;
        }
    }

    @Override
    public boolean commitCompletion(CompletionInfo c) {
        return c != null && c.getText() != null && commitText(c.getText(), 1);
    }

    /** It only tells about a change that comes with commitText as well. */
    @Override
    public boolean commitCorrection(CorrectionInfo c) {
        return true;
    }

    @Override
    public boolean performPrivateCommand(String action, Bundle data) {
        return false;
    }
}
