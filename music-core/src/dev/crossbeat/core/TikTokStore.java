package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The user's liked and favorite TikTok videos and favorite sounds, in one folder of the app's private storage.
 * Each video is in it once. Nothing else from an export gets here.
 *
 * <p>Make one for the whole app. Every method is safe to call from any thread. They read and write files, so call
 * them off the main thread.
 *
 * <p>The file has one JSON object a line. An edit adds a line with the whole item, and the last line of an item
 * counts, so an edit is quick even with a hundred thousand items.
 */
public final class TikTokStore {
    private static final Pattern HASHTAG = Pattern.compile("[#\uff03]([\\p{L}\\p{M}\\p{N}_]+)");
    static final int SPARE_LINES = 1000;
    private static final Comparator<TikTokItem> LATEST_FIRST =
            Comparator.comparingLong(TikTokItem::lastDate).thenComparing(i -> i.key).reversed();

    private final File file;
    private Map<String, TikTokItem> items = new HashMap<>();
    /** Keys of items the user removed. An import leaves them out. */
    private Set<String> removed = new HashSet<>();
    private List<TikTokItem> sorted;
    private boolean loaded;
    private int lines;

    /** @param dir a folder of the app's own, such as {@code new File(context.getFilesDir(), "tiktok")} */
    public TikTokStore(File dir) {
        file = new File(dir, "items.jsonl");
    }

    public int size() {
        return sorted().size();
    }

    /** The item with this key, or null. */
    public synchronized TikTokItem get(String key) {
        sorted();
        return items.get(key);
    }

    /**
     * The items the filter keeps, latest like first.
     *
     * @param filter such as {@code i -> !i.isIdentified()}, or null for all
     */
    public List<TikTokItem> items(Predicate<TikTokItem> filter, int offset, int limit) {
        List<TikTokItem> out = new ArrayList<>();
        int before = 0;
        for (TikTokItem i : sorted()) {
            if (out.size() >= limit) break;
            if ((filter == null || filter.test(i)) && before++ >= offset) out.add(i);
        }
        return out;
    }

    /** How many items the filter keeps. */
    public int count(Predicate<TikTokItem> filter) {
        int n = 0;
        for (TikTokItem i : sorted()) if (filter == null || filter.test(i)) n++;
        return n;
    }

    /**
     * Adds the TikTok link in text from Android's share menu, with the rest of the text as its caption. A video
     * that is already here keeps its song.
     *
     * @param subject the share's subject, or null
     * @return the new or updated item
     * @throws MusicException {@link MusicException#NO_LINK} when there's no link to a video or sound in it
     */
    public TikTokItem addShared(String text, String subject) throws MusicException {
        return addShared(text, subject, System.currentTimeMillis());
    }

    synchronized TikTokItem addShared(String text, String subject, long now) throws MusicException {
        TikTokLink link = TikTokLink.find(text);
        if (link == null) link = TikTokLink.find(subject);
        if (link == null) throw new MusicException(MusicException.NO_LINK, "There's no link to a TikTok video or sound in this.");
        try {
            load();
            TikTokItem i = items.get(link.key());
            if (i == null) i = new TikTokItem(link);
            else if (i.link.author == null && link.author != null) i = i.withLink(link);
            i = i.withDates(i.likedAt, i.favoritedAt, now);
            String caption = caption(text, subject);
            if (i.caption.isEmpty() && !caption.isEmpty()) i = i.withText(caption, i.hashtags.isEmpty() ? hashtags(caption) : i.hashtags, i.isAi);
            return save(i);
        } catch (IOException e) {
            throw storage(e);
        }
    }

    /**
     * Saves the song the user typed in. No import or extension overwrites it.
     *
     * @param title empty to forget the song, so an extension may name it again
     */
    public synchronized TikTokItem setSong(String key, String title, String artist) throws MusicException {
        String t = title == null ? "" : Json.line(title, Track.MAX_TEXT), a = artist == null ? "" : Json.line(artist, Track.MAX_TEXT);
        TikTokItem i = item(key);
        return edit(t.isEmpty() ? i.withSong("", "", null) : i.withSong(t, a, TikTokItem.BY_USER));
    }

    /** Saves the category the user chose, or goes back to the caption and hashtags with null. */
    public synchronized TikTokItem setCategory(String key, Category category) throws MusicException {
        return edit(item(key).withCategory(category));
    }

    /** Saves what an extension found. A song the user typed in stays. */
    public synchronized TikTokItem setIdentification(String key, Identification found) throws MusicException {
        TikTokItem i = item(key);
        if (!found.title.isEmpty() && !TikTokItem.BY_USER.equals(i.identifiedBy))
            i = i.withSong(found.title, found.artist, TikTokItem.BY_EXTENSION);
        List<String> tags = found.hashtags.isEmpty() ? hashtags(found.caption) : found.hashtags;
        return edit(i.withText(found.caption.isEmpty() ? i.caption : found.caption, tags.isEmpty() ? i.hashtags : tags,
                found.isAi == null ? i.isAi : found.isAi));
    }

    /** Removes an item. A later import doesn't bring it back; sharing its link does. */
    public synchronized void remove(String key) throws MusicException {
        try {
            load();
            if (!items.containsKey(key)) return;
            append(Json.put(new JSONObject(), "removed", key));
            items.remove(key);
            removed.add(key);
            changed();
        } catch (IOException e) {
            throw storage(e);
        }
    }

    /** Deletes everything in the store, and what it remembers about removed items. */
    public synchronized void clear() throws MusicException {
        try {
            Disk.delete(file);
        } catch (IOException e) {
            throw storage(e);
        }
        items = new HashMap<>();
        removed = new HashSet<>();
        sorted = null;
        lines = 0;
        loaded = true;
    }

    /**
     * Adds an import: new items, and later dates for known ones. All of it, or nothing when this throws.
     *
     * @return how many were new, known, and left out because the user removed them
     */
    synchronized int[] merge(Collection<TikTokImport.Found> found, int max) throws MusicException {
        try {
            load();
            Map<String, TikTokItem> next = new HashMap<>(items);
            int added = 0, known = 0, left = 0;
            for (TikTokImport.Found f : found) {
                String key = f.link.key();
                if (removed.contains(key)) {
                    left++;
                    continue;
                }
                TikTokItem i = next.get(key);
                if (i == null) added++;
                else known++;
                if (i == null) i = new TikTokItem(f.link);
                next.put(key, i.withDates(Math.max(i.likedAt, f.likedAt), Math.max(i.favoritedAt, f.favoritedAt), i.sharedAt));
            }
            if (next.size() > max) throw new MusicException(MusicException.TOO_LARGE, "That's more videos than the app can keep. Nothing was imported.");
            rewrite(next, removed);
            items = next;
            sorted = null;
            return new int[]{added, known, left};
        } catch (IOException e) {
            throw storage(e);
        }
    }

    private TikTokItem item(String key) throws MusicException {
        try {
            load();
        } catch (IOException e) {
            throw storage(e);
        }
        TikTokItem i = items.get(key);
        if (i == null) throw new MusicException(MusicException.INVALID, "This video isn't in the list any more.");
        return i;
    }

    private TikTokItem edit(TikTokItem i) throws MusicException {
        try {
            return save(i);
        } catch (IOException e) {
            throw storage(e);
        }
    }

    private TikTokItem save(TikTokItem i) throws IOException {
        append(line(i));
        items.put(i.key, i);
        removed.remove(i.key);
        changed();
        return i;
    }

    private void append(JSONObject line) throws IOException {
        // The first line break ends a line that a crash cut short.
        Disk.append(file, ("\n" + line + "\n").getBytes(StandardCharsets.UTF_8));
        lines++;
    }

    /** After an edit. Once most lines are outdated, the file is written anew. */
    private void changed() {
        sorted = null;
        if (lines <= 2 * (items.size() + removed.size()) + SPARE_LINES) return;
        try {
            rewrite(items, removed);
        } catch (IOException e) {
            // The edit is saved. The next one tries again.
        }
    }

    private void rewrite(Map<String, TikTokItem> items, Set<String> removed) throws IOException {
        Disk.write(file, out -> {
            for (TikTokItem i : items.values()) out.write((line(i) + "\n").getBytes(StandardCharsets.UTF_8));
            for (String key : removed) out.write((Json.put(new JSONObject(), "removed", key) + "\n").getBytes(StandardCharsets.UTF_8));
        });
        lines = items.size() + removed.size();
    }

    private synchronized List<TikTokItem> sorted() {
        try {
            load();
        } catch (IOException e) {
            // Nothing to show now. Edits fail until it can be read, so nothing overwrites it.
            return Collections.emptyList();
        }
        if (sorted == null) {
            List<TikTokItem> all = new ArrayList<>(items.values());
            all.sort(LATEST_FIRST);
            sorted = all;
        }
        return sorted;
    }

    private void load() throws IOException {
        if (loaded) return;
        items = new HashMap<>();
        removed = new HashSet<>();
        lines = 0;
        if (file.exists()) {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8), 1 << 16)) {
                for (String line; (line = in.readLine()) != null; ) if (!line.isEmpty()) read(line);
            }
        }
        sorted = null;
        loaded = true;
    }

    private void read(String line) {
        lines++;
        JSONObject o;
        try {
            o = new JSONObject(line);
        } catch (JSONException e) {
            return; // cut short by a crash
        }
        String gone = Json.textOrNull(o, "removed", 200);
        if (gone != null) {
            items.remove(gone);
            removed.add(gone);
            return;
        }
        TikTokLink link = TikTokLink.stored(Json.text(o, "key", 200), Json.textOrNull(o, "author", 64), Json.textOrNull(o, "url", 2048));
        if (link == null) return;
        TikTokItem i = new TikTokItem(link)
                .withDates(date(o, "liked"), date(o, "favorited"), date(o, "shared"))
                .withText(Json.text(o, "caption", Identification.MAX_CAPTION),
                        Json.texts(o.optJSONArray("hashtags"), Identification.MAX_HASHTAGS, Identification.MAX_HASHTAG), Json.flag(o, "isAi"))
                .withCategory(Category.of(Json.text(o, "category", 20)));
        String title = Json.text(o, "title", Track.MAX_TEXT);
        if (!title.isEmpty()) i = i.withSong(title, Json.text(o, "artist", Track.MAX_TEXT),
                TikTokItem.BY_EXTENSION.equals(o.opt("by")) ? TikTokItem.BY_EXTENSION : TikTokItem.BY_USER);
        items.put(i.key, i);
        removed.remove(i.key);
    }

    private static long date(JSONObject o, String key) {
        return Json.number(o, key, 0, Long.MAX_VALUE, 0);
    }

    private static JSONObject line(TikTokItem i) {
        JSONObject o = new JSONObject();
        Json.put(o, "key", i.key);
        if (i.link.author != null) Json.put(o, "author", i.link.author);
        if (i.link.kind != TikTokLink.Kind.VIDEO) Json.put(o, "url", i.link.url());
        if (i.likedAt != 0) Json.put(o, "liked", i.likedAt);
        if (i.favoritedAt != 0) Json.put(o, "favorited", i.favoritedAt);
        if (i.sharedAt != 0) Json.put(o, "shared", i.sharedAt);
        if (i.isIdentified()) {
            Json.put(o, "title", i.title);
            Json.put(o, "artist", i.artist);
            Json.put(o, "by", i.identifiedBy);
        }
        if (!i.caption.isEmpty()) Json.put(o, "caption", i.caption);
        if (!i.hashtags.isEmpty()) Json.put(o, "hashtags", new JSONArray(i.hashtags));
        if (i.isAi != null) Json.put(o, "isAi", i.isAi);
        if (i.chosenCategory != null) Json.put(o, "category", i.chosenCategory.json());
        return o;
    }

    /** What a share says besides the link. */
    private static String caption(String text, String subject) {
        String rest = Json.line(TikTokLink.without(text == null ? "" : text), Identification.MAX_CAPTION);
        String about = Json.line(TikTokLink.without(subject == null ? "" : subject), Identification.MAX_CAPTION);
        return about.isEmpty() || rest.contains(about) ? rest : Json.line(about + " " + rest, Identification.MAX_CAPTION);
    }

    static List<String> hashtags(String caption) {
        List<String> tags = new ArrayList<>();
        Matcher m = HASHTAG.matcher(caption);
        while (m.find() && tags.size() < Identification.MAX_HASHTAGS) {
            String tag = Json.line(m.group(1), Identification.MAX_HASHTAG);
            if (!tags.contains(tag)) tags.add(tag);
        }
        return tags;
    }

    private static MusicException storage(IOException e) {
        return new MusicException(MusicException.STORAGE, "The list couldn't be saved. The device may be out of space.", e);
    }
}
