package dev.thorfiles.app;

import android.view.ViewGroup;
import android.widget.LinearLayout;

import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** The lines of all {@link Sign}s, on the strip of each display that lies next to the other one. */
final class Signs {
    private static final long STEP = 100;
    private static final List<Sign> ALL = new ArrayList<>();
    private static final AtomicBoolean COMING = new AtomicBoolean();

    private static final class Strip extends LinearLayout {
        final List<Sign> signs;
        final List<Row> rows = new ArrayList<>();
        final List<Btn> stops = new ArrayList<>();

        Strip(Kit k, List<Sign> signs) {
            super(k.context);
            this.signs = signs;
            setOrientation(VERTICAL);
            setBackgroundColor(k.look.bar);
            for (Sign s : signs) {
                Row r = k.row(s.icon == null ? Icons.REFRESH : s.icon, "", null).compact(true);
                if (s.tap != null) r.run(s.tap);
                r.does("Open");
                Btn stop = k.iconButton(Icons.CLOSE, "Stop", () -> {
                    if (s.stop != null) s.stop.run();
                });
                rows.add(r);
                stops.add(stop);
                addView(k.line(k.grow(r), stop, k.gap(6)));
            }
            set(k);
        }

        void set(Kit k) {
            for (int i = 0; i < signs.size(); i++) {
                Sign s = signs.get(i);
                rows.get(i).title(s.text).end(s.part >= 0 ? Math.round(s.part * 100) + " %" : null).part(s.part);
                rows.get(i).endIcon(s.warning ? Icons.WARNING : null);
                stops.get(i).setVisibility(s.stop == null ? GONE : VISIBLE);
            }
        }
    }

    private Signs() {
    }

    static void add(Sign s) {
        Work.main(() -> {
            if (!ALL.contains(s) && s.shown) ALL.add(s);
            refresh();
        });
    }

    static void remove(Sign s) {
        Work.main(() -> {
            ALL.remove(s);
            refresh();
        });
    }

    /** Copies report more often than anyone can read. */
    static void changed() {
        if (COMING.compareAndSet(false, true)) Work.later(STEP, Signs::refresh);
    }

    static void refresh() {
        COMING.set(false);
        List<Stage> stages = Show.stages();
        for (Stage s : stages) {
            // The lower edge of the top display and the upper edge of the bottom one meet at the hinge.
            boolean above = stages.size() > 1 && !s.top;
            ViewGroup at = above ? s.head() : s.foot(), away = above ? s.foot() : s.head();
            // The edge changes when a display comes or goes.
            away.removeView(in(away));
            Strip there = in(at);
            Kit k = Kit.of(s);
            if (there != null && there.signs.equals(ALL) && there.getTag() == k.look) {
                there.set(k);
                continue;
            }
            if (there != null) at.removeView(there);
            if (ALL.isEmpty()) continue;
            Strip strip = new Strip(k, new ArrayList<>(ALL));
            strip.setTag(k.look);
            at.addView(strip, 0);
        }
    }

    private static Strip in(ViewGroup edge) {
        for (int i = 0; i < edge.getChildCount(); i++) if (edge.getChildAt(i) instanceof Strip) return (Strip) edge.getChildAt(i);
        return null;
    }
}
