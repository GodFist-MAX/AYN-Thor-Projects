package dev.crossbeat.core;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.LongSupplier;

/** Keeps a server's answers in files, each for as long as it's good. A full disk costs an answer, and nothing else. */
final class AnswerCache {
    static final long DAY = 24L * 60 * 60 * 1000;
    private static final int MAX_BYTES = 1 << 20;

    private final File dir;
    private final int maxFiles;
    private final long longest;
    private final LongSupplier clock;
    private boolean pruned;
    private long prunedAt;

    /** @param longest what no answer is kept longer than, in milliseconds */
    AnswerCache(File dir, int maxFiles, long longest, LongSupplier clock) {
        this.dir = dir;
        this.maxFiles = maxFiles;
        this.longest = longest;
        this.clock = clock;
    }

    /** What {@link #write} saved under this key, or null when there's nothing or it's too old. */
    synchronized JSONObject read(String key) {
        prune();
        File f = file(key);
        try {
            byte[] data = Disk.read(f, MAX_BYTES);
            JSONObject o = data == null ? null : Json.parse(new String(data, StandardCharsets.UTF_8));
            long age = o == null ? longest : clock.getAsLong() - Json.number(o, "at", 0, Long.MAX_VALUE, 0);
            // A negative age means that the clock was wrong, then or now.
            if (o != null && age >= -DAY && age < Json.number(o, "keep", 0, longest, longest)) return o;
        } catch (IOException e) {
            // As good as none.
        }
        f.delete();
        return null;
    }

    /** @param keep how long it's good for, in milliseconds */
    synchronized void write(String key, JSONObject entry, long keep) {
        long at = clock.getAsLong();
        Json.put(entry, "at", at);
        Json.put(entry, "keep", keep);
        File f = file(key);
        try {
            Disk.write(f, entry.toString().getBytes(StandardCharsets.UTF_8));
            f.setLastModified(at);
        } catch (IOException e) {
            // Then the next one asks again.
        }
    }

    synchronized void clear() throws IOException {
        Disk.delete(dir);
    }

    /** Removes old answers once a day, and the oldest ones when there are too many. */
    private void prune() {
        long now = clock.getAsLong();
        if (pruned && Math.abs(now - prunedAt) < DAY) return;
        pruned = true;
        prunedAt = now;
        File[] files = dir.listFiles();
        if (files == null) return;
        // The dates are read once: sorting by something that changes meanwhile would throw.
        long[][] byAge = new long[files.length][];
        for (int i = 0; i < files.length; i++) byAge[i] = new long[]{files[i].lastModified(), i};
        Arrays.sort(byAge, (a, b) -> Long.compare(b[0], a[0]));
        for (int i = 0; i < byAge.length; i++) {
            if (i >= maxFiles || now - byAge[i][0] >= longest) files[(int) byAge[i][1]].delete();
        }
    }

    private File file(String key) {
        return new File(dir, Signers.hex(Signers.digest("SHA-256", key.getBytes(StandardCharsets.UTF_8)), "") + ".json");
    }
}
