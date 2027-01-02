package dev.thorfiles.ops.screens;

import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Thumbs;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.ops.Choice;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ops.Question;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Overlay;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Tile;
import dev.thorfiles.ui.Toggle;
import dev.thorfiles.ui.Type;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

/** Two files have the same name. Shows both, side by side, and what can be done. */
final class ConflictBox extends Overlay {
    /** Whoever presses a button at the moment in which this comes up has meant something else. */
    private static final long CALM = 350;

    private final Board board;
    private final Job job;
    private final Question q;
    private final Map<Choice, Btn> buttons = new EnumMap<>(Choice.class);
    private long since;
    private boolean all;
    private Toggle same;

    ConflictBox(Board board, Job job, Question q) {
        this.board = board;
        this.job = job;
        this.q = q;
    }

    @Override
    protected FrameLayout.LayoutParams place(Kit k, int width, int height) {
        FrameLayout.LayoutParams p = super.place(k, width, height);
        p.width = Math.min(k.dp(720), width - k.dp(24));
        return p;
    }

    @Override
    protected View make(Kit k) {
        if (since == 0) since = SystemClock.uptimeMillis();
        TextView title = k.text(Type.TITLE, Phrases.title(q));
        title.setAccessibilityHeading(true);
        String where = "In " + Phrases.place(q.there.source, FilePath.parent(q.there.item.path));
        TextView note = k.text(Type.NOTE, q.more == 0 ? where : where + " · " + Texts.number(q.more) + " more like this", k.look.dim);

        LinearLayout sides = new LinearLayout(k.context);
        sides.addView(side(k, q.coming, q.there, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        second.leftMargin = k.dp(10);
        sides.addView(side(k, q.there, q.coming, false), second);

        LinearLayout inner = k.column(sides);
        if (q.choices.contains(Choice.REPLACE)) inner.addView(k.pad(k.text(Type.NOTE, Phrases.text(job, q), q.forever ? k.look.warn : k.look.dim), 2, 10));
        same = null;
        if (q.more > 0) {
            same = k.toggle("The same answer for the other " + (q.more == 1 ? "one" : Texts.number(q.more)), null, all, b -> {
                all = b;
                extras();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            p.setMargins(-k.dp(12), 0, -k.dp(12), 0);
            inner.addView(same, p);
        }

        LinearLayout l = k.column(title, k.gap(3), note, k.gap(12));
        l.setBackground(k.box(k.look.menu, 18));
        l.setClipToOutline(true);
        l.setElevation(k.dp(8));
        k.pad(l, 18, 16);
        l.addView(k.scroll(inner), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        l.addView(k.gap(10));
        l.addView(buttons(k));
        return l;
    }

    private View side(Kit k, Question.Side s, Question.Side other, boolean comes) {
        FileItem i = s.item, o = other.item;
        boolean sizes = !i.folder && !o.folder, bigger = sizes && i.size > o.size, newer = i.modified >= 0 && o.modified >= 0 && i.modified > o.modified;
        // Two sizes or times that look the same and aren't are written out.
        boolean closeSize = sizes && i.size != o.size && Texts.size(i.size).equals(Texts.size(o.size));
        boolean closeTime = i.modified != o.modified && Texts.when(i.modified).equals(Texts.when(o.modified));
        String size = i.folder ? "Folder" : closeSize ? Texts.exactSize(i.size) : Texts.size(i.size);
        String time = i.modified < 0 ? "No date" : closeTime ? Texts.exactly(i.modified) : Texts.when(i.modified);

        LinearLayout texts = k.column(
                k.text(Type.HEAD, comes ? "New" : "There now", comes ? k.accent : k.look.dim), k.gap(4),
                fact(k, size, bigger ? "bigger" : sizes && i.size == o.size ? "same size" : null, bigger),
                fact(k, time, newer ? "newer" : i.modified >= 0 && i.modified == o.modified ? "same date" : null, newer), k.gap(2),
                k.text(Type.NOTE, Phrases.place(s.source, FilePath.parent(i.path)), k.look.dim));
        LinearLayout l = k.line(picture(k, s), k.gap(12), k.grow(texts));
        l.setGravity(Gravity.TOP);
        l.setBackground(k.box(k.fill, 14));
        k.pad(l, 10, 10);
        return l;
    }

    private static View fact(Kit k, String text, String word, boolean good) {
        Flow f = k.flow(k.text(Type.BODY, text));
        if (word != null) f.addView(k.text(Type.NOTE, word, good ? k.look.good : k.look.dim));
        return f;
    }

    private View picture(Kit k, Question.Side s) {
        Tile t = k.tile();
        Kind kind = Kind.of(s.item);
        Icon icon = Icons.of(kind);
        if (kind == Kind.FOLDER) t.solidIcon(icon, k.look.kind(kind));
        else t.icon(icon, k.look.kind(kind));
        t.setLayoutParams(new LinearLayout.LayoutParams(k.dp(84), k.dp(80)));
        try {
            show(t, Sources.get(s.source), s.item, k.dp(84));
        } catch (IOException e) {
            // It keeps its icon.
        }
        return t;
    }

    private static void show(Tile t, FileSource source, FileItem item, int pixels) {
        Bitmap b = Thumbs.get(source, item, pixels, () -> show(t, source, item, pixels));
        if (b != null) t.picture(b);
    }

    private View buttons(Kit k) {
        Flow f = k.flow();
        buttons.clear();
        for (Choice c : q.choices) {
            Runnable run = () -> answer(c);
            Btn b;
            switch (c) {
                case KEEP_BOTH: b = q.coming.item.folder ? k.button(null, "Keep both", run) : k.mainButton(null, "Keep both", run); break;
                case MERGE: b = k.mainButton(null, "Put them together", run); break;
                case REPLACE: b = q.forever ? k.dangerButton(null, "Replace", run) : k.button("Replace", run); break;
                case SKIP: b = k.button("Skip", run); break;
                case NEWER: b = k.button("Replace older ones", run); break;
                case DIFFERENT: b = k.button("Replace different ones", run); break;
                case STOP: b = k.flatButton(null, "Stop", run); break;
                default: continue;
            }
            buttons.put(c, b);
            f.addView(b);
        }
        extras();
        return f;
    }

    /** These two only make sense for several files. */
    private void extras() {
        for (Choice c : new Choice[] {Choice.NEWER, Choice.DIFFERENT}) {
            Btn b = buttons.get(c);
            if (b != null) b.setVisibility(all ? View.VISIBLE : View.GONE);
        }
    }

    private void answer(Choice c) {
        if (!isOpen() || SystemClock.uptimeMillis() - since < CALM) return;
        board.answer(job, q, c, all && c != Choice.STOP);
        close();
    }

    @Override
    protected View first() {
        Btn b = buttons.get(Choice.MERGE);
        return b != null ? b : buttons.get(Choice.KEEP_BOTH);
    }

    @Override
    public boolean press(Press p) {
        if (SystemClock.uptimeMillis() - since < CALM) return true;
        if (!p.is(Press.Key.Y) || same == null) return false;
        same.performClick();
        return true;
    }

    @Override
    protected void closed() {
        board.gone(job, q);
    }
}
