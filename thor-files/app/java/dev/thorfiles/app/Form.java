package dev.thorfiles.app;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Type;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * The lines of a {@link SettingsPage}. Each one with a key shows the value of a {@link Prefs} and stores it when the
 * user changes it. Everything else of the {@link Kit} goes in with {@link #view}.
 */
public final class Form {
    public final Kit k;
    private final Settings page;
    private final LinearLayout lines;
    private final List<Runnable> live = new ArrayList<>();

    Form(Kit k, Settings page, LinearLayout lines) {
        this.k = k;
        this.page = page;
        this.lines = lines;
    }

    public Form head(String s) {
        return view(k.head(s));
    }

    /** An explanation. */
    public Form text(String s) {
        TextView t = k.text(Type.NOTE, s, k.look.dim);
        k.pad(t, 14, 6);
        return view(t);
    }

    /** A line of text that says how things are now. {@link #update} asks for it again. */
    public Form status(Supplier<String> now) {
        TextView t = k.text(Type.BODY, now.get());
        k.pad(t, 14, 8);
        live.add(() -> t.setText(now.get()));
        return view(t);
    }

    public Form toggle(Prefs p, String key, boolean normal, String label, String note) {
        return toggle(p, key, normal, label, note, null);
    }

    /** After can be null. It runs once the value is stored. */
    public Form toggle(Prefs p, String key, boolean normal, String label, String note, Consumer<Boolean> after) {
        return view(k.toggle(label, note, p.is(key, normal), b -> {
            p.put(key, b);
            if (after != null) after.accept(b);
        }));
    }

    /** One of several. The values are pairs of what is stored and what the user reads: "sd", "SD card", "ask", "Ask me". */
    public Form choice(Prefs p, String key, String normal, String label, String note, Runnable after, String... values) {
        Map<String, String> all = new LinkedHashMap<>();
        for (int i = 0; i + 1 < values.length; i += 2) all.put(values[i], values[i + 1]);
        return choice(p, key, normal, label, note, after, all);
    }

    public Form choice(Prefs p, String key, String normal, String label, String note, Runnable after, Map<String, String> values) {
        String[] ids = values.keySet().toArray(new String[0]), names = values.values().toArray(new String[0]);
        int chosen = Math.max(0, Arrays.asList(ids).indexOf(p.text(key, normal)));
        return view(k.choice(label, note, names, chosen, i -> {
            p.put(key, ids[i]);
            if (after != null) after.run();
        }));
    }

    public Form slide(Prefs p, String key, long normal, long least, long most, long step, String label, LongFunction<String> words, Runnable after) {
        return view(k.slide(label, least, most, step, p.number(key, normal), words, (value, done) -> {
            if (!done) return;
            p.put(key, value);
            if (after != null) after.run();
        }));
    }

    /** A time of day, stored in minutes since midnight. */
    public Form clock(Prefs p, String key, long normal, String label, Runnable after) {
        return view(k.clock(label, p.number(key, normal), value -> {
            p.put(key, value);
            if (after != null) after.run();
        }));
    }

    /** A line that leads to something, such as another page or a question. */
    public Form link(Icon icon, String label, String note, Runnable run) {
        return view(k.link(icon, label, note, run));
    }

    /** The same with a second line that {@link #update} asks for again. */
    public Form link(Icon icon, String label, Supplier<String> note, Runnable run) {
        Row r = k.link(icon, label, note.get(), run);
        live.add(() -> r.note(note.get()));
        return view(r);
    }

    public Form view(View v) {
        lines.addView(v, v.getLayoutParams() != null ? v.getLayoutParams()
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return this;
    }

    /** Asks for the live lines again, for example after something happened in the background. On the main thread. */
    public void update() {
        for (Runnable r : live) r.run();
    }

    /** Builds the whole page again, when it needs other lines than before. */
    public void again() {
        page.pageAgain();
    }

    /** Whether the page still shows. Work in the background can stop telling it things otherwise. */
    public boolean shows() {
        return page.shows(this);
    }
}
