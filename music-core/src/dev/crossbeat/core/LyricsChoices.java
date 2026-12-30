package dev.crossbeat.core;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** What the user decided about lyrics, in the app's private storage: for each song, and whether to look online at all. */
final class LyricsChoices {
    private static final int MAX_BYTES = 2 << 20;

    /** What the user decided about one song. */
    static final class Choice {
        static final Choice NOTHING = new Choice(null, false, 0, "");

        /** The lyrics that were picked by hand, or null. */
        final LyricsMatch match;
        /** The song has none. */
        final boolean none;
        final long shiftMs;
        /** {@link Lrc#times} of the lyrics that the shift is for. */
        final String times;

        Choice(LyricsMatch match, boolean none, long shiftMs, String times) {
            this.match = match;
            this.none = none;
            this.shiftMs = shiftMs;
            this.times = times;
        }

        Choice withShift(long shiftMs, String times) {
            return new Choice(match, none, shiftMs, times);
        }

        private boolean isNothing() {
            return match == null && !none && shiftMs == 0;
        }
    }

    private final File dir, settings;
    private Boolean online;

    LyricsChoices(File dir) {
        this.dir = dir;
        this.settings = new File(dir, "settings.json");
    }

    synchronized Choice read(String song) {
        JSONObject o = json(file(song));
        if (o == null) return Choice.NOTHING;
        return new Choice(LyricsMatch.fromJson(o.optJSONObject("match")), Boolean.TRUE.equals(Json.flag(o, "none")),
                Json.number(o, "shiftMs", -LyricsFinder.MAX_SHIFT_MS, LyricsFinder.MAX_SHIFT_MS, 0), Json.text(o, "times", 100));
    }

    synchronized void write(String song, Choice c) throws MusicException {
        File f = file(song);
        try {
            if (c.isNothing()) {
                Disk.delete(f);
                return;
            }
            JSONObject o = Json.put(Json.put(new JSONObject(), "none", c.none), "match", c.match == null ? null : c.match.toJson());
            Json.put(Json.put(o, "shiftMs", c.shiftMs), "times", c.times);
            Disk.write(f, o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MusicException(MusicException.STORAGE, "This couldn't be saved. Check the free space on the device.", e);
        }
    }

    synchronized boolean online() {
        if (online == null) {
            JSONObject o = json(settings);
            online = o == null || !Boolean.FALSE.equals(Json.flag(o, "online"));
        }
        return online;
    }

    synchronized void setOnline(boolean on) throws MusicException {
        try {
            Disk.write(settings, Json.put(new JSONObject(), "online", on).toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MusicException(MusicException.STORAGE, "The setting couldn't be saved. Check the free space on the device.", e);
        }
        online = on;
    }

    private static JSONObject json(File f) {
        try {
            byte[] data = Disk.read(f, MAX_BYTES);
            return data == null ? null : Json.parse(new String(data, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    private File file(String song) {
        return new File(dir, Signers.hex(Signers.digest("SHA-256", song.getBytes(StandardCharsets.UTF_8)), "") + ".json");
    }
}
