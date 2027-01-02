package dev.thorfiles.nav;

import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.IOException;

/** Goes to a path that the user types. */
final class GoTo {
    private final PaneModel pane;
    private final Spot from;
    private final boolean real;
    private String typed, wrong;
    private Field field;
    private Ask ask;

    private GoTo(PaneModel pane) {
        this.pane = pane;
        from = pane.spot();
        real = from == null || from.source.file("/") != null;
        typed = from == null ? "/storage/emulated/0/" : Details.path(from);
    }

    static void show(PaneModel pane) {
        new GoTo(pane).show();
    }

    private void show() {
        ask = new Ask("Go to a path").icon(Icons.FOLDER).view(k -> {
            field = k.field(real ? "Path" : "Path in " + from.source.name(), typed).mono();
            field.onChange(s -> typed = s);
            if (wrong != null) field.error(wrong);
            return field;
        }).mainIf("Go", () -> {
            Work.run(stop -> find(typed.trim(), stop), this::go, e -> wrong(Say.why(e)));
            return false;
        }).cancel("Cancel");
        ask.show();
    }

    private void wrong(String why) {
        wrong = why;
        if (field != null && ask.isOpen()) field.error(why);
    }

    private static final class Found {
        final Spot spot;
        final boolean folder;

        Found(Spot spot, boolean folder) {
            this.spot = spot;
            this.folder = folder;
        }
    }

    private Found find(String path, Stop stop) throws IOException {
        if (path.isEmpty()) throw nothing();
        Spot s;
        if (real) {
            // "/sdcard" is a link to where the files really are.
            File f = new File(path.startsWith("/") ? path : "/" + path).getCanonicalFile();
            s = Volumes.spot(f);
            FileSource other = s == null ? Registry.get().forPath(f.getPath()) : null;
            if (other != null) s = new Spot(other, f.getPath());
            if (s == null) throw new SourceException(SourceException.Kind.DENIED, "Android keeps this folder closed for apps.");
        } else {
            String clean = FilePath.clean(path);
            if (clean == null) throw nothing();
            s = new Spot(from.source, clean);
        }
        Spot held = s.hold();
        try {
            if (held.path.equals("/")) return new Found(s, true);
            FileItem i = held.source.stat(held.path, stop);
            if (i == null) throw nothing();
            return new Found(s, i.folder);
        } finally {
            held.release();
        }
    }

    private static SourceException nothing() {
        return new SourceException(SourceException.Kind.NOT_FOUND, "Nothing is there.");
    }

    private void go(Found f) {
        if (!ask.isOpen()) return;
        ask.close();
        if (f.folder) pane.go(f.spot);
        else pane.go(f.spot.up(), f.spot.path);
        pane.home.focusList(pane);
    }
}
