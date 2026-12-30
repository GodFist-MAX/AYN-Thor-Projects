package dev.crossbeat.core;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.LongSupplier;

/**
 * Keeps the answers to YouTube searches for as long as Google allows, and counts the day's searches. A full
 * disk costs a result or a count, and never the search itself.
 */
final class SearchCache {
    static final int PER_DAY = 100, MAX_FILES = 1000;
    private static final long KEEP = 30 * AnswerCache.DAY, KEEP_EMPTY = 3 * AnswerCache.DAY;
    /** Google's day starts at midnight Pacific Time. */
    private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");

    private final AnswerCache answers;
    private final File countFile;
    private final LongSupplier clock;
    private LocalDate day;
    private int used;
    private boolean full;

    SearchCache(File dir, LongSupplier clock) {
        this.answers = new AnswerCache(new File(dir, "searches"), MAX_FILES, KEEP, clock);
        this.countFile = new File(dir, "count.json");
        this.clock = clock;
    }

    /** What {@link #write} saved for this query, or null when there's nothing or it's too old. */
    JSONObject read(String query) {
        return answers.read(key(query));
    }

    /** @param empty nothing was found, so it's worth another try sooner */
    void write(String query, JSONObject entry, boolean empty) {
        answers.write(key(query), entry, empty ? KEEP_EMPTY : KEEP);
    }

    private static String key(String query) {
        String plain = Words.plain(query);
        return plain.isEmpty() ? query : plain;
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
        answers.clear();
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
