package dev.crosswave.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Asks for a line of text on the screen with the lyrics. The page there can't do it itself: over a game its window takes
 * no focus, and beside YouTube's player all keys go to that. Afterwards the game has the controller again.
 */
public class AskActivity extends Activity {
    private static final int WAIT_MIN = 10;

    /** What to ask next. Main thread only. */
    private static Question next;

    private static final class Question {
        final String label, text;
        final CompletableFuture<String> answer = new CompletableFuture<>();

        Question(String label, String text) {
            this.label = label;
            this.text = text;
        }
    }

    private Question question;

    /** Waits for the user, so it isn't for the main thread. Null when they left without an answer. */
    static String ask(String label, String text) {
        Question q = new Question(label, text);
        App.I.main.post(() -> {
            next = q;
            Display below = Lyrics.below() ? Screens.bottom(App.I) : null;
            if (below == null) TubeActivity.typing(true);
            try {
                App.I.startActivity(new Intent(App.I, AskActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK),
                        below == null ? Screens.top() : Screens.on(below.getDisplayId()));
            } catch (RuntimeException e) {
                Log.w(App.TAG, "could not ask for a text: " + e);
                q.answer.complete(null);
            }
        });
        try {
            return q.answer.get(WAIT_MIN, TimeUnit.MINUTES);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            return null;
        } finally {
            App.I.main.post(() -> TubeActivity.typing(false));
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        question = next;
        next = null;
        if (question == null) {
            finish();
            return;
        }
        EditText field = new EditText(this);
        field.setText(question.text);
        field.setSelectAllOnFocus(true);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        FrameLayout around = new FrameLayout(this);
        int side = Math.round(20 * getResources().getDisplayMetrics().density);
        around.setPadding(side, 0, side, 0);
        around.addView(field);
        AlertDialog box = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(question.label).setView(around)
                .setPositiveButton("OK", (d, which) -> question.answer.complete(field.getText().toString().trim()))
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(d -> finish()).create();
        field.setOnEditorActionListener((v, action, event) -> box.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        box.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        box.show();
        field.requestFocus();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // The user went elsewhere.
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (question != null) question.answer.complete(null);
    }
}
