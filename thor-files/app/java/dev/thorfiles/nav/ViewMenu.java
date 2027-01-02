package dev.thorfiles.nav;

import android.view.View;
import android.widget.LinearLayout;

import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Slide;
import dev.thorfiles.ui.Toggle;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** How a folder is shown: list or grid, the order, and which files. Everything counts at once, and the folder keeps it. */
final class ViewMenu {
    private static final String[] SIZES = {"Small", "Medium", "Large", "Very large"};

    /** What the user calls a kind, and the kinds that belong to it. */
    private static final Map<String, Set<Kind>> KINDS = new LinkedHashMap<>();
    private static final Icon[] KIND_ICONS = {Icons.IMAGE, Icons.VIDEO, Icons.AUDIO, Icons.TEXT, Icons.ARCHIVE, Icons.APP, Icons.GAME, Icons.CODE};

    static {
        KINDS.put("Pictures", EnumSet.of(Kind.IMAGE));
        KINDS.put("Videos", EnumSet.of(Kind.VIDEO));
        KINDS.put("Music", EnumSet.of(Kind.AUDIO));
        KINDS.put("Documents", EnumSet.of(Kind.TEXT, Kind.PDF, Kind.DOCUMENT, Kind.SHEET, Kind.SLIDES, Kind.BOOK));
        KINDS.put("Archives", EnumSet.of(Kind.ARCHIVE));
        KINDS.put("Apps", EnumSet.of(Kind.APP));
        KINDS.put("Games", EnumSet.of(Kind.GAME, Kind.DISC));
        KINDS.put("Code", EnumSet.of(Kind.CODE));
    }

    private final PaneModel pane;
    private ViewMode now;
    private View size;
    private Toggle turned;

    private ViewMenu(PaneModel pane) {
        this.pane = pane;
        now = pane.tab().mode();
    }

    static void show(PaneModel pane) {
        if (pane.spot() != null) new ViewMenu(pane).menu().show();
    }

    /** "pictures", "music, apps", "“jpg”": what the filter lets through, for the line above the files. */
    static String words(ViewMode m) {
        StringBuilder s = new StringBuilder();
        Set<Kind> left = EnumSet.noneOf(Kind.class);
        left.addAll(m.kinds);
        for (Map.Entry<String, Set<Kind>> e : KINDS.entrySet()) {
            if (!m.kinds.containsAll(e.getValue())) continue;
            s.append(s.length() == 0 ? "" : ", ").append(e.getKey());
            left.removeAll(e.getValue());
        }
        if (!m.text.isEmpty()) s.append(s.length() == 0 ? "" : ", ").append('“').append(m.text).append('”');
        return s.toString();
    }

    private void use(ViewMode m) {
        now = m;
        pane.home.view(pane.spot(), m);
        if (size != null) size.setVisibility(m.form == ViewMode.Form.LIST ? View.GONE : View.VISIBLE);
        if (turned != null) turned.note(first());
    }

    private static View room(Kit k, View v) {
        LinearLayout l = k.column(v);
        k.pad(l, 14, 4);
        return l;
    }

    private Menu menu() {
        Menu m = new Menu("View").note(pane.spot().name()).icon(Icons.EYE, 0);
        m.head("Layout").view(k -> room(k, form(k))).view(k -> {
            Slide s = k.slide("Size of the pictures", 0, ViewMode.LARGEST, 1, now.size, v -> SIZES[(int) v], (v, done) -> {
                if (v != now.size) use(now.size((int) v));
            });
            size = s;
            s.setVisibility(now.form == ViewMode.Form.LIST ? View.GONE : View.VISIBLE);
            return s;
        });
        m.head("Order").view(k -> room(k, order(k)))
                .view(k -> turned = k.toggle("The other way round", first(), now.order.turned, b -> use(now.order(new Order(now.order.by, b, now.order.foldersFirst)))))
                .view(k -> k.toggle("Folders first", null, now.order.foldersFirst, b -> use(now.order(new Order(now.order.by, now.order.turned, b)))));
        m.head("Show only").view(k -> {
            Field f = k.field("Part of the name, or a pattern like *.jpg", now.text);
            f.onChange(s -> use(now.only(s, now.kinds)));
            return room(k, f);
        }).view(k -> room(k, kinds(k)));
        m.view(k -> k.toggle("Hidden files", "Their names start with a dot.", now.hidden, b -> use(now.hidden(b))));
        m.head("Other folders");
        m.add(Icons.FOLDER_LINES, "The same in all folders in here", () -> {
            Views.inside(pane.spot(), now);
            pane.home.viewsChanged();
            Say.it("All folders in “" + pane.spot().name() + "” look like this now.");
        });
        m.add(Icons.CHECK_ALL, "The same everywhere", () -> {
            Views.everywhere(now);
            pane.home.viewsChanged();
            Say.it("All folders look like this now.");
        });
        m.add(Icons.UNDO, "Back to normal", () -> {
            Views.folder(pane.spot(), null);
            pane.home.viewsChanged();
        });
        return m;
    }

    private View form(Kit k) {
        return k.chips(false, on -> use(now.form(ViewMode.Form.valueOf(on.iterator().next()))))
                .add(ViewMode.Form.AUTO.name(), "Automatic", null, now.form == ViewMode.Form.AUTO)
                .add(ViewMode.Form.LIST.name(), "List", Icons.LIST, now.form == ViewMode.Form.LIST)
                .add(ViewMode.Form.GRID.name(), "Grid", Icons.GRID, now.form == ViewMode.Form.GRID);
    }

    private String first() {
        switch (now.order.by) {
            case TIME: return now.order.turned ? "Old ones first" : "New ones first";
            case SIZE: return now.order.turned ? "Small ones first" : "Large ones first";
            default: return now.order.turned ? "Z to A" : "A to Z";
        }
    }

    private View order(Kit k) {
        Chips c = k.chips(false, on -> use(now.order(new Order(Order.By.valueOf(on.iterator().next()), now.order.turned, now.order.foldersFirst))));
        for (Order.By b : Order.By.values()) c.add(b.name(), b.label, null, now.order.by == b);
        return c;
    }

    private View kinds(Kit k) {
        Chips c = k.chips(true, on -> {
            Set<Kind> all = EnumSet.noneOf(Kind.class);
            for (String id : on) all.addAll(KINDS.get(id));
            use(now.only(now.text, all));
        });
        int i = 0;
        for (Map.Entry<String, Set<Kind>> e : KINDS.entrySet()) c.add(e.getKey(), e.getKey(), KIND_ICONS[i++], now.kinds.containsAll(e.getValue()));
        return c;
    }
}
