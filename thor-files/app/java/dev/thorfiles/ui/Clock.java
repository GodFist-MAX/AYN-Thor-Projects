package dev.thorfiles.ui;

import android.text.format.DateFormat;
import android.view.View;
import android.widget.GridLayout;
import android.widget.LinearLayout;

import java.util.Calendar;
import java.util.function.LongConsumer;

/**
 * A line with a time of day, in minutes since midnight. A tap opens all hours and the minutes in steps of five; left and
 * right change it by five minutes, L1 and R1 by an hour.
 */
public final class Clock extends Row implements PadView {
    private static final int DAY = 24 * 60, STEP = 5;

    private final String label;
    private final LongConsumer changed;
    private int value;

    Clock(Kit k, String label, long minutes, LongConsumer changed) {
        super(k);
        this.label = label;
        this.changed = changed;
        title(label);
        endIcon(Icons.CLOCK);
        set(minutes);
        run(this::open);
    }

    public void set(long minutes) {
        value = (int) Math.floorMod(minutes, (long) DAY);
        end(words(value));
    }

    public int minutes() {
        return value;
    }

    private String words(int minutes) {
        Calendar c = Calendar.getInstance();
        c.set(2000, Calendar.JANUARY, 1, minutes / 60, minutes % 60);
        return DateFormat.getTimeFormat(k.context).format(c.getTime());
    }

    private void choose(int minutes) {
        int before = value;
        set(minutes);
        if (before != value) changed.accept(value);
    }

    private void open() {
        int[] now = {value};
        new Ask(label).view(kit -> grids(kit, now)).main("OK", () -> choose(now[0])).cancel("Cancel").show();
    }

    private static View grids(Kit k, int[] now) {
        Btn[] hours = new Btn[24], minutes = new Btn[60 / STEP];
        Runnable show = () -> {
            for (int i = 0; i < hours.length; i++) hours[i].on(now[0] / 60 == i);
            for (int i = 0; i < minutes.length; i++) minutes[i].on(now[0] % 60 / STEP == i);
        };
        boolean by24 = DateFormat.is24HourFormat(k.context);
        for (int i = 0; i < hours.length; i++) {
            int h = i;
            String s = by24 ? String.valueOf(h) : (h % 12 == 0 ? 12 : h % 12) + (h < 12 ? " am" : " pm");
            hours[i] = k.button(s, () -> {
                now[0] = h * 60 + now[0] % 60;
                show.run();
            });
        }
        for (int i = 0; i < minutes.length; i++) {
            int m = i * STEP;
            minutes[i] = k.button((m < 10 ? ":0" : ":") + m, () -> {
                now[0] = now[0] / 60 * 60 + m;
                show.run();
            });
        }
        show.run();
        LinearLayout l = k.column(grid(k, hours), k.gap(12), grid(k, minutes));
        return l;
    }

    private static View grid(Kit k, Btn[] buttons) {
        GridLayout g = new GridLayout(k.context);
        g.setColumnCount(6);
        for (int i = 0; i < buttons.length; i++) {
            GridLayout.LayoutParams p = new GridLayout.LayoutParams(GridLayout.spec(i / 6), GridLayout.spec(i % 6, 1f));
            p.width = 0;
            p.setMargins(k.dp(2), k.dp(2), k.dp(2), k.dp(2));
            g.addView(buttons[i].tight(), p);
        }
        return g;
    }

    @Override
    public boolean press(Press p) {
        if (p.is(Press.Key.LEFT)) choose(value - STEP);
        else if (p.is(Press.Key.RIGHT)) choose(value + STEP);
        else if (p.is(Press.Key.L1)) choose(value - 60);
        else if (p.is(Press.Key.R1)) choose(value + 60);
        else return false;
        return true;
    }
}
