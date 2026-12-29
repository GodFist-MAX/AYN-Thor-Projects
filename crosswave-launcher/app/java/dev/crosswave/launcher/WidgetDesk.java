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

    boolean listening;
    int nextWidgetId = 1;
    int nextTileId = -1;
    final List<Slot> slots = new ArrayList<>();

    void startListening() {
        listening = true;
    }

    void stopListening() {
        listening = false;
    }

    /** An id for a widget the host has not allocated yet. The real host uses its own ids. */
    int allocate() {
        return nextWidgetId++;
    }

    Slot bind(int appWidgetId, String provider, int spanX, int spanY) {
        Slot s = new Slot();
        s.kind = "widget";
        s.appWidgetId = appWidgetId;
        s.provider = provider == null ? "" : provider;
        s.spanX = clampSpan(spanX);
        s.spanY = clampSpan(spanY);
        int[] cell = free(s.spanX, s.spanY);
        s.cellX = cell[0];
        s.cellY = cell[1];
        slots.add(s);
        if (appWidgetId >= nextWidgetId) nextWidgetId = appWidgetId + 1;
        return s;
    }

    Slot pin(String pkg, String shortcut, String label) {
        Slot s = new Slot();
        s.kind = "tile";
        s.appWidgetId = nextTileId--;
        s.pkg = pkg == null ? "" : pkg;
        s.shortcut = shortcut == null ? "" : shortcut;
        s.label = label == null || label.isEmpty() ? s.pkg : label;
        int[] cell = free(1, 1);
        s.cellX = cell[0];
        s.cellY = cell[1];
        slots.add(s);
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
        Slot s = find(id);
        if (s == null) return false;
        if (!inside(cellX, cellY, s.spanX, s.spanY) || overlaps(cellX, cellY, s.spanX, s.spanY, s)) return false;
        s.cellX = cellX;
        s.cellY = cellY;
        return true;
    }

    boolean resize(int id, int spanX, int spanY) {
        Slot s = find(id);
        if (s == null) return false;
        int w = clampSpan(spanX), h = clampSpan(spanY);
        if (!inside(s.cellX, s.cellY, w, h) || overlaps(s.cellX, s.cellY, w, h, s)) return false;
        s.spanX = w;
        s.spanY = h;
        return true;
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

    private int[] free(int w, int h) {
        for (int y = 0; y <= ROWS - h; y++) {
            for (int x = 0; x <= COLS - w; x++) {
                if (!overlaps(x, y, w, h, null)) return new int[]{x, y};
            }
        }
        return new int[]{0, 0};
    }

    private boolean inside(int x, int y, int w, int h) {
        return x >= 0 && y >= 0 && w >= 1 && h >= 1 && x + w <= COLS && y + h <= ROWS;
    }

    private boolean overlaps(int x, int y, int w, int h, Slot ignore) {
        for (Slot o : slots) {
            if (o == ignore) continue;
            if (x < o.cellX + o.spanX && x + w > o.cellX && y < o.cellY + o.spanY && y + h > o.cellY) return true;
        }
        return false;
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
