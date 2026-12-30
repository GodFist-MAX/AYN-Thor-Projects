package dev.thor.livewallpaper.ui;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Library;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What the picker is showing, and what every button does there.
 *
 * <p>The cursor lives here instead of in Android's view focus. The Thor has a window on each screen
 * and buttons go to whichever screen was touched last, so both windows send their keys here.
 */
public final class Deck {
    public static final int COLUMNS = 3;
    private static final List<Fit.Scale> SCALES = List.of(Fit.Scale.STRETCH, Fit.Scale.CROP);
    private static final int[] LKD_FPS = {8, 12, 16, 24, 30};
    private static final int[] OTHER_FPS = {30, 60};

    public enum Key {UP, DOWN, LEFT, RIGHT, A, B, X, Y, L1, R1, START}

    /** The part of the deck the cursor is in. */
    public enum Zone {STATUS, SCREENS, GRID, DOCK}

    public enum Mode {BROWSE, TRY_ON, IMPORT, LINK, MENU, DELETE}

    /** The buttons along the bottom. */
    public enum Action {PUT, TRY_ON, IMPORT, MENU}

    /** Every line a sheet can have. {@link #rows()} picks the ones that apply. */
    public enum Row {FILE, PICTURES, LINK, WAITING, LIVE, CLEAR, SCALE, LKD_FPS, OTHER_FPS, DELETE, KEEP, CONFIRM_DELETE}

    public enum Tone {QUIET, DONE, BUSY, PROBLEM}

    /** One screen's picture. No item means the screen is black. */
    public record Show(Library.Item item, Fit.Crop crop, Fit.Scale scale) {
    }

    /** What the deck asks the activity to do. */
    public interface Host {
        void changed();

        /** Puts a message on the display with {@link Deck#say}, and takes it down after a while. */
        void say(String text, Tone tone);

        void put(Target target, Library.Item item);

        void clear(Target target);

        void delete(Library.Item item);

        void setScale(Fit.Scale scale);

        void setLkdFps(int fps);

        void setOtherFps(int fps);

        void openFile();

        void openPictures();

        void openLink();

        void closeLink();

        void openWallpaperSetting();

        void leave();
    }

    private final Host host;
    private List<Library.Item> items = List.of();
    private Assignments.State assigned;
    private Set<Integer> playing = Set.of();
    private int index;
    private int tapped = -1;
    private Target target = Target.TOP;
    private Zone zone = Zone.DOCK;
    private Mode mode = Mode.BROWSE;
    private Action dock = Action.IMPORT;
    private int row;
    private String notice = "";
    private Tone tone = Tone.QUIET;

    public Deck(Host host, Assignments.State assigned) {
        this.host = host;
        this.assigned = assigned;
    }

    public List<Library.Item> items() {
        return items;
    }

    public int index() {
        return index;
    }

    public Target target() {
        return target;
    }

    public Zone zone() {
        return zone;
    }

    public Mode mode() {
        return mode;
    }

    public Action dock() {
        return dock;
    }

    /** True while A puts the wallpaper on the chosen screen. Elsewhere it chooses what the cursor is on. */
    public boolean aPuts() {
        return zone == Zone.GRID || zone == Zone.DOCK && dock == Action.PUT;
    }

    public int row() {
        return row;
    }

    public Assignments.State assigned() {
        return assigned;
    }

    /** True while Android uses this app as the wallpaper. */
    public boolean live() {
        return !playing.isEmpty();
    }

    /** True while Android draws the wallpaper on this display. */
    public boolean playsOn(int displayId) {
        return playing.contains(displayId);
    }

    /** True while Android draws the wallpaper on every screen of a target. */
    public boolean playsOn(Target target) {
        return (target == Target.BOTTOM || playsOn(Assignments.DISPLAY_TOP))
                && (target == Target.TOP || playsOn(Assignments.DISPLAY_BOTTOM));
    }

    public String notice() {
        return notice;
    }

    public Tone tone() {
        return tone;
    }

    public Library.Item current() {
        return index >= 0 && index < items.size() ? items.get(index) : null;
    }

    /**
     * Takes a fresh library and assignments. The cursor stays on the same wallpaper if it is still there.
     *
     * @param playing the displays Android draws the wallpaper on
     */
    public void update(List<Library.Item> next, Assignments.State state, Set<Integer> playing) {
        Library.Item kept = current();
        boolean wasEmpty = items.isEmpty();
        items = List.copyOf(next);
        assigned = state;
        this.playing = Set.copyOf(playing);
        tapped = -1;
        if (items.isEmpty()) {
            index = 0;
            zone = Zone.DOCK;
            dock = Action.IMPORT;
            if (mode == Mode.TRY_ON || mode == Mode.DELETE) mode = Mode.BROWSE;
        } else if (wasEmpty) {
            index = Math.max(0, indexOf(state.idOn(Assignments.DISPLAY_TOP)));
            zone = Zone.GRID;
            dock = Action.PUT;
        } else {
            int same = kept == null ? -1 : indexOf(kept.id);
            index = same >= 0 ? same : Math.min(index, items.size() - 1);
        }
        row = Math.min(row, Math.max(0, rows().size() - 1));
    }

    /** Moves the cursor to one wallpaper, such as the one that was just imported. */
    public void focus(String id) {
        int found = indexOf(id);
        if (found < 0) return;
        index = found;
        zone = Zone.GRID;
    }

    /** Chooses the screen the buttons work on. */
    public void aim(Target picked) {
        target = picked;
    }

    public void say(String text, Tone tone) {
        notice = text == null ? "" : text;
        this.tone = notice.isEmpty() ? Tone.QUIET : tone;
    }

    // What is on the screens

    /** What a screen really shows with the current assignments. */
    public Show on(int displayId) {
        return show(assigned, displayId);
    }

    /** What a screen would show if the wallpaper under the cursor were put on the chosen target. */
    public Show tryOn(int displayId) {
        Library.Item item = current();
        return show(item == null ? assigned : assigned.with(target, item.id), displayId);
    }

    /** Where a wallpaper is showing right now. */
    public List<Target> placesOf(Library.Item item) {
        List<Target> out = new ArrayList<>();
        if (assigned.span()) {
            if (item.id.equals(assigned.spanId)) out.add(Target.SPAN);
            return out;
        }
        if (item.id.equals(assigned.topId)) out.add(Target.TOP);
        if (item.id.equals(assigned.bottomId)) out.add(Target.BOTTOM);
        return out;
    }

    private Show show(Assignments.State state, int displayId) {
        int found = indexOf(state.idOn(displayId));
        return new Show(found < 0 ? null : items.get(found), Fit.Crop.forDisplay(state.span(), displayId), state.scale);
    }

    // Buttons

    public void press(Key key) {
        tapped = -1;
        switch (mode) {
            case BROWSE -> browse(key);
            case TRY_ON -> tryOnKey(key);
            case IMPORT, MENU, DELETE -> sheet(key);
            case LINK -> {
                if (key == Key.B || key == Key.A) choose(Row.WAITING);
            }
        }
        host.changed();
    }

    private void browse(Key key) {
        switch (key) {
            case L1 -> turn(-1);
            case R1 -> turn(1);
            case Y -> run(Action.TRY_ON);
            case X -> run(Action.IMPORT);
            case START -> run(Action.MENU);
            case B -> {
                if (zone == home()) host.leave();
                else zone = home();
            }
            case A -> {
                switch (zone) {
                    case STATUS -> host.openWallpaperSetting();
                    case SCREENS -> zone = home();
                    case GRID -> run(Action.PUT);
                    case DOCK -> run(dock);
                }
            }
            case UP, DOWN, LEFT, RIGHT -> move(key);
        }
    }

    private void move(Key key) {
        int across = key == Key.LEFT ? -1 : key == Key.RIGHT ? 1 : 0;
        boolean up = key == Key.UP;
        boolean down = key == Key.DOWN;
        switch (zone) {
            case STATUS -> {
                if (down) zone = Zone.SCREENS;
            }
            case SCREENS -> {
                if (up) zone = Zone.STATUS;
                else if (down) zone = home();
                else target = Target.values()[clamp(target.ordinal() + across, Target.values().length)];
            }
            case GRID -> {
                int last = items.size() - 1;
                if (across != 0) index = clamp(index + across, items.size());
                else if (up && index < COLUMNS) zone = Zone.SCREENS;
                else if (up) index -= COLUMNS;
                else if (index / COLUMNS == last / COLUMNS) zone = Zone.DOCK;
                else index = Math.min(index + COLUMNS, last);
            }
            case DOCK -> {
                if (up) zone = items.isEmpty() ? Zone.SCREENS : Zone.GRID;
                else dock = Action.values()[clamp(dock.ordinal() + across, Action.values().length)];
            }
        }
    }

    private void tryOnKey(Key key) {
        switch (key) {
            case A, Y -> {
                mode = Mode.BROWSE;
                put();
            }
            case B -> mode = Mode.BROWSE;
            case L1 -> turn(-1);
            case R1 -> turn(1);
            case LEFT -> index = clamp(index - 1, items.size());
            case RIGHT -> index = clamp(index + 1, items.size());
            default -> {
                // Import and the menu wait until the preview is closed.
            }
        }
    }

    private void sheet(Key key) {
        List<Row> rows = rows();
        Row now = rows.get(row);
        switch (key) {
            case UP -> row = clamp(row - 1, rows.size());
            case DOWN -> row = clamp(row + 1, rows.size());
            case LEFT -> step(now, -1);
            case RIGHT -> step(now, 1);
            case A -> choose(now);
            case B -> back();
            case X -> {
                if (mode == Mode.IMPORT) back();
            }
            case START -> {
                if (mode == Mode.MENU) back();
            }
            default -> {
                // The screen targets do not change under an open sheet.
            }
        }
    }

    // Touch

    /** The first tap shows a wallpaper, a second tap on the same one tries it on. */
    public void tapItem(int position) {
        if (mode != Mode.BROWSE || position < 0 || position >= items.size()) return;
        boolean again = tapped == position;
        index = position;
        zone = Zone.GRID;
        tapped = position;
        if (again) run(Action.TRY_ON);
        host.changed();
    }

    /** A tap on the big preview shows it without the readouts, and another brings them back. */
    public void tapPreview() {
        if (mode == Mode.BROWSE) run(Action.TRY_ON);
        else if (mode == Mode.TRY_ON) mode = Mode.BROWSE;
        host.changed();
    }

    public void tapTarget(Target picked) {
        if (mode != Mode.BROWSE && mode != Mode.TRY_ON) return;
        target = picked;
        zone = home();
        host.changed();
    }

    public void tapDock(Action action) {
        if (mode != Mode.BROWSE) return;
        run(action);
        host.changed();
    }

    public void tapLive() {
        if (mode != Mode.BROWSE) return;
        host.openWallpaperSetting();
        host.changed();
    }

    public void tapRow(Row picked) {
        int found = rows().indexOf(picked);
        if (found < 0) return;
        row = found;
        choose(picked);
        host.changed();
    }

    public void tapStep(Row picked, int by) {
        int found = rows().indexOf(picked);
        if (found < 0) return;
        row = found;
        step(picked, by);
        host.changed();
    }

    // Sheets

    public List<Row> rows() {
        List<Row> out = new ArrayList<>();
        switch (mode) {
            case IMPORT -> {
                out.add(Row.FILE);
                out.add(Row.PICTURES);
                out.add(Row.LINK);
            }
            case LINK -> out.add(Row.WAITING);
            case MENU -> {
                out.add(Row.LIVE);
                if (clearTarget() != null) out.add(Row.CLEAR);
                out.add(Row.SCALE);
                out.add(Row.LKD_FPS);
                out.add(Row.OTHER_FPS);
                if (current() != null) out.add(Row.DELETE);
            }
            case DELETE -> {
                out.add(Row.KEEP);
                out.add(Row.CONFIRM_DELETE);
            }
            case BROWSE, TRY_ON -> {
                // no sheet
            }
        }
        return out;
    }

    /** What "clear" would take down for the chosen target, or null. A span covers both screens, so it goes first. */
    public Target clearTarget() {
        if (assigned.span()) return Target.SPAN;
        if (target == Target.TOP && !assigned.topId.isEmpty()) return Target.TOP;
        if (target == Target.BOTTOM && !assigned.bottomId.isEmpty()) return Target.BOTTOM;
        return null;
    }

    /** The link form was sent or closed. */
    public void linkClosed() {
        if (mode == Mode.LINK) mode = Mode.BROWSE;
    }

    private void open(Mode sheet) {
        mode = sheet;
        row = 0;
    }

    private void back() {
        if (mode == Mode.DELETE) {
            open(Mode.MENU);
            row = Math.max(0, rows().indexOf(Row.DELETE));
        } else {
            mode = Mode.BROWSE;
        }
    }

    private void choose(Row picked) {
        switch (picked) {
            case FILE -> {
                mode = Mode.BROWSE;
                host.openFile();
            }
            case PICTURES -> {
                mode = Mode.BROWSE;
                host.openPictures();
            }
            case LINK -> {
                open(Mode.LINK);
                host.openLink();
            }
            case WAITING -> {
                mode = Mode.BROWSE;
                host.closeLink();
            }
            case LIVE -> {
                mode = Mode.BROWSE;
                host.openWallpaperSetting();
            }
            case CLEAR -> {
                Target clear = clearTarget();
                mode = Mode.BROWSE;
                if (clear != null) host.clear(clear);
            }
            case SCALE -> host.setScale(SCALES.get((SCALES.indexOf(assigned.scale) + 1) % SCALES.size()));
            case LKD_FPS -> host.setLkdFps(LKD_FPS[(nearest(LKD_FPS, assigned.lkdFps) + 1) % LKD_FPS.length]);
            case OTHER_FPS -> host.setOtherFps(OTHER_FPS[(nearest(OTHER_FPS, assigned.otherFps) + 1) % OTHER_FPS.length]);
            case DELETE -> open(Mode.DELETE);
            case KEEP -> back();
            case CONFIRM_DELETE -> {
                Library.Item item = current();
                mode = Mode.BROWSE;
                if (item != null) host.delete(item);
            }
        }
    }

    private void step(Row picked, int by) {
        switch (picked) {
            case SCALE -> {
                Fit.Scale next = SCALES.get(clamp(SCALES.indexOf(assigned.scale) + by, SCALES.size()));
                if (next != assigned.scale) host.setScale(next);
            }
            case LKD_FPS -> {
                int next = LKD_FPS[clamp(nearest(LKD_FPS, assigned.lkdFps) + by, LKD_FPS.length)];
                if (next != assigned.lkdFps) host.setLkdFps(next);
            }
            case OTHER_FPS -> {
                int next = OTHER_FPS[clamp(nearest(OTHER_FPS, assigned.otherFps) + by, OTHER_FPS.length)];
                if (next != assigned.otherFps) host.setOtherFps(next);
            }
            default -> {
                // Left and right only change a value.
            }
        }
    }

    // Actions

    private void run(Action action) {
        switch (action) {
            case PUT -> put();
            case TRY_ON -> {
                if (current() == null) needWallpaper();
                else mode = Mode.TRY_ON;
            }
            case IMPORT -> open(Mode.IMPORT);
            case MENU -> open(Mode.MENU);
        }
    }

    private void put() {
        Library.Item item = current();
        if (item == null) needWallpaper();
        else if (placesOf(item).contains(target)) host.say("Already on " + nameOf(target), Tone.DONE);
        else host.put(target, item);
    }

    private void needWallpaper() {
        host.say("Import a wallpaper first", Tone.PROBLEM);
    }

    private void turn(int by) {
        int count = Target.values().length;
        target = Target.values()[(target.ordinal() + by + count) % count];
    }

    private Zone home() {
        return items.isEmpty() ? Zone.DOCK : Zone.GRID;
    }

    private int indexOf(String id) {
        if (id == null || id.isEmpty()) return -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    public static String nameOf(Target target) {
        return switch (target) {
            case TOP -> "Top";
            case BOTTOM -> "Bottom";
            case SPAN -> "Span";
        };
    }

    private static int clamp(int value, int count) {
        return Math.max(0, Math.min(count - 1, value));
    }

    private static int nearest(int[] choices, int value) {
        int best = 0;
        for (int i = 1; i < choices.length; i++) {
            if (Math.abs(choices[i] - value) < Math.abs(choices[best] - value)) best = i;
        }
        return best;
    }
}
