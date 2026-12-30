package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewParent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

/** A text field with its name inside, above the text. A opens the keyboard, and A or its own key moves on. */
final class Field extends FrameLayout implements Nav.Item {
    private static Field typing;

    final EditText edit;
    private boolean lit;
    private Runnable done, changed;
    private Field next;
    /** Whether the keyboard has come up for it, so that its closing means the user is done. */
    private boolean seen;
    /** What should stay in view under the field while the user types. */
    private int below = 28;

    Field(Context ctx, String label, String hint) {
        super(ctx);
        setWillNotDraw(false);
        edit = new EditText(ctx);
        Type.set(edit, Type.MEDIUM, 34, Tone.TEXT);
        edit.setBackground(null);
        boolean named = !label.isEmpty();
        edit.setPadding(26, named ? 32 : 0, 26, 0);
        edit.setGravity(Gravity.CENTER_VERTICAL);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setHintTextColor(Tone.SOFT);
        edit.setContentDescription(label);
        edit.setDefaultFocusHighlightEnabled(false);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        action(EditorInfo.IME_ACTION_NEXT);
        addView(edit, new LayoutParams(LayoutParams.MATCH_PARENT, named ? 100 : 92));
        if (named) {
            LayoutParams p = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            p.leftMargin = 26;
            p.topMargin = 13;
            addView(Ui.text(ctx, label, Type.MEDIUM, 23, Tone.SOFT), p);
        }
        edit.setOnEditorActionListener((v, id, e) -> {
            if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true;
            done();
            return true;
        });
        // A keyboard's Enter did its work on the way down. On the way up Android would move its own focus on.
        edit.setOnKeyListener((v, k, e) -> e.getAction() == KeyEvent.ACTION_UP && (k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER));
        edit.setOnFocusChangeListener((v, on) -> {
            if (on) {
                typing = this;
                GradientDrawable caret = new GradientDrawable();
                caret.setColor(Ui.tone().accent);
                caret.setSize(5, 0);
                edit.setTextCursorDrawable(caret);
                // The highlight waits here, hidden, for when the keyboard is gone.
                Pad.touched(this);
                edit.post(this::lift);
            } else if (typing == this) {
                typing = null;
                // Unless it went on to another field, that was the end of the typing.
                edit.post(() -> {
                    if (typing == null) stop();
                });
            }
            invalidate();
        });
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (changed != null) changed.run();
            }
        });
    }

    /** The field with the keyboard, or null. */
    static Field typing() {
        if (typing != null && !typing.edit.isFocused()) typing = null;
        return typing;
    }

    Field action(int ime) {
        edit.setImeOptions(ime | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        return this;
    }

    /** For keys and IDs: no capitals, no suggestions, and nothing the keyboard learns. */
    Field literal() {
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setImeOptions(edit.getImeOptions() | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        Type.set(edit, Type.MEDIUM, 32, Tone.TEXT);
        return this;
    }

    Field text(String s) {
        edit.setText(s);
        edit.setSelection(edit.length());
        return this;
    }

    Field hint(String s) {
        edit.setHint(s);
        return this;
    }

    String text() {
        return edit.getText().toString().trim();
    }

    /** What happens when the user is done with this field. */
    Field done(Runnable r) {
        done = r;
        return this;
    }

    /** The field that follows it, with the keyboard still open. */
    Field next(Field f) {
        next = f;
        return this;
    }

    Field below(int h) {
        below = h;
        return this;
    }

    int below() {
        return below;
    }

    Field changed(Runnable r) {
        changed = r;
        return this;
    }

    void type() {
        Screens.keys(getContext(), () -> {
            Stage s = stage();
            seen = s != null && s.keyboard();
            edit.requestFocus();
            edit.setSelection(edit.length());
            getContext().getSystemService(InputMethodManager.class).showSoftInput(edit, 0);
        });
    }

    /** The keyboard came or went. */
    void keyboard(boolean open) {
        if (open) seen = true;
        else if (seen) stop();
    }

    void stop() {
        typing = null;
        getContext().getSystemService(InputMethodManager.class).hideSoftInputFromWindow(edit.getWindowToken(), 0);
        Stage stage = stage();
        if (stage != null) stage.requestFocus();
        lift();
        Screens.keysBack(getContext());
    }

    void done() {
        if (next != null) {
            next.type();
            return;
        }
        stop();
        if (done != null) done.run();
    }

    private Stage stage() {
        for (ViewParent p = getParent(); p != null; p = p.getParent()) if (p instanceof Stage) return (Stage) p;
        return null;
    }

    private void lift() {
        Stage s = stage();
        if (s != null) s.lift();
    }

    @Override
    public void navFocus(boolean on) {
        lit = on;
        invalidate();
    }

    @Override
    public void navClick() {
        type();
    }

    @Override
    public void navRect(Rect out) {
        out.set(0, 0, getWidth(), getHeight());
    }

    @Override
    protected void onDraw(Canvas c) {
        Tone t = Ui.tone();
        float w = getWidth(), h = getHeight();
        boolean on = edit.isFocused();
        Ui.round(c, 0, 0, w, h, 22, t.card);
        Ui.outline(c, 0, 0, w, h, 22, on ? 4 : 2, on ? t.accent : t.outline);
        if (lit) Ui.ring(c, 0, 0, w, h, 22);
    }
}
