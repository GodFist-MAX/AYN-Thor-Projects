package dev.thorfiles.ui;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.fs.FilePath;

import java.util.function.Consumer;

/**
 * A text field with its label above it and, when something is wrong, one line below it that says what. A tap brings
 * Android's keyboard, the A button the app's own one for the controller.
 */
public class Field extends LinearLayout implements PadView {
    protected final Kit k;
    protected final EditText edit;
    private final LinearLayout box;
    private final TextView label, error;
    private Runnable done;
    private PadKeys keys;

    Field(Kit k, String name, String text) {
        super(k.context);
        this.k = k;
        setOrientation(VERTICAL);
        label = k.text(Type.NOTE, name, k.look.dim);
        label.setPadding(k.dp(4), 0, k.dp(4), k.dp(5));
        label.setVisibility(name == null || name.isEmpty() ? GONE : VISIBLE);
        addView(label);

        edit = new EditText(k.context);
        Type.BODY.on(edit);
        edit.setText(text);
        edit.setContentDescription(name);
        edit.setTextColor(k.look.text);
        edit.setHintTextColor(k.look.dim);
        edit.setHighlightColor(k.mark());
        edit.setBackground(null);
        edit.setPadding(k.dp(14), k.dp(11), k.dp(14), k.dp(11));
        edit.setMinHeight(k.dp(46));
        edit.setGravity(Gravity.CENTER_VERTICAL);
        edit.setSaveEnabled(false);
        edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        edit.setDefaultFocusHighlightEnabled(false);
        GradientDrawable cursor = new GradientDrawable();
        cursor.setColor(k.accent);
        cursor.setSize(k.dp(2), 0);
        edit.setTextCursorDrawable(cursor);
        kind(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setOnEditorActionListener((v, action, event) -> {
            finish();
            return true;
        });
        edit.setOnFocusChangeListener((v, has) -> {
            if (!has && keys != null && keys.isOpen()) keys.close();
            if (!has) keys = null;
            edge();
        });

        box = new LinearLayout(k.context);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(edit, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        addView(box, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        error = k.text(Type.NOTE, "", k.look.bad);
        error.setPadding(k.dp(4), k.dp(5), k.dp(4), 0);
        error.setVisibility(GONE);
        addView(error);
        edge();
    }

    private void edge() {
        boolean wrong = error != null && isWrong();
        GradientDrawable g = new GradientDrawable();
        g.setColor(k.look.field);
        g.setCornerRadius(k.dp(11));
        boolean typing = edit.isFocused();
        g.setStroke(k.dp(typing ? 2 : 1.2), wrong ? k.look.bad : typing ? k.accent : k.look.edge);
        box.setBackground(g);
    }

    /** Something at the end of the box, such as a button. */
    protected final void add(View v) {
        box.addView(v);
    }

    /** One of {@link InputType}'s kinds. */
    public Field kind(int inputType) {
        edit.setRawInputType(inputType);
        edit.setInputType(inputType);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        boolean lines = (inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
        edit.setSingleLine(!lines);
        edit.setSelection(edit.length()); // Android goes to the start with each of these calls.
        Type.BODY.on(edit);
        return this;
    }

    public Field number() {
        return kind(InputType.TYPE_CLASS_NUMBER);
    }

    /** For addresses, paths and keys. */
    public Field mono() {
        Type.MONO.on(edit);
        return this;
    }

    public Field lines(int least, int most) {
        kind(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setMinLines(least);
        edit.setMaxLines(most);
        edit.setGravity(Gravity.TOP);
        return this;
    }

    public Field hint(String s) {
        edit.setHint(s);
        return this;
    }

    public String text() {
        return edit.getText().toString();
    }

    public void set(String s) {
        edit.setText(s);
        edit.setSelection(edit.length());
    }

    /** Selects the name without its ending, so that typing keeps the ending. */
    public Field selectStem() {
        edit.setSelection(0, Math.min(edit.length(), FilePath.stem(text()).length()));
        return this;
    }

    public Field selectAll() {
        edit.selectAll();
        return this;
    }

    /** Says what is wrong, in one sentence. Null for nothing. It goes away as soon as the text changes. */
    public Field error(String s) {
        error.setText(s);
        error.setVisibility(s == null ? GONE : VISIBLE);
        edge();
        if (s != null) post(this::reveal);
        return this;
    }

    /** Scrolls so that the box and what stands below it can be seen. */
    private void reveal() {
        requestRectangleOnScreen(new Rect(0, box.getTop() - k.dp(3), getWidth(), getHeight()), false);
    }

    /** The same for the field in there that somebody types in. */
    static void revealTyped(ViewGroup in) {
        for (ViewParent p = in.findFocus() == null ? null : in.findFocus().getParent(); p != null && p != in; p = p.getParent()) {
            if (p instanceof Field) in.post(((Field) p)::reveal);
        }
    }

    public Field onChange(Consumer<String> changed) {
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (isWrong()) error(null);
                changed.accept(s.toString());
            }
        });
        return this;
    }

    /** Runs when the user is done with typing. */
    public Field onDone(Runnable r) {
        done = r;
        return this;
    }

    /** Begins with typing, with the keyboard that fits what the user has in the hands. */
    public void type() {
        Stage s = stage();
        if (s != null && s.ringShows()) typeWithPad();
        else typeWithTouch();
    }

    private void typeWithTouch() {
        edit.setShowSoftInputOnFocus(true);
        edit.requestFocus();
        Context c = getContext();
        edit.post(() -> c.getSystemService(InputMethodManager.class).showSoftInput(edit, 0));
    }

    private void typeWithPad() {
        typeAgain();
        edit.setShowSoftInputOnFocus(false);
        edit.requestFocus();
        keys = new PadKeys(this);
        keys.show();
    }

    /** The controller's keyboard opens, maybe after a mistake. */
    void typeAgain() {
    }

    final boolean isWrong() {
        return error.getVisibility() == VISIBLE;
    }

    /** Begins with typing when this is a letter from a keyboard. The letter itself comes after that. */
    final void letter(KeyEvent e) {
        boolean plain = !e.isCtrlPressed() && !e.isAltPressed() && !e.isMetaPressed();
        if (e.getAction() == KeyEvent.ACTION_DOWN && plain && e.isPrintingKey() && !edit.isFocused()) edit.requestFocus();
    }

    private Stage stage() {
        for (View v = this; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v instanceof Stage) return (Stage) v;
        }
        return null;
    }

    /** The stage gets Android's focus back, and with it the keys. */
    private static void end(Stage s, View typed) {
        if (s == null || !typed.isFocused()) typed.clearFocus();
        else s.requestFocus();
    }

    /** Ends typing and keeps the text. */
    public void stop() {
        boolean typing = edit.isFocused();
        end(stage(), edit);
        edit.setShowSoftInputOnFocus(true);
        // If another field has taken over, the keyboard is for that one now.
        if (typing) hideKeyboard(edit);
    }

    /**
     * Android's keyboard can be on the other display than the field. {@code WindowInsetsController.hide} only reaches the
     * one on the field's own display.
     */
    private static void hideKeyboard(View typed) {
        typed.getContext().getSystemService(InputMethodManager.class).hideSoftInputFromWindow(typed.getWindowToken(), 0);
    }

    final void finish() {
        stop();
        if (done != null) done.run();
    }

    final CharSequence label() {
        return label.getText();
    }

    /** Whether a text field on one of the displays is being typed in. */
    public static boolean typing() {
        for (Stage s : Stages.all()) {
            if (s.findFocus() instanceof EditText) return true;
        }
        return false;
    }

    /** Ends typing wherever it goes on. */
    public static void stopTyping() {
        for (Stage s : Stages.all()) {
            View v = s.findFocus();
            if (!(v instanceof EditText)) continue;
            end(s, v);
            hideKeyboard(v);
        }
    }

    @Override
    public boolean press(Press p) {
        boolean typing = edit.isFocused() && keys == null;
        if (p.is(Press.Key.A)) {
            if (typing) finish();
            else typeWithPad();
            return true;
        }
        if (!typing) return false;
        if (p.is(Press.Key.B)) {
            stop();
            return true;
        }
        if (p.is(Press.Key.LEFT) || p.is(Press.Key.RIGHT)) {
            int at = edit.getSelectionStart() + (p.key == Press.Key.LEFT ? -1 : 1);
            edit.setSelection(Math.max(0, Math.min(edit.length(), at)));
            return true;
        }
        if (p.key.isWay()) stop();
        return false;
    }

    /** Around the box, not around the label. */
    @Override
    public boolean ring(Rect out) {
        out.set(box.getLeft(), box.getTop(), box.getRight(), box.getBottom());
        out.inset(-k.dp(3), -k.dp(3));
        return true;
    }

    @Override
    public String hint() {
        return "Type";
    }
}
