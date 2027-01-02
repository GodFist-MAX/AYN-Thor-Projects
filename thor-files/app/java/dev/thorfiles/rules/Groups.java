package dev.thorfiles.rules;

import android.graphics.Bitmap;
import android.view.View;
import android.widget.TextView;

import dev.thorfiles.app.Thumbs;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Files under headings, such as those that go and those that stay. */
abstract class Groups<T> extends Lines.Adapter {
    private static final int HEAD = 0, FILE = 1;

    final Kit k;
    /** A heading as its text, or a T. */
    private final List<Object> rows = new ArrayList<>();
    private final List<Boolean> heads = new ArrayList<>();
    private Lines list;

    Groups(Kit k) {
        this.k = k;
    }

    Lines list() {
        return list = new Lines(k, this);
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

    /** Fills the row, mostly with {@link #show(Row, FileItem, String, boolean)}. */
    abstract void show(Row r, T file);

    /** The file as it is now, and where, for its small picture. */
    abstract FileItem item(T file);

    abstract FileSource source(T file);

    abstract void open(T file);

    /** A file with what happens to it. */
    final void show(Row r, FileItem file, String note, boolean warn) {
        Kind kind = Kind.of(file);
        r.icon(Icons.of(kind), k.look.kind(kind)).title(file.name).note(note).noteInk(warn ? k.look.warn : 0).end(Texts.size(file.size));
    }

    /** The source of a saved spot, or null if it isn't there any more. */
    static FileSource source(String spot) {
        try {
            return Sources.get(Saved.source(spot));
        } catch (IOException e) {
            return null;
        }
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
        return kind == HEAD ? Math.round(Type.HEAD.size(k.context) * 1.35f) + k.dp(22) : Row.height(k, false);
    }

    @Override
    public View make(Kit kit, int kind) {
        return kind == HEAD ? k.head("") : k.row(null, "", null);
    }

    @Override
    public void bind(View v, int i) {
        if (heads.get(i)) {
            ((TextView) v).setText((String) rows.get(i));
            return;
        }
        show((Row) v, file(i));
        FileSource s = source(file(i));
        Bitmap b = s == null ? null : Thumbs.get(s, item(file(i)), k.dp(40), () -> list.changed(i));
        if (b != null) ((Row) v).picture(b);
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
