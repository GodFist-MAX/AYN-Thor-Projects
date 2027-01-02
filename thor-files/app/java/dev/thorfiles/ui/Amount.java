package dev.thorfiles.ui;

import android.text.InputType;
import android.view.Gravity;
import android.widget.LinearLayout;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.LongConsumer;

/** A field for a size with its unit, such as 250 MB. */
public final class Amount extends LinearLayout {
    /** Up to GB. */
    private static final int UNITS = 4;

    private final Field field;
    private final Btn button;
    private final LongConsumer changed;
    private int unit;

    Amount(Kit k, String label, long bytes, LongConsumer changed) {
        super(k.context);
        this.changed = changed;
        setGravity(Gravity.BOTTOM);
        unit = bytes <= 0 ? 2 : 0;
        // The largest unit in which it is a number with no more than two digits after the point.
        for (int i = 1; i < UNITS; i++) if (bytes >= power(i) && bytes % (power(i) / 100) == 0) unit = i;
        String text = bytes < 0 ? "" : BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(power(unit)), 3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        field = k.field(label, text).kind(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.onChange(s -> changed());
        button = k.button(Texts.UNITS[unit], this::units);
        addView(field, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        LayoutParams p = new LayoutParams(k.dp(76), LayoutParams.WRAP_CONTENT);
        p.leftMargin = k.dp(8);
        addView(button, p);
    }

    /** The same units that the sizes of files are shown in. */
    private static long power(int unit) {
        long p = 1;
        for (int i = 0; i < unit; i++) p *= 1000;
        return p;
    }

    private void units() {
        Menu m = new Menu(String.valueOf(field.label()));
        for (int i = 0; i < UNITS; i++) {
            int at = i;
            m.check(Texts.UNITS[i], i == unit, () -> {
                unit = at;
                button.label(Texts.UNITS[at]);
                changed();
            });
        }
        m.show();
    }

    private void changed() {
        changed.accept(bytes());
    }

    /** -1 if there is no number in it. */
    public long bytes() {
        try {
            return new BigDecimal(field.text().trim().replace(',', '.')).multiply(BigDecimal.valueOf(power(unit))).longValue();
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public Field field() {
        return field;
    }
}
