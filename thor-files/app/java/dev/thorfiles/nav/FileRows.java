package dev.thorfiles.nav;

import android.view.View;

import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Sizes;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Texts;

import java.util.Collections;
import java.util.List;

/** The rows of a folder. */
final class FileRows extends Lines.Adapter {
    interface Taps {
        void open(FileItem i);

        void mark(FileItem i);

        void held(FileItem i);
    }

    private final Kit k;
    private final Taps taps;
    private List<FileItem> items = Collections.emptyList();
    private Tab tab;
    private FileSource source;

    FileRows(Kit k, Taps taps) {
        this.k = k;
        this.taps = taps;
    }

    void show(Tab t) {
        tab = t;
        items = t.items();
        source = t.listing() == null ? null : t.listing().source();
    }

    FileItem item(int i) {
        return i >= 0 && i < items.size() ? items.get(i) : null;
    }

    int find(String path) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).path.equals(path)) return i;
        return -1;
    }

    @Override
    public int count() {
        return items.size();
    }

    @Override
    public Object id(int i) {
        return items.get(i).path;
    }

    @Override
    public int height(int kind, int width) {
        return Row.height(k, false);
    }

    @Override
    public View make(Kit kit, int kind) {
        return k.row(null, "", null);
    }

    @Override
    public void bind(View v, int i) {
        FileItem f = items.get(i);
        Row r = (Row) v;
        Kind kind = Kind.of(f);
        Icon icon = f.link ? Icons.LINK : Icons.of(kind);
        if (f.folder) r.solidIcon(icon, k.accent);
        else r.icon(icon, k.look.kind(kind));
        r.title(f.name).note(Texts.when(f.modified)).marked(tab.marked.contains(f.path));
        if (!f.folder) {
            r.end(Texts.size(f.size));
        } else {
            Sizes.Size s = source == null ? null : Registry.get().sizes().get(source, f.path);
            r.end(s == null ? null : Texts.size(s.bytes) + (s.counting ? "…" : ""));
        }
    }

    @Override
    public void click(int i) {
        taps.open(items.get(i));
    }

    @Override
    public void icon(int i) {
        taps.mark(items.get(i));
    }

    @Override
    public void hold(int i) {
        taps.held(items.get(i));
    }

    @Override
    public String bubble(int i) {
        String n = items.get(i).name;
        return n.substring(0, n.offsetByCodePoints(0, 1)).toUpperCase();
    }
}
