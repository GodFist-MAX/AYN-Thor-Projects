package dev.thorfiles.nav;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Sizes;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** All that is known about a file, a folder or several of them. */
final class Details {
    private final Pick pick;
    private final List<FileItem> items;
    private final Spot where;
    private TextView size, leads;
    private String leadsTo = "…";

    private Details(Pick pick) {
        this.pick = pick;
        boolean here = pick.items.isEmpty();
        // The top folder of a source lies in nothing.
        items = here ? Collections.singletonList(FileItem.folder(pick.folder, -1)) : pick.items;
        where = here ? pick.spot() : pick.spot(items.get(0));
    }

    static void show(Pick p) {
        new Details(p).show();
    }

    /** "JPG picture", "Folder", "File". */
    static String type(FileItem i) {
        if (i.folder) return "Folder";
        if (i.link) return "Link";
        String ending = FilePath.ending(i.name), what = word(Kind.of(i));
        if (ending.isEmpty() || ending.length() > 8) return what.substring(0, 1).toUpperCase(Locale.ROOT) + what.substring(1);
        return ending.toUpperCase(Locale.ROOT) + " " + what;
    }

    private static String word(Kind k) {
        switch (k) {
            case IMAGE: return "picture";
            case VIDEO: return "video";
            case AUDIO: return "audio";
            case TEXT: return "text";
            case CODE: return "code";
            case PDF:
            case DOCUMENT: return "document";
            case SHEET: return "table";
            case SLIDES: return "slides";
            case BOOK: return "book";
            case ARCHIVE: return "archive";
            case APP: return "app";
            case GAME: return "game file";
            case DISC: return "disc image";
            case FONT: return "font";
            case DATABASE: return "database";
            default: return "file";
        }
    }

    /** The path as other apps know it, or else the one in its source. */
    static String path(Spot s) {
        File real = s.source.file(s.path);
        return real == null ? s.path : real.getPath();
    }

    static void copyPath(List<String> paths) {
        Deck.context().getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Path", String.join("\n", paths)));
    }

    private void show() {
        FileItem one = items.size() == 1 ? items.get(0) : null;
        Ask a = new Ask(one == null ? Texts.count(items.size(), "item", "items") : one.name.isEmpty() ? pick.source.name() : one.name)
                .icon(one == null ? Icons.CHECK_ALL : Icons.of(Kind.of(one))).view(k -> facts(k, one)).cancel("Close");
        if (!where.isPrivate()) {
            a.button(one == null ? "Copy the paths" : "Copy the path", () -> {
                List<String> all = new ArrayList<>();
                for (FileItem i : items) all.add(path(new Spot(pick.source, i.path)));
                copyPath(all);
            });
        }
        boolean folders = false;
        for (FileItem i : items) folders |= i.folder;
        if (folders) {
            String parent = pick.items.isEmpty() && FilePath.parent(pick.folder) != null ? FilePath.parent(pick.folder) : pick.folder;
            Closeable counting = Registry.get().sizes().show(pick.source, parent, paths -> Work.main(this::counted));
            a.onClose(() -> {
                try {
                    counting.close();
                } catch (IOException e) {
                    // It only stops counting.
                }
            });
        }
        if (one != null && one.link) Work.run(stop -> pick.source.follow(one.path, stop), to -> leads(to == null ? "Nowhere" : to), e -> leads(Say.why(e)));
        a.show();
    }

    private void leads(String to) {
        leadsTo = to;
        if (leads != null) leads.setText(to);
    }

    private void counted() {
        if (size != null) size.setText(size());
    }

    private String size() {
        long bytes = 0, files = 0;
        boolean counting = false, folders = false;
        for (FileItem i : items) {
            if (!i.folder) {
                bytes += Math.max(0, i.size);
                files++;
                continue;
            }
            folders = true;
            Sizes.Size s = Registry.get().sizes().get(pick.source, i.path);
            if (s == null) return "Not counted";
            bytes += s.bytes;
            files += s.files;
            counting |= s.counting;
        }
        return Texts.exactSize(bytes) + (folders ? ", " + Texts.count(files, "file", "files") : "") + (counting ? ", still counting…" : "");
    }

    private View facts(Kit k, FileItem one) {
        LinearLayout l = k.column();
        if (one != null) {
            fact(k, l, "Type", type(one));
        } else {
            int folders = 0;
            for (FileItem i : items) if (i.folder) folders++;
            int files = items.size() - folders;
            fact(k, l, "What", (folders == 0 ? "" : Texts.count(folders, "folder", "folders") + (files == 0 ? "" : ", "))
                    + (files == 0 ? "" : Texts.count(files, "file", "files")));
        }
        size = fact(k, l, "Size", size());
        if (one != null && one.modified >= 0) fact(k, l, "Changed", Texts.exactly(one.modified));
        if (one != null && one.link) leads = fact(k, l, "Leads to", leadsTo);
        Spot in = one == null || pick.items.isEmpty() && where.path.equals("/") ? pick.spot() : where;
        TextView p = fact(k, l, one == null ? "In" : "Path", path(in));
        Type.MONO.on(p);
        if (pick.source.file("/") == null) fact(k, l, "Place", pick.source.name());
        return l;
    }

    private static TextView fact(Kit k, LinearLayout to, String label, String text) {
        TextView name = k.text(Type.NOTE, label, k.look.dim), value = k.text(Type.BODY, text);
        name.setWidth(Math.round(Type.NOTE.size(k.context) * 6.6f));
        LinearLayout l = k.line(name, k.grow(value));
        l.setPadding(0, k.dp(5), 0, k.dp(5));
        to.addView(l);
        return value;
    }
}
