package dev.thorfiles.nav;

import android.text.TextPaint;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;

import java.util.Calendar;

/** The columns at the end of a list that is wide enough for them: type, date and size. */
final class Columns {
    /** What a name needs at least, in letters, before there are columns, and before the type is one of them. */
    private static final int NAME = 21, NAME_WITH_KIND = 25;

    final int width;
    /** Their widths in pixels, 0 for none. */
    final int kind, date, size, gap;

    Columns(Kit k, int width) {
        this.width = width;
        TextPaint p = Type.NOTE.paint(k.context, 0);
        double letter = Type.BODY.size(k.context) * 0.95;
        int d = 0;
        Calendar c = Calendar.getInstance();
        c.set(Calendar.YEAR, 2028);
        c.set(Calendar.DAY_OF_MONTH, 28);
        for (int m = 0; m < 12; m++) {
            c.set(Calendar.MONTH, m);
            d = Math.max(d, (int) Math.ceil(p.measureText(Texts.when(c.getTimeInMillis()))));
        }
        int s = (int) Math.ceil(p.measureText("88.8 MB…")), t = (int) Math.ceil(p.measureText("MMMMM"));
        gap = k.dp(18);
        double room = width - k.dp(72) - d - s - 2 * gap;
        boolean wide = room >= NAME * letter;
        date = wide ? d : 0;
        size = wide ? s : 0;
        kind = wide && room - t - gap >= NAME_WITH_KIND * letter ? t : 0;
    }

    boolean any() {
        return size > 0;
    }

    /** All of them together. */
    int all() {
        return any() ? (kind > 0 ? kind + gap : 0) + date + gap + size : 0;
    }
}
