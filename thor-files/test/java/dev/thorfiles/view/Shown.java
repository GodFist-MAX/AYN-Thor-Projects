package dev.thorfiles.view;

import java.util.List;

/** Writes a document down in short, so that tests can say what they want. */
final class Shown {
    private Shown() {
    }

    static String of(Doc d) {
        return of(d, d.blocks);
    }

    static String of(Doc d, List<Doc.Block> blocks) {
        StringBuilder b = new StringBuilder();
        for (Doc.Block k : blocks) {
            b.append("  ".repeat(k.indent)).append("> ".repeat(k.quotes));
            if (k.align == Doc.Align.CENTER) b.append("<center>");
            if (k.align == Doc.Align.END) b.append("<end>");
            if (k.marker != null) b.append(k.marker).append(' ');
            switch (k.kind) {
                case HEADING:
                    b.append("#".repeat(k.level)).append(' ').append(text(d, k));
                    break;
                case CODE:
                    b.append('`').append(k.language == null ? "" : k.language + ":").append(text(d, k)).append('`');
                    break;
                case RULE:
                    b.append("---");
                    break;
                case PAGE:
                    b.append("===");
                    break;
                case PICTURE:
                    b.append('!').append(k.picture).append(k.width > 0 ? " " + k.width + "x" + k.height : "").append(k.text.isEmpty() ? "" : " " + k.text);
                    break;
                case TABLE:
                    b.append("table ").append(k.table.columns).append(k.table.heads > 0 ? " heads " + k.table.heads : "");
                    for (Doc.Cell[] row : k.table.rows) {
                        b.append("\n");
                        for (Doc.Cell c : row) {
                            b.append("| ").append(c.column).append(c.wide > 1 ? "w" + c.wide : "").append(c.high > 1 ? "h" + c.high : "").append(": ").append(of(d, c.blocks).trim().replace("\n", " / ")).append(' ');
                        }
                    }
                    break;
                default:
                    b.append(text(d, k));
            }
            b.append('\n');
        }
        return b.toString();
    }

    private static String text(Doc d, Doc.Block k) {
        StringBuilder b = new StringBuilder();
        int at = 0;
        for (int i = 0; i < k.spans.length; i += 5) {
            int from = k.spans[i], to = k.spans[i + 1], look = k.spans[i + 2];
            b.append(k.text, at, from).append('{');
            String marks = "biuscUDsBM";
            for (int m = 0; m < marks.length(); m++) if ((look & 1 << m) != 0) b.append(marks.charAt(m));
            if (k.spans[i + 3] != 0) b.append(Integer.toHexString(k.spans[i + 3]).substring(2));
            if ((look & Doc.PICTURE) != 0) b.append('!');
            if (k.spans[i + 4] >= 0) b.append('(').append(d.links.get(k.spans[i + 4])).append(')');
            b.append(':').append((look & Doc.PICTURE) != 0 ? "" : k.text.substring(from, to)).append('}');
            at = to;
        }
        return b.append(k.text.substring(at)).toString().replace("\n", "\\n");
    }
}
