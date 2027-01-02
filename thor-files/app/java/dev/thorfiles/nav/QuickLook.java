package dev.thorfiles.nav;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Dress;
import dev.thorfiles.app.FolderFile;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.ThumbMaker;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Shows what has the focus in one pane, in the place of the other one: a large picture, the start of a text, the names in
 * a folder or an archive. It follows the focus. What needs more than that is up to the viewers.
 */
final class QuickLook extends LinearLayout implements PadView {
    private static final int START = 32 * 1024, SMALL_FILE = 256 * 1024;
    /** The focus runs over many files while a direction is held. Only where it stays gets read. */
    private static final long NEAR = 130, FAR = 600;

    final PaneModel from;
    private final Kit k;
    private final Runnable close, load = this::load;
    private final Row head;
    private final FrameLayout body;
    private final View reading;
    private final Runnable showReading;
    private Spot spot;
    private FileItem item;
    /** The source behind the file, if the names of what is in there are shown. */
    private volatile Spot inside;
    private StopSwitch work;
    /** What the right stick scrolls, or null. */
    private View scrolls;

    QuickLook(Kit k, PaneModel from, Runnable close) {
        super(k.context);
        this.k = k;
        this.from = from;
        this.close = close;
        setOrientation(VERTICAL);
        setBackgroundColor(k.look.ground);
        head = k.row(Icons.EYE, "", null).run(this::open);
        LinearLayout top = k.line(k.grow(head), k.iconButton(Icons.CLOSE, "Close", close), k.gap(4));
        top.setBackgroundColor(k.look.bar);
        addView(top);
        View edge = new View(k.context);
        edge.setBackgroundColor(k.accent);
        addView(edge, new LayoutParams(LayoutParams.MATCH_PARENT, k.dp(2)));
        body = new FrameLayout(k.context);
        reading = k.bar(-1);
        showReading = () -> reading.setVisibility(VISIBLE);
        addView(k.growDown(body));
        // Nothing behind it can be touched.
        setClickable(true);
    }

    /** It comes in from where the pane is. */
    void in(ViewGroup place, float fromX, float fromY) {
        place.addView(this, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setTranslationX(fromX * k.dp(60));
        setTranslationY(fromY * k.dp(60));
        setAlpha(0);
        animate().translationX(0).translationY(0).alpha(1).setDuration(140).setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    void end() {
        removeCallbacks(load);
        removeCallbacks(showReading);
        if (work != null) work.stop();
        work = null;
    }

    void show(Spot at, FileItem i) {
        if (i == null || i.equals(item) && at.equals(spot)) return;
        end();
        spot = at;
        item = i;
        inside = null;
        Dress dress = Registry.get().dress(at.source);
        Icon own = dress == null ? null : dress.icon(i);
        Icon icon = own != null ? own : Icons.of(Kind.of(i));
        head.icon(icon, own != null || i.folder ? k.accent : k.look.kind(Kind.of(i))).title(i.name).note(facts());
        put(null, null);
        boolean far = at.source.can().contains(Can.FAR);
        ThumbMaker m = Registry.get().thumbMaker(i);
        Bitmap small = m == null ? null : Thumbs.get(at.source, i, 4096, () -> { });
        if (small != null) picture().setImageBitmap(small);
        postDelayed(load, far ? FAR : NEAR);
        postDelayed(showReading, (far ? FAR : NEAR) + 350);
    }

    /** Whether anything from this source can be seen in it, such as the names in a vault behind its key file. */
    boolean shows(String source) {
        Spot in = inside;
        return spot != null && spot.isIn(source) || in != null && in.isIn(source);
    }

    private String facts() {
        String s = Details.type(item);
        if (!item.folder && item.size >= 0) s += ", " + Texts.size(item.size);
        return item.modified > 0 ? s + ", " + Texts.when(item.modified) : s;
    }

    private void put(View v, View scrolling) {
        body.removeAllViews();
        if (v != null) body.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        scrolls = scrolling;
        reading.setVisibility(GONE);
        body.addView(reading, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, k.dp(4), Gravity.TOP));
    }

    private ImageView picture() {
        ImageView v = new ImageView(k.context);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setOnClickListener(x -> open());
        put(v, null);
        return v;
    }

    // Reading.

    private interface Reader<T> {
        T read(Spot held, Stop stop) throws IOException;
    }

    private <T> void read(Spot at, Reader<T> r, Consumer<T> then) {
        work = Work.run(stop -> {
            Spot held = at.hold();
            try {
                return r.read(held, stop);
            } finally {
                held.release();
            }
        }, result -> {
            removeCallbacks(showReading);
            then.accept(result);
        }, this::failed);
    }

    private void load() {
        Spot at = spot;
        FileItem i = item;
        ThumbMaker maker = Registry.get().thumbMaker(i);
        FolderFile folder = Registry.get().folderFile(at.source, i);
        Kind kind = Kind.of(i);
        if (folder != null && folder.opensSo(i)) {
            work = Work.run(stop -> {
                Spot in = Spot.parse(Spot.save(folder.source(at), "/")).hold();
                inside = in;
                try {
                    return names(in, stop);
                } finally {
                    in.release();
                }
            }, this::names, this::failed);
        } else if (i.folder) {
            read(at, QuickLook::names, this::names);
        } else if (i.size == 0) {
            nothing("The file is empty.");
        } else if (maker != null) {
            int pixels = Math.max(k.dp(200), Math.max(body.getWidth(), body.getHeight()));
            read(at, (held, stop) -> maker.make(held.source, i, pixels, stop), this::picture);
        } else if (kind == Kind.TEXT || kind == Kind.CODE || i.size < SMALL_FILE) {
            read(at, (held, stop) -> Start.read(held.source, held.path, START, stop), this::text);
        } else {
            nothing(null);
        }
    }

    private void failed(Exception e) {
        removeCallbacks(showReading);
        if (SourceException.kind(e) == SourceException.Kind.LOCKED) put(k.empty(Icons.LOCK, "Locked", "Open it to enter the password.", null), null);
        else put(k.empty(Icons.WARNING, "Nothing to see", Say.why(e), null), null);
    }

    private void nothing(String why) {
        removeCallbacks(showReading);
        put(k.empty(Icons.of(Kind.of(item)), Details.type(item), why, k.button(Icons.OPEN_WITH, "Open", this::open)), null);
    }

    private void picture(Bitmap b) {
        if (b == null) {
            nothing(null);
            return;
        }
        picture().setImageBitmap(b);
    }

    private void text(Start s) {
        if (s == null) {
            nothing(null);
            return;
        }
        TextView t = k.text(Type.MONO, s.text);
        k.pad(t, 16, 12);
        LinearLayout l = k.column();
        l.addView(t);
        if (!s.whole) {
            TextView more = k.text(Type.NOTE, "This is only the start of it.", k.look.dim);
            k.pad(more, 16, 12);
            l.addView(more);
        }
        ScrollView v = k.scroll(l);
        put(v, v);
    }

    private static List<FileItem> names(Spot held, Stop stop) throws IOException {
        List<FileItem> all = new ArrayList<>();
        boolean hidden = Views.usual().hidden;
        held.source.list(held.path, i -> {
            if (!FileSink.isPart(i.name) && (hidden || !i.hidden())) all.add(i);
        }, stop);
        return Order.NORMAL.sort(all);
    }

    private void names(List<FileItem> all) {
        removeCallbacks(showReading);
        if (all.isEmpty()) {
            put(k.empty(Icons.FOLDER_LINES, "Empty folder", null, null), null);
            return;
        }
        head.note(facts() + ", " + Texts.count(all.size(), "item", "items"));
        FileSource source = spot.source;
        Lines[] list = new Lines[1];
        list[0] = new Lines(k, new Lines.Adapter() {
            @Override
            public int count() {
                return all.size();
            }

            @Override
            public boolean takesFocus(int i) {
                return false;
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
                FileItem f = all.get(i);
                Row r = (Row) v;
                Kind kind = Kind.of(f);
                if (f.folder) r.solidIcon(Icons.FOLDER, k.accent);
                else r.icon(Icons.of(kind), k.look.kind(kind));
                r.title(f.name).end(f.folder ? null : Texts.size(f.size));
                if (!item.folder) return;
                Bitmap b = Thumbs.get(source, f, k.dp(32), () -> list[0].changed(i));
                if (b != null) r.picture(b);
            }
        });
        list[0].setPadding(0, k.dp(4), 0, k.dp(4));
        put(list[0], list[0]);
    }

    private void open() {
        if (item != null) from.home.open(from, item);
    }

    // The controller. All of it is one thing for the focus.

    @Override
    public boolean scroll(float dx, float dy) {
        if (scrolls == null || !scrolls.canScrollVertically(dy > 0 ? 1 : -1)) return false;
        scrolls.scrollBy(0, Math.round(dy));
        return true;
    }

    /** True while there is something that the right stick can scroll, also at its ends. */
    boolean scrolls() {
        return scrolls != null && (scrolls.canScrollVertically(1) || scrolls.canScrollVertically(-1));
    }

    @Override
    public boolean press(Press p) {
        if (p.is(Press.Key.UP) || p.is(Press.Key.DOWN)) return scroll(0, (p.key == Press.Key.UP ? -1 : 1) * k.dp(150)) || p.again;
        if (p.again) return false;
        if (p.is(Press.Key.A)) open();
        else if (p.is(Press.Key.B)) close.run();
        else return false;
        return true;
    }

    @Override
    public boolean ring(Rect out) {
        out.set(0, 0, getWidth(), getHeight());
        return true;
    }

    @Override
    public String hint() {
        return "Open";
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return true;
    }
}
