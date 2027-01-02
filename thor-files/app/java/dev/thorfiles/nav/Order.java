package dev.thorfiles.nav;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** How the files of a folder are sorted. Names count like people read them: "file 2" comes before "file 10". */
public final class Order {
    public enum By {
        NAME("Name"), TIME("Date"), SIZE("Size"), KIND("Type");

        public final String label;

        By(String label) {
            this.label = label;
        }
    }

    public static final Order NORMAL = new Order(By.NAME, false, true);

    public final By by;
    /** The other way round: Z to A, oldest first, smallest first. */
    public final boolean turned;
    public final boolean foldersFirst;

    public Order(By by, boolean turned, boolean foldersFirst) {
        this.by = by;
        this.turned = turned;
        this.foldersFirst = foldersFirst;
    }

    private static final class Keyed {
        final FileItem item;
        final String name;
        final int kind;
        final String ending;

        Keyed(FileItem item, boolean kinds) {
            this.item = item;
            name = key(item.name);
            kind = kinds ? Kind.of(item).ordinal() : 0;
            ending = kinds ? FilePath.ending(item.name) : "";
        }
    }

    /** A new sorted list. */
    public List<FileItem> sort(Collection<FileItem> items) {
        List<Keyed> all = new ArrayList<>(items.size());
        for (FileItem i : items) all.add(new Keyed(i, by == By.KIND));
        all.sort(comparator());
        List<FileItem> out = new ArrayList<>(all.size());
        for (Keyed k : all) out.add(k.item);
        return out;
    }

    private Comparator<Keyed> comparator() {
        Comparator<Keyed> names = (a, b) -> {
            int c = compare(a.name, b.name);
            return c != 0 ? c : a.item.name.compareTo(b.item.name);
        };
        Comparator<Keyed> main;
        switch (by) {
            case TIME:
                main = (a, b) -> Long.compare(b.item.modified, a.item.modified);
                break;
            case SIZE:
                main = (a, b) -> Long.compare(b.item.size, a.item.size);
                break;
            case KIND:
                main = (a, b) -> a.kind != b.kind ? a.kind - b.kind : a.ending.compareTo(b.ending);
                break;
            default:
                main = names;
        }
        if (turned) main = main.reversed();
        if (by != By.NAME) main = main.thenComparing(names);
        if (!foldersFirst) return main;
        Comparator<Keyed> folders = (a, b) -> Boolean.compare(b.item.folder, a.item.folder);
        return folders.thenComparing(main);
    }

    /** The name without capitals and accents. */
    static String key(String name) {
        String n = name;
        for (int i = 0; i < n.length(); i++) {
            if (n.charAt(i) < 128) continue;
            StringBuilder b = new StringBuilder(n.length());
            String d = Normalizer.normalize(n, Normalizer.Form.NFD);
            for (int j = 0; j < d.length(); j++) {
                if (Character.getType(d.charAt(j)) != Character.NON_SPACING_MARK) b.append(d.charAt(j));
            }
            n = b.toString();
            break;
        }
        return n.toLowerCase(Locale.ROOT);
    }

    /** Compares two keys. Digits count as the number that they make. */
    static int compare(String a, String b) {
        int i = 0, j = 0, n = a.length(), m = b.length();
        while (i < n && j < m) {
            char c = a.charAt(i), d = b.charAt(j);
            if (digit(c) && digit(d)) {
                int zi = i, zj = j;
                while (i < n && a.charAt(i) == '0') i++;
                while (j < m && b.charAt(j) == '0') j++;
                int si = i, sj = j;
                while (i < n && digit(a.charAt(i))) i++;
                while (j < m && digit(b.charAt(j))) j++;
                if (i - si != j - sj) return (i - si) - (j - sj);
                for (int k = 0; k < i - si; k++) {
                    int e = a.charAt(si + k) - b.charAt(sj + k);
                    if (e != 0) return e;
                }
                // The same number with more zeros in front comes later, but only if nothing else differs.
                if (si - zi != sj - zj) {
                    int rest = compare(a.substring(i), b.substring(j));
                    return rest != 0 ? rest : (si - zi) - (sj - zj);
                }
                continue;
            }
            if (c != d) return weight(c) - weight(d);
            i++;
            j++;
        }
        return (n - i) - (m - j);
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    /** Signs before digits before letters. A space comes first, so "a b" stands before "a-b" and "ab". */
    private static int weight(char c) {
        if (c == ' ') return 0;
        if (c < 128 && !Character.isLetterOrDigit(c)) return 1 + c;
        return 200 + c;
    }

    /** "name", "-size", "time/mixed": short, for the settings of a folder. */
    public String save() {
        return (turned ? "-" : "") + by.name().toLowerCase(Locale.ROOT) + (foldersFirst ? "" : "/mixed");
    }

    public static Order parse(String s) {
        if (s == null || s.isEmpty()) return NORMAL;
        boolean turned = s.startsWith("-"), mixed = s.endsWith("/mixed");
        String by = s.substring(turned ? 1 : 0, s.length() - (mixed ? 6 : 0)).toUpperCase(Locale.ROOT);
        for (By b : By.values()) {
            if (b.name().equals(by)) return new Order(b, turned, !mixed);
        }
        return NORMAL;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Order && ((Order) o).save().equals(save());
    }

    @Override
    public int hashCode() {
        return save().hashCode();
    }
}
