package dev.thorfiles.nav;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/** How the files of a folder are shown, and which of them. It never changes: each choice makes a new one. */
public final class ViewMode {
    public enum Form {
        /** A grid for folders of pictures and videos, a list for all others. */
        AUTO, LIST, GRID
    }

    /** The sizes of a grid's cells go from 0 to this. */
    public static final int LARGEST = 3;

    public static final ViewMode NORMAL = new ViewMode(Form.AUTO, 1, Order.NORMAL, false, "", Collections.emptySet());

    public final Form form;
    public final int size;
    public final Order order;
    /** Whether names with a dot at the start show. */
    public final boolean hidden;
    /** Only names with all of these words in them, or that fit a pattern such as *.jpg. "" for all. */
    public final String text;
    /** Only files of these kinds. Empty for all. Folders always show, or nobody could get into them. */
    public final Set<Kind> kinds;

    private ViewMode(Form form, int size, Order order, boolean hidden, String text, Set<Kind> kinds) {
        this.form = form;
        this.size = Math.max(0, Math.min(LARGEST, size));
        this.order = order;
        this.hidden = hidden;
        this.text = text;
        this.kinds = Collections.unmodifiableSet(kinds.isEmpty() ? EnumSet.noneOf(Kind.class) : EnumSet.copyOf(kinds));
    }

    public ViewMode form(Form f) {
        return new ViewMode(f, size, order, hidden, text, kinds);
    }

    public ViewMode size(int s) {
        return new ViewMode(form, s, order, hidden, text, kinds);
    }

    public ViewMode order(Order o) {
        return new ViewMode(form, size, o, hidden, text, kinds);
    }

    public ViewMode hidden(boolean show) {
        return new ViewMode(form, size, order, show, text, kinds);
    }

    public ViewMode only(String words, Set<Kind> of) {
        return new ViewMode(form, size, order, hidden, words.trim(), of);
    }

    /** Whether some files are left out because the user asked for others. */
    public boolean filters() {
        return !text.isEmpty() || !kinds.isEmpty();
    }

    public Predicate<FileItem> filter() {
        Predicate<String> names = names(text);
        return i -> (hidden || !i.hidden()) && (kinds.isEmpty() || i.folder || kinds.contains(Kind.of(i))) && names.test(i.name);
    }

    /** Capitals and accents don't matter. */
    public static Predicate<String> names(String text) {
        String t = Order.key(text.trim());
        if (t.isEmpty()) return n -> true;
        if (t.indexOf('*') >= 0 || t.indexOf('?') >= 0) return n -> fits(t, 0, Order.key(n), 0);
        List<String> words = new ArrayList<>();
        for (String w : t.split("\\s+")) words.add(w);
        return n -> {
            String k = Order.key(n);
            for (String w : words) if (!k.contains(w)) return false;
            return true;
        };
    }

    private static boolean fits(String pattern, int p, String name, int n) {
        int star = -1, back = 0;
        while (n < name.length()) {
            char c = p < pattern.length() ? pattern.charAt(p) : 0;
            if (c == '*') {
                star = p++;
                back = n;
            } else if (c != 0 && (c == '?' || c == name.charAt(n))) {
                p++;
                n++;
            } else if (star >= 0) {
                // The star takes one more character, and the rest is tried again.
                p = star + 1;
                n = ++back;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
    }

    /** One short text, for the settings. */
    public String save() {
        StringBuilder k = new StringBuilder();
        for (Kind x : kinds) k.append(k.length() == 0 ? "" : ",").append(x.name());
        return form.name().toLowerCase(Locale.ROOT) + ";" + size + ";" + order.save() + ";" + (hidden ? "all" : "") + ";" + k + ";" + text;
    }

    /** What {@link #save} wrote, or {@link #NORMAL} if that can't be read. */
    public static ViewMode parse(String s) {
        String[] p = s == null ? new String[0] : s.split(";", 6);
        if (p.length < 6) return NORMAL;
        try {
            Set<Kind> kinds = EnumSet.noneOf(Kind.class);
            for (String x : p[4].split(",")) if (!x.isEmpty()) kinds.add(Kind.valueOf(x));
            return new ViewMode(Form.valueOf(p[0].toUpperCase(Locale.ROOT)), Integer.parseInt(p[1]), Order.parse(p[2]), !p[3].isEmpty(), p[5], kinds);
        } catch (IllegalArgumentException e) {
            return NORMAL;
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ViewMode && ((ViewMode) o).save().equals(save());
    }

    @Override
    public int hashCode() {
        return save().hashCode();
    }
}
