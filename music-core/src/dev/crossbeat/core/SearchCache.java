package dev.crossbeat.core;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.function.LongSupplier;

/**
 * Keeps the answers to YouTube searches for as long as Google allows, and counts the day's searches. A full
 * disk costs a result or a count, and never the search itself.
 */
final class SearchCache {
    static final int PER_DAY = 100, MAX_FILES = 1000;
    private static final long DAY = 24L * 60 * 60 * 1000, KEEP = 30 * DAY, KEEP_EMPTY = 3 * DAY;
    private static final int MAX_BYTES = 1 << 20;
    /** Google's day starts at midnight Pacific Time. */
    private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");

    private final File dir, countFile;
    private final LongSupplier clock;
    private LocalDate day, pruned;
    private int used;
    private boolean full;

    SearchCache(File dir, LongSupplier clock) {
        this.dir = new File(dir, "searches");
        this.countFile = new File(dir, "count.json");
        this.clock = clock;
    }

    /** What {@link #write} saved for this query, or null when there's nothing or it's too old. */
    synchronized JSONObject read(String query) {
        prune();
        File f = file(query);
        try {
            byte[] data = Disk.read(f, MAX_BYTES);
            JSONObject o = data == null ? null : Json.parse(new String(data, StandardCharsets.UTF_8));
            long age = o == null ? KEEP : clock.getAsLong() - Json.number(o, "at", 0, Long.MAX_VALUE, 0);
            // A negative age means that the clock was wrong, then or now.
            if (o != null && age >= -DAY && age < (Boolean.TRUE.equals(Json.flag(o, "empty")) ? KEEP_EMPTY : KEEP)) return o;
        } catch (IOException e) {
            // As good as none.
        }
        f.delete();
        return null;
    }

    /** @param empty nothing was found, so it's worth another try sooner */
    synchronized void write(String query, JSONObject entry, boolean empty) {
        long at = clock.getAsLong();
        Json.put(entry, "at", at);
        Json.put(entry, "empty", empty);
        File f = file(query);
        try {
            Disk.write(f, entry.toString().getBytes(StandardCharsets.UTF_8));
            f.setLastModified(at);
        } catch (IOException e) {
            // Then the next one asks YouTube again.
        }
    }

    /** Removes old results once a day, and the oldest ones when there are too many. */
    private void prune() {
        LocalDate today = today();
        if (today.equals(pruned)) return;
        pruned = today;
        File[] files = dir.listFiles();
        if (files == null) return;
        // The dates are read once: sorting by something that changes meanwhile would throw.
        long[][] byAge = new long[files.length][];
        for (int i = 0; i < files.length; i++) byAge[i] = new long[]{files[i].lastModified(), i};
        Arrays.sort(byAge, (a, b) -> Long.compare(b[0], a[0]));
        for (int i = 0; i < byAge.length; i++) {
            if (i >= MAX_FILES || clock.getAsLong() - byAge[i][0] >= KEEP) files[(int) byAge[i][1]].delete();
        }
    }

    private File file(String query) {
        String plain = Words.plain(query);
        byte[] name = (plain.isEmpty() ? query : plain).getBytes(StandardCharsets.UTF_8);
        return new File(dir, Signers.hex(Signers.digest("SHA-256", name), "") + ".json");
    }

    synchronized int used() {
        load();
        return used;
    }

    synchronized int left() {
        load();
        return full ? 0 : Math.max(0, PER_DAY - used);
    }

    /** Midnight Pacific Time, when Google starts to count again. */
    long resetAt() {
        return today().plusDays(1).atStartOfDay(PACIFIC).toInstant().toEpochMilli();
    }

    /** @param by 1 before a search, and -1 when it never reached Google */
    synchronized void count(int by) {
        load();
        used = Math.max(0, used + by);
        save();
    }

    /** Google says that there are none left, whatever the count is here. */
    synchronized void usedUp() {
        load();
        full = true;
        save();
    }

    /** Another key belongs to another project, which has a count of its own. */
    synchronized void resetCount() {
        load();
        used = 0;
        full = false;
        save();
    }

    synchronized void clear() throws IOException {
        day = null;
        Disk.delete(countFile);
        Disk.delete(dir);
    }

    private LocalDate today() {
        return Instant.ofEpochMilli(clock.getAsLong()).atZone(PACIFIC).toLocalDate();
    }

    private void load() {
        LocalDate today = today();
        if (today.equals(day)) return;
        day = today;
        used = 0;
        full = false;
        try {
            byte[] data = Disk.read(countFile, 1000);
            JSONObject o = data == null ? null : Json.parse(new String(data, StandardCharsets.UTF_8));
            if (o == null || !today.toString().equals(Json.textOrNull(o, "day", 20))) return;
            used = (int) Json.number(o, "used", 0, PER_DAY, 0);
            full = Boolean.TRUE.equals(Json.flag(o, "full"));
        } catch (IOException e) {
            // Google keeps the real count.
        }
    }

    private void save() {
        JSONObject o = Json.put(Json.put(Json.put(new JSONObject(), "day", day.toString()), "used", used), "full", full);
        try {
            Disk.write(countFile, o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // It's still counted until the app closes.
        }
    }
}
