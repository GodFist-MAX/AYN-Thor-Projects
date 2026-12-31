package dev.crosswave.launcher;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The widget panel's memory: which widgets and pinned tiles sit where, and whether the host is
 * listening. Android's AppWidgetHost is wrapped around this so the same add, remove and save
 * steps can run without a device.
 */
final class WidgetDesk {
    static final int COLS = 4;
    static final int ROWS = 6;

    static final class Slot {
        String kind = "widget";
        int appWidgetId;
        String provider = "";
        String pkg = "";
        String shortcut = "";
        String label = "";
        int cellX;
        int cellY;
        int spanX = 1;
        int spanY = 1;
    }

    /** The desk that started listening last. Two menus can be open, each with a desk of its own, but they share one host. */
    private static WidgetDesk last;

    /** The grid the screen has room for. Buttons in large type need wider cells, and so fewer columns. */
    int cols = COLS;
    int rows = ROWS;
    boolean listening;
    int nextWidgetId = 1;
    int nextTileId = -1;
    final List<Slot> slots = new ArrayList<>();

    /** The columns, at most {@link #COLS}, that each stay at least {@code need} wide. */
    static int columns(int width, int need) {
        return Math.max(1, Math.min(COLS, width / Math.max(1, need)));
    }

    void fit(int cols, int rows) {
        this.cols = Math.max(1, Math.min(COLS, cols));
        this.rows = Math.max(1, Math.min(ROWS, rows));
    }

    /**
     * Where each slot is drawn on a grid of this size, as {x, y, columns, rows} in the order of {@link #slots}. A slot
     * stays in its saved cell when the grid has that cell and it is free, and takes the first gap otherwise; null means
     * there is no gap left. What is saved doesn't change, so everything goes home when the grid is back to full size.
     */
    int[][] arrange(int cols, int rows) {
        int[][] at = new int[slots.size()][];
        for (int i = 0; i < at.length; i++) {
            Slot s = slots.get(i);
            int w = Math.min(s.spanX, cols), h = Math.min(s.spanY, rows);
            if (clear(at, s.cellX, s.cellY, w, h, cols, rows)) at[i] = new int[]{s.cellX, s.cellY, w, h};
        }
        for (int i = 0; i < at.length; i++) {
            Slot s = slots.get(i);
            if (at[i] == null) at[i] = gap(at, Math.min(s.spanX, cols), Math.min(s.spanY, rows), cols, rows);
        }
        return at;
    }

    void startListening() {
        listening = true;
        last = this;
    }

    /** Whether the host stops too. It goes on for a desk that started listening after this one. */
    boolean stopListening() {
        listening = false;
        if (last != this) return false;
        last = null;
        return true;
    }

    /** An id for a widget the host has not allocated yet. The real host uses its own ids. */
    int allocate() {
        return nextWidgetId++;
    }

    /** Whether one more slot fits. */
    boolean room() {
        return gap(arrange(cols, rows), 1, 1, cols, rows) != null;
    }

    /** Adds a widget, in a smaller cell when its usual size no longer fits. Null when the grid is full. */
    Slot bind(int appWidgetId, String provider, int spanX, int spanY) {
        Slot s = new Slot();
        s.kind = "widget";
        s.appWidgetId = appWidgetId;
        s.provider = provider == null ? "" : provider;
        if (!add(s, clampSpan(spanX), clampSpan(spanY)) && !add(s, clampSpan(spanX), 1) && !add(s, 1, 1)) return null;
        if (appWidgetId >= nextWidgetId) nextWidgetId = appWidgetId + 1;
        return s;
    }

    /** Adds a tile. Null when the grid is full. */
    Slot pin(String pkg, String shortcut, String label) {
        Slot s = new Slot();
        s.kind = "tile";
        s.appWidgetId = nextTileId;
        s.pkg = pkg == null ? "" : pkg;
        s.shortcut = shortcut == null ? "" : shortcut;
        s.label = label == null || label.isEmpty() ? s.pkg : label;
        if (!add(s, 1, 1)) return null;
        nextTileId--;
        return s;
    }

    Slot find(int id) {
        for (Slot s : slots) if (s.appWidgetId == id) return s;
        return null;
    }

    boolean remove(int id) {
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).appWidgetId == id) {
                slots.remove(i);
                return true;
            }
        }
        return false;
    }

    boolean move(int id, int cellX, int cellY) {
        int i = slots.indexOf(find(id));
        if (i < 0) return false;
        int[][] at = arrange(cols, rows);
        int[] was = at[i];
        return was != null && put(at, i, cellX, cellY, was[2], was[3]);
    }

    boolean resize(int id, int spanX, int spanY) {
        int i = slots.indexOf(find(id));
        if (i < 0) return false;
        int[][] at = arrange(cols, rows);
        int[] was = at[i];
        return was != null && put(at, i, was[0], was[1], clampSpan(spanX), clampSpan(spanY));
    }

    /** One slot a line, fields URL-encoded so labels can hold spaces. */
    String persist() {
        StringBuilder sb = new StringBuilder();
        for (Slot s : slots) {
            sb.append(s.kind).append('\t').append(s.appWidgetId).append('\t')
                    .append(enc(s.provider)).append('\t').append(enc(s.pkg)).append('\t')
                    .append(enc(s.shortcut)).append('\t').append(enc(s.label)).append('\t')
                    .append(s.cellX).append('\t').append(s.cellY).append('\t')
                    .append(s.spanX).append('\t').append(s.spanY).append('\n');
        }
        return sb.toString();
    }

    void restore(String raw) {
        slots.clear();
        nextWidgetId = 1;
        nextTileId = -1;
        if (raw == null || raw.isEmpty()) return;
        for (String line : raw.split("\n")) {
            if (line.isEmpty()) continue;
            String[] p = line.split("\t", -1);
            if (p.length < 10) continue;
            Slot s = new Slot();
            s.kind = "tile".equals(p[0]) ? "tile" : "widget";
            s.appWidgetId = parse(p[1], s.kind.equals("tile") ? nextTileId : nextWidgetId);
            s.provider = dec(p[2]);
            s.pkg = dec(p[3]);
            s.shortcut = dec(p[4]);
            s.label = dec(p[5]);
            s.cellX = parse(p[6], 0);
            s.cellY = parse(p[7], 0);
            s.spanX = clampSpan(parse(p[8], 1));
            s.spanY = clampSpan(parse(p[9], 1));
            slots.add(s);
            if (s.appWidgetId >= nextWidgetId) nextWidgetId = s.appWidgetId + 1;
            if (s.appWidgetId < nextTileId) nextTileId = s.appWidgetId - 1;
            else if (s.appWidgetId < 0 && s.appWidgetId == nextTileId) nextTileId = s.appWidgetId - 1;
        }
    }

    private boolean add(Slot s, int w, int h) {
        int[][] at = arrange(cols, rows);
        int[] cell = gap(at, w, h, cols, rows);
        if (cell == null) return false;
        keep(at);
        set(s, cell);
        slots.add(s);
        return true;
    }

    /** Puts one slot in a new place among the others as they are drawn, and saves that. False when the place is taken. */
    private boolean put(int[][] at, int i, int x, int y, int w, int h) {
        at[i] = null;
        if (!clear(at, x, y, w, h, cols, rows)) return false;
        at[i] = new int[]{x, y, w, h};
        keep(at);
        return true;
    }

    /** An edit starts from what is on screen, so the cells the slots are drawn in become the saved ones. */
    private void keep(int[][] at) {
        for (int i = 0; i < at.length; i++) if (at[i] != null) set(slots.get(i), at[i]);
    }

    private static void set(Slot s, int[] cell) {
        s.cellX = cell[0];
        s.cellY = cell[1];
        s.spanX = cell[2];
        s.spanY = cell[3];
    }

    private static int[] gap(int[][] at, int w, int h, int cols, int rows) {
        for (int y = 0; y <= rows - h; y++) {
            for (int x = 0; x <= cols - w; x++) {
                if (clear(at, x, y, w, h, cols, rows)) return new int[]{x, y, w, h};
            }
        }
        return null;
    }

    private static boolean clear(int[][] at, int x, int y, int w, int h, int cols, int rows) {
        if (x < 0 || y < 0 || x + w > cols || y + h > rows) return false;
        for (int[] o : at) {
            if (o != null && x < o[0] + o[2] && x + w > o[0] && y < o[1] + o[3] && y + h > o[1]) return false;
        }
        return true;
    }

    private static int clampSpan(int n) {
        return Math.max(1, Math.min(COLS, n));
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    private static String dec(String s) {
        return URLDecoder.decode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
