package dev.thorfiles.gallery;

import android.view.ViewGroup;
import android.widget.TextView;

import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.List;

/** A small viewer: the first bytes of a file, on one display. */
final class BytesScreen extends Screen {
    private final Opening what;
    private String text;
    private TextView view;
    private boolean full;

    BytesScreen(Opening what) {
        this.what = what;
        Work.run(stop -> {
            ByteBuffer b = ByteBuffer.allocate(2048);
            try (SeekableByteChannel c = what.file.source.open(what.file.path, stop)) {
                while (b.hasRemaining() && c.read(b) >= 0) stop.check();
            }
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < b.position(); i++) s.append(String.format("%02x", b.get(i))).append(i % 16 == 15 ? '\n' : ' ');
            return s.toString();
        }, s -> {
            text = s;
            if (view != null) view.setText(s);
        }, Say::failed);
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        view = k.text(Type.MONO, text == null ? "Reading…" : text);
        view.setTextIsSelectable(true);
        Kit.fill(top, k.scroll(k.pad(k.column(k.text(Type.TITLE, what.item.name), k.text(Type.NOTE, Texts.exactSize(what.item.size), k.look.dim), k.gap(12), view), 20, 16)));
        top.setBackgroundColor(k.look.ground);
    }

    @Override
    protected void detach() {
        view = null;
    }

    @Override
    protected boolean both() {
        return false;
    }

    @Override
    protected String title() {
        return what.item.name;
    }

    @Override
    protected Spot spot() {
        return what.file;
    }

    @Override
    protected String save() {
        return "";
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return Hints.of("B", "Back", "X", full ? "Normal size" : "Full screen");
    }

    @Override
    protected boolean press(Press p) {
        if (!p.is(Press.Key.X)) return false;
        full = !full;
        fullScreen(full);
        changed();
        return true;
    }
}
