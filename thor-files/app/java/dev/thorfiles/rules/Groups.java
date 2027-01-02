package dev.thorfiles.rules;

import android.view.View;
import android.widget.TextView;

import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Texts;

import java.util.ArrayList;
import java.util.List;

/** Files under headings, such as those that go and those that stay. */
abstract class Groups<T> extends Lines.Adapter {
    private static final int HEAD = 0, FILE = 1;

    final Kit k;
    /** A heading as its text, or a T. */
    private final List<Object> rows = new ArrayList<>();
    private final List<Boolean> heads = new ArrayList<>();

    Groups(Kit k) {
        this.k = k;
    }

    void clear() {
        rows.clear();
        heads.clear();
    }

    void add(String head, List<T> files) {
        if (files.isEmpty()) return;
        rows.add(head);
        heads.add(true);
        for (T f : files) {
            rows.add(f);
            heads.add(false);
        }
    }

    abstract void show(Row r, T file);

    abstract void open(T file);

    /** A file with what happens to it. */
    static void show(Kit k, Row r, String name, String note, long size, boolean warn) {
        Kind kind = Kind.of(name);
        r.icon(Icons.of(kind), k.look.kind(kind)).title(name).note(note).noteInk(warn ? k.look.warn : 0).end(Texts.size(size));
    }

    @SuppressWarnings("unchecked") // Only add() puts anything in.
    private T file(int i) {
        return (T) rows.get(i);
    }

    @Override
    public int count() {
        return rows.size();
    }

    @Override
    public int kind(int i) {
        return heads.get(i) ? HEAD : FILE;
    }

    @Override
    public boolean takesFocus(int i) {
        return !heads.get(i);
    }

    @Override
    public int height(int kind, int width) {
        return kind == HEAD ? k.dp(40) : Row.height(k, false);
    }

    @Override
    public View make(Kit kit, int kind) {
        return kind == HEAD ? k.head("") : k.row(null, "", null);
    }

    @Override
    public void bind(View v, int i) {
        if (heads.get(i)) ((TextView) v).setText((String) rows.get(i));
        else show((Row) v, file(i));
    }

    @Override
    public void click(int i) {
        open(file(i));
    }

    @Override
    public void hold(int i) {
        open(file(i));
    }

    @Override
    public String hint(int i) {
        return "Details";
    }
}
