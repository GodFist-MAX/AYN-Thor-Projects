package dev.thorfiles.ui;

/** One press on the controller, or of a key on a keyboard that means the same. */
public final class Press {
    public enum Key {
        UP, DOWN, LEFT, RIGHT, A, B, X, Y, L1, R1, R2, L3, R3, START, SELECT;

        public boolean isWay() {
            return ordinal() <= RIGHT.ordinal();
        }
    }

    public final Key key;
    /** With L2 held, or tapped just before: the second meaning of the button. */
    public final boolean second;
    /** Comes again because the button is held. */
    public final boolean again;

    public Press(Key key, boolean second, boolean again) {
        this.key = key;
        this.second = second;
        this.again = again;
    }

    public static Press of(Key key) {
        return new Press(key, false, false);
    }

    /** L2 and the button. */
    public static Press second(Key key) {
        return new Press(key, true, false);
    }

    /** A plain press of this button. */
    public boolean is(Key k) {
        return key == k && !second;
    }

    /** Whether both mean the same button, held or not. */
    public boolean same(Press p) {
        return p != null && p.key == key && p.second == second;
    }

    /** How it is written in a menu, such as "L2 + A". */
    public String text() {
        return (second ? "L2 + " : "") + name(key);
    }

    private static String name(Key k) {
        switch (k) {
            case UP: return "Up";
            case DOWN: return "Down";
            case LEFT: return "Left";
            case RIGHT: return "Right";
            case START: return "Start";
            case SELECT: return "Select";
            default: return k.name();
        }
    }

    @Override
    public String toString() {
        return text() + (again ? " again" : "");
    }
}
