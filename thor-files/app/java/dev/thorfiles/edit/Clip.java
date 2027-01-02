package dev.thorfiles.edit;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.PersistableBundle;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.Events;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

/** The clipboard for texts. What is too long for Android's stays inside the app. */
public final class Clip {
    private static final int MOST = 200_000;
    private static final String MARK = "dev.thorfiles.mark";

    private static String own;
    /** The private source that the clipboard has something from, and how to know that it is still that. */
    private static String source, mark;

    private Clip() {
    }

    /** Once when the process starts. */
    static void start() {
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String id) {
                Work.main(() -> drop(id));
            }
        });
    }

    private static ClipboardManager board() {
        return Deck.context().getSystemService(ClipboardManager.class);
    }

    /** from: the private source that the text comes from, or null. */
    public static void put(String text, String from) {
        source = from;
        mark = Long.toHexString(System.nanoTime());
        if (text.length() > MOST) {
            own = text;
            board().clearPrimaryClip();
            Say.it(Texts.count(text.length(), "character", "characters") + " copied. That is too much for other apps, so it can only be pasted here.");
            return;
        }
        own = null;
        ClipData c = ClipData.newPlainText(null, text);
        PersistableBundle extras = new PersistableBundle();
        extras.putString(MARK, mark);
        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, from != null);
        c.getDescription().setExtras(extras);
        board().setPrimaryClip(c);
    }

    /** Null if there is no text. */
    static String get(Context c) {
        ClipData d = board().getPrimaryClip();
        if (d == null || d.getItemCount() == 0) return own;
        own = null;
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < d.getItemCount(); i++) {
            CharSequence s = d.getItemAt(i).getText();
            if (s == null && d.getDescription().hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)) s = String.valueOf(d.getItemAt(i).getUri());
            if (s == null) continue;
            if (all.length() > 0) all.append('\n');
            all.append(s);
        }
        return all.length() == 0 ? null : all.toString();
    }

    private static void drop(String id) {
        if (!id.equals(source)) return;
        source = own = null;
        ClipDescription d = board().getPrimaryClipDescription();
        PersistableBundle e = d == null ? null : d.getExtras();
        if (e != null && mark.equals(e.getString(MARK))) board().clearPrimaryClip();
    }
}
