package dev.thorfiles.ui;

import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.StoppedException;

import java.util.function.Consumer;

/** A short message at the bottom of the display that is in use, which goes away by itself. From any thread. */
public final class Say {
    private static final long SHORT = 4000, WITH_BUTTON = 8000;
    private static final Runnable END = Say::clear;
    private static Consumer<String> heard;

    private Say() {
    }

    public static void it(String text) {
        it(text, null, null);
    }

    /** With one button, such as "3 files in the trash" and "Undo". */
    public static void it(String text, String button, Runnable run) {
        Work.main(() -> show(text, button, run));
    }

    /** Says why something failed, in the words of the {@link SourceException}. Work that was stopped says nothing. */
    public static void failed(Throwable t) {
        if (t instanceof StoppedException) return;
        it(why(t));
    }

    /** One sentence about a failure, for the user. */
    public static String why(Throwable t) {
        if (t instanceof SourceException && t.getMessage() != null) return t.getMessage();
        if (t instanceof OutOfMemoryError) return "There isn't enough memory for that.";
        String m = t.getMessage();
        return "That didn't work" + (TextUtils.isEmpty(m) ? " (" + t.getClass().getSimpleName() + ")." : ": " + m);
    }

    /** Hears every message, for tests. */
    static void onSay(Consumer<String> r) {
        heard = r;
    }

    private static void show(String text, String button, Runnable run) {
        if (heard != null) heard.accept(text);
        Stage s = Stages.front();
        if (s == null) return;
        clear();
        Kit k = Kit.of(s);
        // The other way round than everything else, so that it stands out from any screen.
        int fill = k.look.text;
        TextView t = k.text(Type.BODY, text, k.look.on(fill));
        t.setMaxWidth(k.dp(420));
        k.pad(t, 6, 6);
        // The button keeps its room, and the text takes another line.
        t.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout l = k.line(t);
        l.setBackground(k.box(fill, 14));
        l.setPadding(k.dp(12), k.dp(4), k.dp(button == null ? 12 : 6), k.dp(4));
        l.setMinimumHeight(k.dp(46));
        l.setElevation(k.dp(6));
        if (button != null) {
            Btn b = k.mainButton(null, button, () -> {
                clear();
                run.run();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            p.leftMargin = k.dp(8);
            l.addView(b, p);
        }
        l.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        s.message(l);
        Work.later(button == null ? SHORT + text.length() * 30L : WITH_BUTTON, END);
    }

    private static void clear() {
        Work.never(END);
        for (Stage s : Stages.all()) s.message(null);
    }
}
