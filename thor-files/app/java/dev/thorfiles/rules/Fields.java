package dev.thorfiles.rules;

import java.util.ArrayList;
import java.util.List;

/** A line of text with several fields, for this part's own small files. Any text fits into a field. */
final class Fields {
    private static final String PLAIN = "\\\t\n\r", SHORT = "\\tnr";

    private Fields() {
    }

    static String write(Object... all) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < all.length; i++) {
            if (i > 0) b.append('\t');
            String s = String.valueOf(all[i]);
            for (int j = 0; j < s.length(); j++) {
                int odd = PLAIN.indexOf(s.charAt(j));
                if (odd < 0) b.append(s.charAt(j));
                else b.append('\\').append(SHORT.charAt(odd));
            }
        }
        return b.toString();
    }

    static List<String> read(String line) {
        List<String> all = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\t') {
                all.add(b.toString());
                b.setLength(0);
            } else if (c == '\\' && i + 1 < line.length()) {
                int odd = SHORT.indexOf(line.charAt(++i));
                if (odd >= 0) b.append(PLAIN.charAt(odd));
            } else {
                b.append(c);
            }
        }
        all.add(b.toString());
        return all;
    }

    /** The field at this place, or "" if the line was written by an older version that didn't have it. */
    static String at(List<String> all, int i) {
        return i < all.size() ? all.get(i) : "";
    }

    static long number(String s, long otherwise) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    static <E extends Enum<E>> E one(Class<E> type, String name, E otherwise) {
        for (E e : type.getEnumConstants()) if (e.name().equals(name)) return e;
        return otherwise;
    }
}
