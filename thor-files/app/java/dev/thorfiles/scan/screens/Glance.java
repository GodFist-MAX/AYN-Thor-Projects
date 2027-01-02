package dev.thorfiles.scan.screens;

import android.graphics.Canvas;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

import java.util.ArrayList;
import java.util.List;

/** A card with the first few lines of a list. A press on it leads to all of them, where names have the room that they need. */
final class Glance extends Drawn {
    private static final int HEAD = 40, LINE = 31, SHORT = 58;

    static final class Line {
        final Icon icon;
        final int color;
        final String name, end;

        Line(Icon icon, int color, String name, String end) {
            this.icon = icon;
            this.color = color;
            this.name = name;
            this.end = end;
        }
    }

    private final Icon icon;
    private final String title;
    private final boolean roomy;
    private final Words head, note;
    private final List<Words[]> texts = new ArrayList<>();
    private List<Line> lines = new ArrayList<>();
    private double part = -2;

    /** Not roomy: only what it is, and one line about it. */
    Glance(Kit k, Icon icon, String title, boolean roomy, Runnable run) {
        super(k, 14);
        this.icon = icon;
        this.title = title;
        this.roomy = roomy;
        head = new Words(Type.LABEL.paint(k.context, 0), 1, false);
        head.set(title);
        note = new Words(Type.NOTE.paint(k.context, 0), 1, true);
        setOnClickListener(v -> run.run());
    }

    /** How far it is with looking, from 0 to 1, or less than 0 if it isn't. */
    Glance set(String says, List<Line> now, double part) {
        note.set(says.isEmpty() && !roomy && !now.isEmpty() ? now.get(0).name + ", " + now.get(0).end : says);
        lines = now;
        this.part = part;
        while (texts.size() < now.size()) {
            texts.add(new Words[]{new Words(Type.NOTE.paint(k.context, 0), 1, true), new Words(Type.NOTE.paint(k.context, 0), 1, false)});
        }
        for (int i = 0; i < now.size(); i++) {
            texts.get(i)[0].set(now.get(i).name);
            texts.get(i)[1].set(now.get(i).end);
        }
        setContentDescription(note.isEmpty() ? title : title + ", " + note.text());
        invalidate();
        return this;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(resolveSize(k.dp(280), w), resolveSize(k.dp(roomy ? HEAD + 3 * LINE + 10 : SHORT), h));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight(), side = k.dp(14);
        box(c, 0, 0, w, h, radius(), isPressed() ? look.press : k.fill);
        float s = k.dp(20), high = roomy ? k.dp(HEAD) : h, x = side + s + k.dp(10);
        icon.draw(c, side, (high - s) / 2, s, k.accent);
        Icons.CHEVRON_RIGHT.draw(c, w - side - k.dp(16), (high - k.dp(16)) / 2, k.dp(16), look.dim);
        int room = (int) (w - side - k.dp(24) - x);
        if (roomy) {
            head.fit(room);
            head.draw(c, x, (high - head.height()) / 2, look.text);
            note.fit((int) (room - head.width() - k.dp(10)));
            note.draw(c, x + room - note.width(), (high - note.height()) / 2, look.dim);
            drawLines(c, w - side, high, h - k.dp(8));
        } else {
            head.fit(room);
            note.fit(room);
            float y = (high - head.height() - note.height()) / 2;
            head.draw(c, x, y, look.text);
            note.draw(c, x, y + head.height(), look.dim);
        }
        if (part < 0) return;
        float bar = k.dp(3);
        box(c, side, h - bar - k.dp(4), w - side, h - k.dp(4), bar / 2, look.press);
        box(c, side, h - bar - k.dp(4), side + Math.max(bar, (float) ((w - 2 * side) * Math.min(1, part))), h - k.dp(4), bar / 2, k.accent);
    }

    private void drawLines(Canvas c, int right, float top, float bottom) {
        float line = k.dp(LINE), s = k.dp(18), left = k.dp(14);
        for (int i = 0; i < lines.size() && top + line <= bottom + 1; i++, top += line) {
            Line l = lines.get(i);
            Words name = texts.get(i)[0], end = texts.get(i)[1];
            l.icon.draw(c, left + k.dp(1), top + (line - s) / 2, s, l.color);
            end.fit(k.dp(120));
            end.draw(c, right - end.width(), top + (line - end.height()) / 2, look.dim);
            float x = left + k.dp(30);
            name.fit((int) (right - end.width() - k.dp(10) - x));
            name.draw(c, x, top + (line - name.height()) / 2, look.text);
        }
    }
}
