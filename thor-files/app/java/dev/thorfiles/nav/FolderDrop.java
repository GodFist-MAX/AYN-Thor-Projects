package dev.thorfiles.nav;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Overlay;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Folders to choose from, in a box that hangs below the path: those in one folder, or those above the one that is open. */
final class FolderDrop extends Overlay {
    private final Kit colors;
    private final int x, y;
    private final Consumer<Spot> go;
    private final List<Spot> folders = new ArrayList<>();
    private final String current;
    private Listing listing;
    private Lines list;
    private TextView none;
    private FrameLayout box;
    private boolean placed;

    /** The place is the one in the stage below which it opens. */
    FolderDrop(Kit colors, int x, int y, String current, Consumer<Spot> go) {
        this.colors = colors;
        this.x = x;
        this.y = y;
        this.current = current;
        this.go = go;
    }

    FolderDrop in(Spot folder) {
        boolean hidden = Views.of(folder).hidden;
        listing = new Listing(folder, false, Order.NORMAL, i -> i.folder && (hidden || !i.hidden()), this::read);
        listing.open();
        return this;
    }

    FolderDrop of(List<Spot> these) {
        // The nearest one first, because that is the one that is wanted most often.
        for (int i = these.size() - 1; i >= 0; i--) folders.add(these.get(i));
        return this;
    }

    private void read() {
        folders.clear();
        for (FileItem i : listing.shown()) folders.add(new Spot(listing.source(), i.path));
        if (listing.problem() != null) {
            Say.failed(listing.problem());
            close();
            return;
        }
        show(true);
    }

    private void show(boolean changed) {
        if (list == null) return;
        if (changed) list.changed();
        if (!placed && !folders.isEmpty()) {
            for (int i = 0; i < folders.size(); i++) if (folders.get(i).path.equals(current)) list.row(i);
            placed = true;
        }
        boolean empty = folders.isEmpty() && (listing == null || listing.loaded());
        none.setVisibility(empty ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) box.getLayoutParams();
        if (p != null) {
            p.height = height(stage().getHeight());
            box.setLayoutParams(p);
        }
    }

    private int height(int stage) {
        int row = Row.height(colors, true);
        return Math.min(Math.max(1, folders.size()) * row + colors.dp(12), stage - y - colors.dp(14));
    }

    private final class Folders extends Lines.Adapter {
        private final Kit k;

        Folders(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return folders.size();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, true);
        }

        @Override
        public View make(Kit kit, int kind) {
            return k.row(null, "", null).compact(true);
        }

        @Override
        public void bind(View v, int i) {
            Spot s = folders.get(i);
            ((Row) v).solidIcon(s.path.equals("/") ? Icons.STORAGE : Icons.FOLDER, colors.accent).title(s.name()).marked(s.path.equals(current));
        }

        @Override
        public Object id(int i) {
            return folders.get(i).save();
        }

        @Override
        public void click(int i) {
            Spot s = folders.get(i);
            close();
            go.accept(s);
        }
    }

    @Override
    protected void closed() {
        if (listing != null) listing.close();
    }

    @Override
    protected View first() {
        return list;
    }

    @Override
    protected FrameLayout.LayoutParams place(Kit k, int width, int height) {
        int w = Math.min(k.dp(320), width - k.dp(16));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, height(height), Gravity.TOP | Gravity.LEFT);
        p.leftMargin = Math.max(k.dp(8), Math.min(x, width - w - k.dp(8)));
        p.topMargin = y;
        return p;
    }

    @Override
    protected View make(Kit k) {
        box = new FrameLayout(k.context);
        box.setBackground(k.box(k.look.menu, 14));
        box.setClipToOutline(true);
        box.setElevation(k.dp(8));
        k.pad(box, 0, 6);
        list = new Lines(k, new Folders(k));
        placed = false;
        box.addView(list);
        none = k.text(Type.BODY, "No folders in here", k.look.dim);
        none.setGravity(Gravity.CENTER);
        box.addView(none);
        show(false);
        return box;
    }
}
