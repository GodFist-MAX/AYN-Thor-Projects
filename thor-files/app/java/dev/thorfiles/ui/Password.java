package dev.thorfiles.ui;

import android.text.Editable;
import android.text.InputType;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.view.inputmethod.EditorInfo;

/**
 * A field for a password, with a button that shows it. Keyboards are told not to learn from it. Its text never becomes
 * a String here: take it with {@link #chars}, and {@link #wipe} the field once it has been used.
 */
public final class Password extends Field {
    private final Btn eye;
    private boolean shown;

    Password(Kit k, String name) {
        super(k, name, "");
        kind(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        eye = k.iconButton(Icons.EYE, "Show the password", () -> show(!shown));
        add(eye);
        show(false);
    }

    public void show(boolean on) {
        shown = on;
        int at = edit.getSelectionStart();
        edit.setTransformationMethod(on ? HideReturnsTransformationMethod.getInstance() : PasswordTransformationMethod.getInstance());
        edit.setSelection(Math.max(0, Math.min(edit.length(), at)));
        eye.icon(on ? Icons.EYE_OFF : Icons.EYE).label(on ? "Hide the password" : "Show the password").iconOnly();
    }

    boolean shows() {
        return shown;
    }

    /** What was typed. Fill it with zeros after use. */
    public char[] chars() {
        Editable e = edit.getText();
        char[] c = new char[e.length()];
        e.getChars(0, c.length, c, 0);
        return c;
    }

    public boolean isEmpty() {
        return edit.length() == 0;
    }

    /** Nobody finds a mistake between dots. What gets typed now takes the place of all of it. */
    @Override
    void typeAgain() {
        if (isWrong() && !shown) selectAll();
    }

    /** Empties the field and writes over what was in it. */
    public void wipe() {
        Editable e = edit.getText();
        StringBuilder zeros = new StringBuilder();
        for (int i = 0; i < e.length(); i++) zeros.append('\0');
        e.replace(0, e.length(), zeros);
        e.clear();
    }

    /** Use {@link #chars}: a String stays in memory for an unknown time. */
    @Override
    public String text() {
        throw new UnsupportedOperationException("chars() has the password");
    }

    @Override
    public boolean press(Press p) {
        if (p.is(Press.Key.X)) {
            show(!shown);
            return true;
        }
        return super.press(p);
    }
}
