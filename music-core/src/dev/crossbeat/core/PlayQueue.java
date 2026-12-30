package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * What plays now and what comes next, for tracks from any source. It follows Crosswave's music player: starting
 * with shuffle puts the chosen track first, repeat goes through off, all, and one, and pressing next at the end
 * starts over while playback on its own stops there.
 *
 * <p>Every method is safe to call from any thread. The queue only keeps the order: playing is up to the app.
 */
public final class PlayQueue {
    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    /** Google allows keeping data from its API for 30 days. */
    private static final long YOUTUBE_DATA_MS = 30L * 24 * 60 * 60 * 1000;

    /** One place in the queue. The same track can be queued twice. */
    private static final class Entry {
        Track track;

        Entry(Track track) {
            this.track = track;
        }
    }

    private final Random random;
    /** The order the tracks came in, to go back to when shuffle is turned off. */
    private final ArrayList<Entry> given = new ArrayList<>();
    /** The same entries in the order they play. */
    private final ArrayList<Entry> order = new ArrayList<>();
    private int index = -1;
    private boolean shuffle;
    private int repeat = REPEAT_ALL;
    private int revision;

    public PlayQueue() {
        this(new Random());
    }

    /** With a seeded random the shuffled order is always the same. */
    public PlayQueue(Random random) {
        this.random = random;
    }

    /**
     * Replaces the queue and starts at the track with this index, or the nearest one there is. With shuffle that
     * track comes first and the others follow in random order.
     *
     * @return the track to play, or null when the list is empty
     */
    public synchronized Track set(List<Track> tracks, int start, boolean shuffle) {
        given.clear();
        for (Track t : tracks) if (t != null) given.add(new Entry(t));
        order.clear();
        order.addAll(given);
        this.shuffle = shuffle;
        index = order.isEmpty() ? -1 : Math.max(0, Math.min(start, order.size() - 1));
        if (shuffle) currentFirstRestShuffled();
        revision++;
        return current();
    }

    /** The track that plays now, or null when the queue is empty. */
    public synchronized Track current() {
        return index < 0 ? null : order.get(index).track;
    }

    /** The current track's place in the play order from 0, or -1 when the queue is empty. */
    public synchronized int index() {
        return index;
    }

    public synchronized int size() {
        return order.size();
    }

    public synchronized boolean isEmpty() {
        return order.isEmpty();
    }

    /**
     * Moves on to the next track.
     *
     * @param user true when the user pressed next, false when a track ended or failed. Repeat one plays the same
     *             track again only on its own, and at the end of the queue the user always gets to the first track.
     * @return the track to play, or null when playback ends here. The last track stays the current one then.
     */
    public synchronized Track next(boolean user) {
        int next = nextIndex(user);
        if (next < 0) return null;
        if (next != index) {
            index = next;
            revision++;
        }
        return current();
    }

    /** What {@link #next} would return, without moving on. */
    public synchronized Track peekNext(boolean user) {
        int next = nextIndex(user);
        return next < 0 ? null : order.get(next).track;
    }

    private int nextIndex(boolean user) {
        if (order.isEmpty()) return -1;
        if (repeat == REPEAT_ONE && !user) return index;
        if (index + 1 < order.size()) return index + 1;
        return repeat == REPEAT_ALL || user ? 0 : -1;
    }

    /** Goes back one track, from the first one to the last. Returns the track to play, or null when empty. */
    public synchronized Track previous() {
        if (order.isEmpty()) return null;
        return jump((index - 1 + order.size()) % order.size());
    }

    /** Makes the track at this place in the play order the current one. Returns it, or null when there is none. */
    public synchronized Track jump(int position) {
        if (position < 0 || position >= order.size()) return null;
        if (position != index) {
            index = position;
            revision++;
        }
        return current();
    }

    /** Adds tracks at the end. The first one becomes the current track if the queue was empty. */
    public synchronized void add(List<Track> tracks) {
        for (Track t : tracks) {
            if (t == null) continue;
            Entry e = new Entry(t);
            given.add(e);
            order.add(e);
        }
        if (index < 0 && !order.isEmpty()) index = 0;
        revision++;
    }

    /** Puts tracks right after the current one, in their order. */
    public synchronized void addNext(List<Track> tracks) {
        if (order.isEmpty()) {
            add(tracks);
            return;
        }
        int at = index + 1, givenAt = given.indexOf(order.get(index)) + 1;
        for (Track t : tracks) {
            if (t == null) continue;
            Entry e = new Entry(t);
            order.add(at++, e);
            given.add(givenAt++, e);
        }
        revision++;
    }

    /**
     * Takes out the track at this place in the play order. When it was the current one, the track after it becomes
     * current (or the new last one), and the app decides whether to play that.
     *
     * @return the removed track, or null when there is none
     */
    public synchronized Track remove(int position) {
        if (position < 0 || position >= order.size()) return null;
        Entry e = order.remove(position);
        given.remove(e);
        if (position < index || index >= order.size()) index--;
        revision++;
        return e.track;
    }

    /** Moves a track to another place in the play order. The current track stays the current one. */
    public synchronized boolean move(int from, int to) {
        if (from < 0 || from >= order.size() || to < 0 || to >= order.size()) return false;
        if (from == to) return true;
        Entry playing = order.get(index);
        order.add(to, order.remove(from));
        index = order.indexOf(playing);
        if (!shuffle) {
            given.clear();
            given.addAll(order);
        }
        revision++;
        return true;
    }

    /**
     * Puts a track wherever the queue has the old one, such as the same song with the video that was found for it.
     * It goes by {@link Track#key}, so it doesn't matter if the queue has moved on in the meantime.
     *
     * @return whether the old track was in the queue
     */
    public synchronized boolean replace(Track old, Track track) {
        String key = old.key();
        boolean found = false;
        for (Entry e : order) {
            if (!e.track.key().equals(key)) continue;
            e.track = track;
            found = true;
        }
        if (found) revision++;
        return found;
    }

    /** Empties the queue. Shuffle and repeat stay. */
    public synchronized void clear() {
        given.clear();
        order.clear();
        index = -1;
        revision++;
    }

    public synchronized boolean shuffle() {
        return shuffle;
    }

    /**
     * Turns shuffle on or off around the current track. On: it comes first and all others follow in random order.
     * Off: the tracks go back to the order they came in.
     */
    public synchronized void setShuffle(boolean on) {
        if (on == shuffle) return;
        shuffle = on;
        revision++;
        if (order.isEmpty()) return;
        if (on) {
            currentFirstRestShuffled();
        } else {
            Entry playing = order.get(index);
            order.clear();
            order.addAll(given);
            index = order.indexOf(playing);
        }
    }

    /** Only marks shuffle as on or off and leaves the order alone, as Crosswave's shuffle button does. */
    public synchronized void markShuffle(boolean on) {
        if (on == shuffle) return;
        shuffle = on;
        revision++;
    }

    private void currentFirstRestShuffled() {
        if (order.isEmpty()) return;
        Entry first = order.remove(index);
        Collections.shuffle(order, random);
        order.add(0, first);
        index = 0;
    }

    /** {@link #REPEAT_ALL} at first. */
    public synchronized int repeat() {
        return repeat;
    }

    public synchronized void setRepeat(int mode) {
        if (mode < REPEAT_OFF || mode > REPEAT_ONE) throw new IllegalArgumentException("repeat");
        repeat = mode;
        revision++;
    }

    /** Off, all, one, and off again. Returns the new mode. */
    public synchronized int cycleRepeat() {
        setRepeat((repeat + 1) % 3);
        return repeat;
    }

    /** All tracks in the order they play. */
    public synchronized List<Track> tracks() {
        List<Track> out = new ArrayList<>(order.size());
        for (Entry e : order) out.add(e.track);
        return out;
    }

    /** The tracks after the current one, at most max. */
    public synchronized List<Track> upNext(int max) {
        List<Track> out = new ArrayList<>();
        for (int i = index + 1; i < order.size() && out.size() < max; i++) out.add(order.get(i).track);
        return out;
    }

    /** Goes up with every change, so a screen that asks again and again can skip an unchanged queue. */
    public synchronized int revision() {
        return revision;
    }

    /** The whole queue, to save and bring back with {@link #restore}. */
    public synchronized JSONObject toJson() {
        return toJson(System.currentTimeMillis());
    }

    synchronized JSONObject toJson(long now) {
        JSONObject o = new JSONObject();
        JSONArray tracks = new JSONArray();
        for (Entry e : given) tracks.put(e.track.toJson());
        Json.put(o, "savedAt", now);
        Json.put(o, "tracks", tracks);
        if (!order.equals(given)) {
            Map<Entry, Integer> place = new IdentityHashMap<>();
            for (int i = 0; i < given.size(); i++) place.put(given.get(i), i);
            JSONArray places = new JSONArray();
            for (Entry e : order) places.put(place.get(e).intValue());
            Json.put(o, "order", places);
        }
        Json.put(o, "index", index);
        Json.put(o, "shuffle", shuffle);
        Json.put(o, "repeat", repeat);
        return o;
    }

    /**
     * Replaces this queue with a saved one. Whatever can't be read is left out. YouTube videos saved more than
     * 30 days ago are left out too, because Google allows no longer.
     */
    public void restore(JSONObject saved) {
        restore(saved, System.currentTimeMillis());
    }

    synchronized void restore(JSONObject saved, long now) {
        given.clear();
        order.clear();
        index = -1;
        revision++;
        if (saved == null) return;
        boolean old = Math.abs(now - Json.number(saved, "savedAt", 0, Long.MAX_VALUE, 0)) > YOUTUBE_DATA_MS;
        JSONArray tracks = saved.optJSONArray("tracks");
        int n = tracks == null ? 0 : tracks.length();
        Entry[] entries = new Entry[n];
        for (int i = 0; i < n; i++) {
            Track t = Track.fromJson(tracks.optJSONObject(i));
            if (t == null || old && t.youtubeVideoId != null) continue;
            entries[i] = new Entry(t);
            given.add(entries[i]);
        }
        JSONArray places = saved.optJSONArray("order");
        int saveIndex = (int) Json.number(saved, "index", -1, Integer.MAX_VALUE, -1);
        boolean[] used = new boolean[n];
        for (int i = 0; i < (places == null ? n : Math.min(places.length(), n)); i++) {
            int place = places == null ? i : places.optInt(i, -1);
            if (place < 0 || place >= n || used[place]) continue;
            used[place] = true;
            if (i == saveIndex) index = order.size();
            if (entries[place] != null) order.add(entries[place]);
        }
        for (int i = 0; i < n; i++) if (!used[i] && entries[i] != null) order.add(entries[i]);
        index = order.isEmpty() ? -1 : Math.max(0, Math.min(index, order.size() - 1));
        shuffle = Boolean.TRUE.equals(Json.flag(saved, "shuffle"));
        repeat = (int) Json.number(saved, "repeat", REPEAT_OFF, REPEAT_ONE, REPEAT_ALL);
    }
}
