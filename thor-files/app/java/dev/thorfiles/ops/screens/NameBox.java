package dev.thorfiles.ops.screens;

import android.view.View;
import android.widget.TextView;

import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.Names;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Type;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/** Asks for the name of something new, or for another name of something that is there. */
final class NameBox {
    private final String title, button, old;
    private final Icon icon;
    private final boolean paths;
    private final Set<String> taken;
    private final Consumer<String> run;
    private String text, note;
    private Field field;
    private TextView says;

    /** With "paths", folders in folders can be given at once. */
    private NameBox(String title, Icon icon, String old, String text, boolean paths, String button, Set<String> taken, Consumer<String> run) {
        this.title = title;
        this.icon = icon;
        this.old = old;
        this.text = text;
        this.paths = paths;
        this.button = button;
        this.taken = taken;
        this.run = run;
    }

    /** "Folder" can be null. It only helps with saying early that a name is taken. */
    static void rename(Spot spot, Iterable<FileItem> folder) {
        String name = FilePath.name(spot.path), parent = FilePath.parent(spot.path);
        Set<String> taken = names(folder);
        taken.remove(name);
        new NameBox("Rename", Icons.RENAME, name, name, false, "Rename", taken, to -> {
            if (!to.equals(name)) Hub.ops().rename(spot.source.id(), Collections.singletonMap(spot.path, FilePath.join(parent, to)));
        }).show();
    }

    static void newFolder(Spot in, Iterable<FileItem> folder) {
        NameBox b = new NameBox("New folder", Icons.NEW_FOLDER, null, "", true, "Make it", names(folder), name -> Hub.ops().newFolder(in.source.id(), FilePath.join(in.path, name)));
        b.note = "In " + Where.name(in);
        b.show();
    }

    static void newFile(Spot in, Iterable<FileItem> folder) {
        Set<String> taken = names(folder);
        String name = "New file.txt";
        for (int n = 1; taken.contains(name); n++) name = Names.numbered("New file.txt", n, false);
        NameBox b = new NameBox("New file", Icons.NEW_FILE, null, name, true, "Make it", taken, s -> Hub.ops().newFile(in.source.id(), FilePath.join(in.path, s)));
        b.note = "In " + Where.name(in);
        b.show();
    }

    /** A new folder with these files in it. */
    static void gather(Pick p) {
        NameBox b = new NameBox("New folder with " + Where.what(p), Icons.NEW_FOLDER, null, p.one() == null ? "" : Names.stem(p.one().name), true, "Move them in",
                names(p.pane == null ? null : p.pane.items()), name -> {
            Registry.get().jobs().move(p.source, p.paths(), p.source, FilePath.join(p.folder, name));
            if (p.pane != null) p.pane.unmark();
        });
        b.show();
    }

    private static Set<String> names(Iterable<FileItem> folder) {
        Set<String> all = new HashSet<>();
        if (folder != null) for (FileItem i : folder) all.add(i.name);
        return all;
    }

    private void show() {
        Ask a = new Ask(title).icon(icon);
        if (note != null) a.text(note);
        a.view(k -> {
            field = k.field("Name", text);
            says = k.text(Type.NOTE, "", k.look.dim);
            k.pad(says, 2, 4);
            field.selectStem();
            field.onChange(s -> {
                text = s;
                says();
            });
            says();
            return k.column(field, says);
        }).mainIf(button, () -> {
            String wrong = wrong();
            if (wrong == null) run.accept(name());
            else field.error(wrong);
            return wrong == null;
        }).cancel("Cancel").show();
    }

    private String name() {
        String s = text.trim();
        while (paths && s.endsWith("/")) s = s.substring(0, s.length() - 1);
        while (paths && s.startsWith("/")) s = s.substring(1);
        return s;
    }

    private String wrong() {
        String name = name();
        for (String s : paths ? name.split("/", -1) : new String[] {name}) {
            Names.Fault f = Names.fault(s);
            if (f != null && f != Names.Fault.FAT_ONLY) return Where.fault(f);
        }
        return taken.contains(name) ? "“" + name + "” is there already." : null;
    }

    /** What is worth knowing although it can be done. */
    private void says() {
        String name = name(), s = "";
        if (Names.fault(name) == Names.Fault.FAT_ONLY) {
            s = "SD cards and shared storage can't have \\ : * ? \" < > | in a name. There it gets a “_” instead.";
        } else if (old != null && !name.isEmpty() && !Names.ending(name).equals(Names.ending(old))) {
            s = Names.ending(name).isEmpty() ? "Without “." + Names.ending(old) + "” at the end, apps may not know what it is."
                    : Names.ending(old).isEmpty() ? "" : "The ending is another one: it was “." + Names.ending(old) + "”.";
        }
        says.setText(s);
        says.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
    }
}
