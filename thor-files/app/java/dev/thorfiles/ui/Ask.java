package dev.thorfiles.ui;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A question, or a small form. Its buttons close it. The focus starts on the safe answer: on cancel if there is a
 * dangerous button, otherwise on the main one.
 */
public final class Ask extends Overlay {
    private final String title;
    private final List<Answer> answers = new ArrayList<>();
    private final List<Function<Kit, View>> content = new ArrayList<>();
    private final CountDownLatch answered = new CountDownLatch(1);
    private Icon icon;
    private Runnable cancelled, closed;
    private Answer safe;
    private boolean preferred, onLock;
    private View focus;
    private volatile int chosen = -1;

    private static final class Answer {
        final Btn.Style style;
        final String label;
        final BooleanSupplier run;

        Answer(Btn.Style style, String label, BooleanSupplier run) {
            this.style = style;
            this.label = label;
            this.run = run;
        }
    }

    public Ask(String title) {
        this.title = title;
    }

    public Ask icon(Icon i) {
        icon = i;
        return this;
    }

    public Ask text(CharSequence s) {
        return view(k -> k.text(Type.BODY, s));
    }

    /** An address, a key's fingerprint or a path, in full. It can be selected. */
    public Ask mono(String s) {
        return view(k -> {
            TextView t = k.text(Type.MONO, s);
            t.setBackground(k.box(k.fill, 10));
            k.pad(t, 12, 10);
            return t;
        });
    }

    /** Views of your own. The function runs again when the question moves to the other display, so it keeps nothing. */
    public Ask view(Function<Kit, View> maker) {
        content.add(maker);
        return this;
    }

    /** A switch below the text, such as "For all the others too". */
    public Ask toggle(String label, boolean on, Consumer<Boolean> changed) {
        boolean[] is = {on};
        return view(k -> k.toggle(label, null, is[0], b -> {
            is[0] = b;
            changed.accept(b);
        }));
    }

    public Ask main(String label, Runnable run) {
        return answer(Btn.Style.MAIN, label, always(run));
    }

    /** Stays open when it returns false, for a form with a mistake in it. */
    public Ask mainIf(String label, BooleanSupplier run) {
        return answer(Btn.Style.MAIN, label, run);
    }

    public Ask button(String label, Runnable run) {
        return answer(Btn.Style.PLAIN, label, always(run));
    }

    public Ask danger(String label, Runnable run) {
        return answer(Btn.Style.DANGER, label, always(run));
    }

    /** The button that changes nothing. B and a tap beside the question mean the same. */
    public Ask cancel(String label) {
        answer(Btn.Style.PLAIN, label, () -> {
            cancelled();
            return true;
        });
        if (safe == null) safe = answers.get(answers.size() - 1);
        return this;
    }

    public Ask onCancel(Runnable r) {
        cancelled = r;
        return this;
    }

    /** Runs when it is gone, whatever the answer was. */
    public Ask onClose(Runnable r) {
        closed = r;
        return this;
    }

    /** Makes the button that was added last the one that has the focus at first. */
    public Ask preferred() {
        safe = answers.get(answers.size() - 1);
        preferred = true;
        return this;
    }

    /** For a question that the lock of the app asks itself. */
    public Ask overLock() {
        onLock = true;
        return this;
    }

    @Override
    protected boolean onLock() {
        return onLock;
    }

    private static BooleanSupplier always(Runnable run) {
        return () -> {
            if (run != null) run.run();
            return true;
        };
    }

    private Ask answer(Btn.Style style, String label, BooleanSupplier run) {
        answers.add(new Answer(style, label, run));
        return this;
    }

    private void cancelled() {
        if (cancelled != null) cancelled.run();
    }

    private void choose(int i) {
        if (!isOpen() || !answers.get(i).run.getAsBoolean()) return;
        chosen = i;
        close();
    }

    /** The place of the button with this label, for {@link #answer(Stop)}. */
    public int indexOf(String label) {
        for (int i = 0; i < answers.size(); i++) {
            if (answers.get(i).label.equals(label)) return i;
        }
        return -1;
    }

    /**
     * Shows the question and waits for the answer, on a background thread. Returns the number of the button in the order
     * in which they were added, or -1 if the question was left. It also waits while the app shows nothing.
     */
    public int answer(Stop stop) throws StoppedException {
        if (Work.isMain()) throw new IllegalStateException("the main thread can't wait for an answer");
        Runnable end = this::close;
        stop.onStop(end);
        show();
        try {
            answered.await();
        } catch (InterruptedException e) {
            close();
            Thread.currentThread().interrupt();
        }
        stop.forget(end);
        stop.check();
        return chosen;
    }

    @Override
    protected void closed() {
        answered.countDown();
        if (closed != null) closed.run();
    }

    @Override
    protected boolean back() {
        cancelled();
        return true;
    }

    @Override
    protected View first() {
        return focus;
    }

    @Override
    protected View make(Kit k) {
        LinearLayout l = k.column();
        l.setBackground(k.box(k.look.menu, 18));
        l.setClipToOutline(true);
        k.pad(l, 20, 18);
        l.setElevation(k.dp(8));
        TextView t = k.text(Type.TITLE, title);
        t.setAccessibilityHeading(true);
        boolean dangerous = false;
        for (Answer a : answers) dangerous |= a.style == Btn.Style.DANGER;
        if (icon != null) {
            Btn sign = k.iconButton(icon, title, () -> { }).ink(dangerous ? k.look.bad : k.accent);
            sign.setClickable(false);
            LinearLayout head = k.line(sign, k.gap(6), k.grow(t));
            l.addView(head);
        } else {
            l.addView(t);
        }
        LinearLayout inner = k.column();
        for (Function<Kit, View> f : content) {
            View v = f.apply(k);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            p.topMargin = k.dp(12);
            // Rows bring room of their own at their sides, which would stand in from the text above them.
            if (v instanceof Row) p.setMargins(-k.dp(14), k.dp(6), -k.dp(14), 0);
            inner.addView(v, p);
        }
        // As high as the content, and less if the display has no room for that.
        LinearLayout.LayoutParams room = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        if (!content.isEmpty()) {
            l.addView(k.scroll(inner), room);
        }
        Flow buttons = k.flowAtEnd();
        focus = null;
        View main = null;
        for (int i = 0; i < answers.size(); i++) {
            Answer a = answers.get(i);
            int at = i;
            Btn b = new Btn(k, a.style, null, a.label).run(() -> choose(at));
            buttons.addView(b);
            if (a == safe) focus = b;
            if (a.style == Btn.Style.MAIN) main = b;
        }
        List<Field> fields = new ArrayList<>();
        fields(inner, fields);
        if (main != null && !dangerous && !preferred) focus = fields.isEmpty() ? main : fields.get(0);
        // With one field, typing is all that is left to do, and after that comes the answer.
        if (fields.size() == 1 && focus == fields.get(0)) {
            l.post(fields.get(0)::type);
            if (main != null) fields.get(0).onDone(main::performClick);
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = k.dp(18);
        l.addView(buttons, p);
        return l;
    }

    private static void fields(View v, List<Field> out) {
        if (v instanceof Field) out.add((Field) v);
        else if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) fields(((ViewGroup) v).getChildAt(i), out);
        }
    }
}
