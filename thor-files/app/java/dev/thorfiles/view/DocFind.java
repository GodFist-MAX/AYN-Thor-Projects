package dev.thorfiles.view;

import dev.thorfiles.edit.Search;
import dev.thorfiles.fs.Stop;

import java.util.ArrayList;
import java.util.List;

/** Finds words in a document, takes texts out of it, and knows how far into it a place is. */
final class DocFind {
    /** One place where the words are. */
    static final class Hit {
        /** The block, the number of its text as {@link Doc#texts} counts them, and the letters in it. */
        final int row, piece, from, to;
        final Doc.Block block;

        private Hit(int row, int piece, Doc.Block block, int from, int to) {
            this.row = row;
            this.piece = piece;
            this.block = block;
            this.from = from;
            this.to = to;
        }
    }

    /** A rule or a picture counts like so many letters. */
    private static final int EMPTY = 60;

    private DocFind() {
    }

    static List<Hit> all(Doc doc, Search search, int most, Stop stop) {
        List<Hit> all = new ArrayList<>();
        for (int i = 0; i < doc.blocks.size() && all.size() < most && !stop.stopped(); i++) {
            int row = i;
            int[] piece = {0};
            Doc.texts(doc.blocks.get(i), b -> {
                int p = piece[0]++;
                Search.Hits hits = search.in(b.text);
                for (int k = 0; k < hits.count() && all.size() < most; k++) all.add(new Hit(row, p, b, hits.from(k), hits.to(k)));
            });
        }
        return all;
    }

    /** From a letter in one text up to a letter in another one. */
    static String text(Doc doc, int row, int piece, int from, int toRow, int toPiece, int to) {
        StringBuilder out = new StringBuilder();
        boolean[] any = {false};
        for (int i = row; i <= toRow; i++) {
            int at = i;
            Doc.Block top = doc.blocks.get(i);
            int[] p = {0};
            if (top.kind != Doc.Kind.TABLE) {
                if (Doc.isText(top)) {
                    part(out, any, top, top.joint == null ? "\n" : top.joint, i == row ? from : 0, i == toRow ? to : top.text.length());
                }
                continue;
            }
            for (Doc.Cell[] cells : top.table.rows) {
                String between = "\n";
                for (Doc.Cell c : cells) {
                    String[] joint = {between};
                    for (Doc.Block in : c.blocks) {
                        Doc.texts(in, b -> {
                            int n = p[0]++;
                            if (at == row && n < piece || at == toRow && n > toPiece) return;
                            part(out, any, b, joint[0], at == row && n == piece ? from : 0, at == toRow && n == toPiece ? to : b.text.length());
                            joint[0] = " ";
                        });
                    }
                    if (at != row || p[0] > piece) between = "\t";
                }
            }
        }
        return out.toString();
    }

    private static void part(StringBuilder out, boolean[] any, Doc.Block b, String joint, int from, int to) {
        if (any[0]) out.append(joint);
        any[0] = true;
        if (b.marker != null && from == 0) out.append("  ".repeat(b.indent)).append(b.marker).append(' ');
        for (int i = from; i < to; i++) if (b.text.charAt(i) != '\uFFFC') out.append(b.text.charAt(i));
    }

    /** The words around a hit, for a list. Gives the text and where the hit is in it. */
    static String around(Hit h, int[] at) {
        String s = h.block.text;
        int a = Math.max(0, h.from - 40), z = Math.min(s.length(), h.to + 90);
        while (a > 0 && a < h.from && s.charAt(a - 1) != ' ') a++;
        String lead = a > 0 ? "… " : "";
        at[0] = lead.length() + h.from - a;
        at[1] = lead.length() + h.to - a;
        return lead + s.substring(a, z).replace('\n', ' ').replace('\t', ' ').replace('\uFFFC', ' ') + (z < s.length() ? "…" : "");
    }

    /** For each block, how many letters there are before it, and all of them at the end. */
    static long[] weights(Doc doc) {
        long[] w = new long[doc.blocks.size() + 1];
        for (int i = 0; i < doc.blocks.size(); i++) {
            long[] n = {EMPTY};
            Doc.texts(doc.blocks.get(i), b -> n[0] += b.text.length());
            w[i + 1] = w[i] + n[0];
        }
        return w;
    }

    /** How much of the document is above a place, from 0 to 1. */
    static double through(long[] weights, int row, float part) {
        int n = weights.length - 1;
        if (n <= 0 || weights[n] == 0) return 0;
        int r = Math.max(0, Math.min(n - 1, row));
        return (weights[r] + (double) part * (weights[r + 1] - weights[r])) / weights[n];
    }

    /** The block where so much of the document is above; part gets how much of that block is. */
    static int at(long[] weights, double through, float[] part) {
        int n = weights.length - 1;
        if (n <= 0) return 0;
        double want = through * weights[n] + 1e-6;
        int low = 0, high = n - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (weights[mid] <= want) low = mid;
            else high = mid - 1;
        }
        part[0] = (float) Math.max(0, Math.min(1, (want - weights[low]) / Math.max(1, weights[low + 1] - weights[low])));
        return low;
    }
}
