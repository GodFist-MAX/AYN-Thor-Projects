package dev.thorfiles.ui;

import java.util.function.IntConsumer;

/** A line with one of several values. Pressing it opens them as a menu; left and right go through them. */
public final class Choice extends Row implements PadView {
    private final String label;
    private final String[] values;
    private final IntConsumer changed;
    private int chosen;

    Choice(Kit k, String label, String[] values, int chosen, IntConsumer changed) {
        super(k);
        this.label = label;
        this.values = values;
        this.changed = changed;
        title(label);
        endIcon(Icons.CHEVRON_DOWN);
        set(chosen);
        run(this::open);
    }

    public void set(int i) {
        chosen = Math.max(0, Math.min(values.length - 1, i));
        end(values[chosen]);
    }

    public int chosen() {
        return chosen;
    }

    private void choose(int i) {
        if (i == chosen) return;
        set(i);
        changed.accept(i);
    }

    private void open() {
        Menu m = new Menu(label);
        for (int i = 0; i < values.length; i++) {
            int at = i;
            m.check(values[i], i == chosen, () -> choose(at));
        }
        m.show();
    }

    @Override
    public boolean press(Press p) {
        if (p.is(Press.Key.LEFT) && chosen > 0) choose(chosen - 1);
        else if (p.is(Press.Key.RIGHT) && chosen < values.length - 1) choose(chosen + 1);
        else return p.is(Press.Key.LEFT) || p.is(Press.Key.RIGHT);
        return true;
    }
}
