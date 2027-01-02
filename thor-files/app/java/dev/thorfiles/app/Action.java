package dev.thorfiles.app;

import android.view.KeyEvent;

import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Press;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Something that can be done with files or with a folder. It shows in menus and, if the user wants it there, in the tool
 * bar, and it can have a button of the controller and a key. See {@code PARTS.md} for the buttons that are taken.
 */
public final class Action {
    /** Where it stands in a menu. */
    public enum Group {
        OPEN, TRANSFER, CHANGE, MAKE, SHARE, MORE, DELETE
    }

    public final String id, name;
    public final Icon icon;
    /** Whether it is about items. The others are about the folder. */
    public final boolean items;
    private Group group = Group.MORE;
    private Press button;
    private int key;
    private boolean ctrl, danger;
    private Predicate<Pick> fits = p -> true;
    private Function<Pick, String> label;
    private String brief;
    private Consumer<Pick> run;

    private Action(String id, String name, Icon icon, boolean items) {
        this.id = id;
        this.name = name;
        this.icon = icon;
        this.items = items;
    }

    /** About one or several files or folders. The id stays the same for ever, such as "ops.copy": the tool bar keeps it. */
    public static Action onItems(String id, String name, Icon icon) {
        return new Action(id, name, icon, true);
    }

    /** About the folder that the pane shows. */
    public static Action onFolder(String id, String name, Icon icon) {
        return new Action(id, name, icon, false);
    }

    public Action group(Group g) {
        group = g;
        return this;
    }

    public Action button(Press p) {
        button = p;
        return this;
    }

    /** One of {@link KeyEvent}'s key codes, for a keyboard. */
    public Action key(int code, boolean withCtrl) {
        key = code;
        ctrl = withCtrl;
        return this;
    }

    /** When it can be used. Asked often, on the main thread: it only looks at what is in the pick. */
    public Action when(Predicate<Pick> p) {
        fits = p;
        return this;
    }

    /** A name that says more, such as "Copy 3 files to Download". */
    public Action label(Function<Pick, String> f) {
        label = f;
        return this;
    }

    /** One or two words for the tool bar, where the name has no room. */
    public Action brief(String s) {
        brief = s;
        return this;
    }

    /** It deletes something or can't be taken back. */
    public Action danger() {
        danger = true;
        return this;
    }

    public Action run(Consumer<Pick> r) {
        run = r;
        return this;
    }

    public boolean fits(Pick p) {
        return items != p.items.isEmpty() && fits.test(p);
    }

    public String label(Pick p) {
        return label == null ? name : label.apply(p);
    }

    public String brief() {
        return brief == null ? name : brief;
    }

    public void start(Pick p) {
        run.accept(p);
    }

    public Group group() {
        return group;
    }

    public Press button() {
        return button;
    }

    /** How its key is written, such as "Ctrl + C", or null. */
    public String keyText() {
        if (key == 0) return null;
        String name = key == KeyEvent.KEYCODE_FORWARD_DEL ? "Delete" : KeyEvent.keyCodeToString(key).replace("KEYCODE_", "");
        return (ctrl ? "Ctrl + " : "") + name;
    }

    public boolean isDanger() {
        return danger;
    }

    public boolean isKey(KeyEvent e) {
        return key != 0 && e.getKeyCode() == key && e.isCtrlPressed() == ctrl;
    }
}
