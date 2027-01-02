package dev.thorfiles.nav;

import android.graphics.Bitmap;
import android.view.View;

import dev.thorfiles.app.Dress;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Sizes;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Tile;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** The files of a folder, as rows of a list or as tiles of a grid. */
final class FileRows extends Lines.Adapter {
    interface Taps {
        void open(FileItem i);

        void mark(FileItem i);

        void held(FileItem i);

        void heldIcon(FileItem i);

        /** The finger is up after a long press, or it moves on. */
        void letGo(FileItem i);

        boolean pulled(FileItem i);

        /** A long press where no file is. */
        void heldEmpty();
    }

    private static final int ROW = 0, TILE = 1;
    private static final int[] CELLS = {84, 112, 150, 210};

    private final Kit k;
    private final Taps taps;
    private final int density = PanesPage.density();
    private List<FileItem> items = Collections.emptyList();
    private Tab tab;
    private FileSource source;
    private Dress dress;
    private boolean grid, marking;
    private Columns columns;
    private Lines list;

    FileRows(Kit k, Taps taps) {
        this.k = k;
        this.taps = taps;
    }

    void in(Lines l) {
        list = l;
    }

    void show(Tab t) {
        tab = t;
        items = t.items();
        source = t.listing() == null ? null : t.listing().source();
        dress = source == null ? null : Registry.get().dress(source);
        grid = t.grid();
        marking = !t.marked.isEmpty();
    }

    /** The least width of a tile, or 0 for a list. */
    int cells() {
        return grid ? k.dp(CELLS[tab.mode().size]) : 0;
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
    public int kind(int i) {
        return grid ? TILE : ROW;
    }

    @Override
    public Object id(int i) {
        return items.get(i).path;
    }

    @Override
    public int height(int kind, int width) {
        if (kind == TILE) return Tile.height(k, width, true, false);
        if (columns == null || columns.width != width) columns = new Columns(k, width);
        return FileRow.height(k, density);
    }

    @Override
    public View make(Kit kit, int kind) {
        return kind == TILE ? k.tile() : new FileRow(k);
    }

    @Override
    public void bind(View v, int i) {
        FileItem f = items.get(i);
        Kind kind = Kind.of(f);
        Icon own = dress == null ? null : dress.icon(f), icon = own != null ? own : f.link ? Icons.LINK : Icons.of(kind);
        boolean marked = tab.marked.contains(f.path);
        if (v instanceof Tile) {
            Tile t = (Tile) v;
            if (f.folder && own == null) t.solidIcon(icon, k.accent);
            else t.icon(icon, own != null ? k.accent : k.look.kind(kind));
            picture(f, list.getWidth() / Math.max(1, list.columns()), b -> t.picture(b).whole(b.hasAlpha()));
            // A video looks like a picture otherwise.
            t.title(f.name).badge(kind == Kind.VIDEO ? kind(f) : null).marked(marked).marking(marking).onMark(() -> taps.mark(f));
            t.glow(arrived(f));
            return;
        }
        FileRow r = (FileRow) v;
        if (f.folder && own == null) r.solidIcon(icon, k.accent);
        else r.icon(icon, own != null ? k.accent : k.look.kind(kind));
        picture(f, k.dp(34), r::picture);
        r.title(f.name).note(dress == null ? null : dress.note(f)).marked(marked);
        r.set(columns, kind(f), Texts.when(f.modified), size(f));
        r.glow(arrived(f));
    }

    private long arrived(FileItem f) {
        return tab.listing() == null ? 0 : tab.listing().arrived(f.path);
    }

    private interface Show {
        void picture(Bitmap b);
    }

    private void picture(FileItem f, int pixels, Show show) {
        if (source == null) return;
        Bitmap b = Thumbs.get(source, f, pixels, () -> {
            if (list == null || list.adapter() != this) return;
            int i = find(f.path);
            if (i >= 0) list.changed(i);
        });
        if (b != null) show.picture(b);
    }

    private static String kind(FileItem f) {
        if (f.folder) return "Folder";
        if (f.link) return "Link";
        String e = FilePath.ending(f.name);
        return e.length() > 6 ? "" : e.toUpperCase(Locale.ROOT);
    }

    private String size(FileItem f) {
        if (!f.folder) return Texts.size(f.size);
        Sizes.Size s = source == null ? null : Registry.get().sizes().get(source, f.path);
        return s == null ? "" : Texts.size(s.bytes) + (s.counting ? "…" : "");
    }

    /** The sizes of these folders are known better now. */
    void sizes(Collection<String> paths) {
        if (list == null || grid || list.adapter() != this) return;
        for (int i = Math.max(0, list.firstShown()); i <= list.lastShown() && i < items.size(); i++) {
            FileItem f = items.get(i);
            View v = f.folder && paths.contains(f.path) ? list.view(i) : null;
            if (v instanceof FileRow) ((FileRow) v).size(size(f));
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
    public void holdIcon(int i) {
        taps.heldIcon(items.get(i));
    }

    @Override
    public void letGo(int i) {
        if (i < items.size()) taps.letGo(items.get(i));
    }

    @Override
    public boolean pull(int i) {
        return i < items.size() && taps.pulled(items.get(i));
    }

    @Override
    public void holdEmpty() {
        taps.heldEmpty();
    }

    /** What the list is sorted by: the first letter, the month, the size or the type. */
    @Override
    public String bubble(int i) {
        FileItem f = items.get(i);
        switch (tab.mode().order.by) {
            case TIME: return Texts.when(f.modified);
            case SIZE: return f.folder ? "Folders" : Texts.size(f.size);
            case KIND: return kind(f);
            default: return f.name.substring(0, f.name.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault());
        }
    }
}
