package dev.crossbeat.core;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Reads TikTok's "Download your data" file: the JSON file itself or the ZIP it comes in, in the current and the
 * older layouts. The file is read as a stream, only the like list, favorite videos, and favorite sounds are
 * kept, and everything else is skipped without being stored anywhere.
 */
public final class TikTokImport {
    /** Far more than any export has. Past these it's a mistake or an attack, such as a ZIP that unpacks to nothing but zeros. */
    static final long MAX_BYTES = 2L << 30;
    static final int MAX_ITEMS = 200_000, MAX_FILES = 20_000;

    private static final int MAX_NAME = 80, MAX_VALUE = 2048;
    private static final long PROGRESS_NS = 200_000_000;
    private static final Pattern DATE = Pattern.compile("(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[T ]+(\\d{1,2}):(\\d{2})(?::(\\d{2})(?:\\.\\d+)?)?)?"
            + " *(?:Z|UTC|GMT|([+-]\\d{2}):?(\\d{2}))?");

    private enum Section { LIKED, FAVORITES, SOUNDS }

    /** Hears how far a running import is, a few times a second, on the thread that runs it. */
    public interface Progress {
        /**
         * @param bytes read from the file so far
         * @param found videos and sounds so far
         * @return false to stop. Nothing is stored then.
         */
        boolean onProgress(long bytes, int found);
    }

    /** What one import did. */
    public static final class Result {
        /** Liked videos, favorite videos, and favorite sounds in the file, each counted once. */
        public final int liked, favorites, sounds;
        /** Items that are new in the store. */
        public final int added;
        /** Items that were already there. Their songs stay as they are. */
        public final int known;
        /** Entries whose link isn't one to a video or sound, and removed items that stay removed. */
        public final int skipped;

        Result(int liked, int favorites, int sounds, int added, int known, int skipped) {
            this.liked = liked;
            this.favorites = favorites;
            this.sounds = sounds;
            this.added = added;
            this.known = known;
            this.skipped = skipped;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            Json.put(o, "liked", liked);
            Json.put(o, "favorites", favorites);
            Json.put(o, "sounds", sounds);
            Json.put(o, "added", added);
            Json.put(o, "known", known);
            Json.put(o, "skipped", skipped);
            return o;
        }
    }

    /** One video or sound in the file, and when it was liked and added to favorites. 0 when it wasn't. */
    static final class Found {
        final TikTokLink link;
        long likedAt, favoritedAt;

        Found(TikTokLink link) {
            this.link = link;
        }
    }

    private static final class TooLarge extends IOException {
    }

    private static final class Stopped extends IOException {
    }

    private final Progress progress;
    private final long maxBytes;
    private final int maxItems;
    private final Map<String, Found> found = new LinkedHashMap<>();
    private long bytesRead, bytesUnpacked, lastProgress = System.nanoTime();
    private int badLinks;

    private TikTokImport(Progress progress, long maxBytes, int maxItems) {
        this.progress = progress;
        this.maxBytes = maxBytes;
        this.maxItems = maxItems;
    }

    /**
     * Imports a file into the store: all of it, or nothing when this throws. Blocks until it's done, so run it on
     * a thread of its own.
     *
     * @param in       from {@code ContentResolver.openInputStream} on the document the user picked. The caller closes it.
     * @param progress or null
     * @throws MusicException {@link MusicException#NOT_AN_EXPORT}, {@link MusicException#DAMAGED},
     *         {@link MusicException#TOO_LARGE}, {@link MusicException#NOTHING_FOUND},
     *         {@link MusicException#CANCELLED}, or {@link MusicException#STORAGE}
     */
    public static Result read(InputStream in, TikTokStore store, Progress progress) throws MusicException {
        return read(in, store, progress, MAX_BYTES, MAX_ITEMS);
    }

    static Result read(InputStream in, TikTokStore store, Progress progress, long maxBytes, int maxItems) throws MusicException {
        return new TikTokImport(progress, maxBytes, maxItems).run(in, store);
    }

    private Result run(InputStream file, TikTokStore store) throws MusicException {
        try {
            BufferedInputStream in = new BufferedInputStream(new FilterInputStream(file) {
                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    int n = super.read(b, off, len);
                    if (n > 0) bytesRead += n;
                    progress(false);
                    return n;
                }
            }, 1 << 16);
            in.mark(4);
            byte[] start = new byte[4];
            int n = 0;
            for (int r; n < 4 && (r = in.read(start, n, 4 - n)) > 0; ) n += r;
            in.reset();
            if (n == 4 && start[0] == 'P' && start[1] == 'K' && start[2] < 9) zip(new ZipInputStream(in, StandardCharsets.ISO_8859_1));
            else json(limited(in));
            progress(true);
        } catch (Stopped e) {
            throw stopped();
        } catch (TooLarge e) {
            throw new MusicException(MusicException.TOO_LARGE, "This file is far larger than a TikTok export. Nothing was imported.");
        } catch (ZipException e) {
            // A password, or a way of packing that can't be read front to back.
            boolean special = String.valueOf(e.getMessage()).matches(".*(encrypted|EXT descriptor).*");
            throw special ? new MusicException(MusicException.NOT_AN_EXPORT, "This ZIP can't be opened here. Unzip it, then pick the JSON file from it.")
                    : damaged(e);
        } catch (JsonStream.Malformed | EOFException | IllegalArgumentException e) {
            throw damaged(e);
        } catch (IOException e) {
            // Some streams close themselves when their thread is interrupted.
            throw Thread.currentThread().isInterrupted() ? stopped() : new MusicException(MusicException.STORAGE, "The file couldn't be read.", e);
        }
        if (found.isEmpty()) throw new MusicException(MusicException.NOTHING_FOUND,
                "There are no likes, favorite videos, or favorite sounds in this file. Ask TikTok for all of your data.");
        int liked = 0, favorites = 0, sounds = 0;
        for (Found f : found.values()) {
            if (f.link.kind == TikTokLink.Kind.SOUND) {
                sounds++;
                continue;
            }
            if (f.likedAt != 0) liked++;
            if (f.favoritedAt != 0) favorites++;
        }
        int[] stored = store.merge(found.values(), maxItems);
        return new Result(liked, favorites, sounds, stored[0], stored[1], stored[2] + badLinks);
    }

    private static MusicException stopped() {
        return new MusicException(MusicException.CANCELLED, "The import was stopped. Nothing was changed.");
    }

    private static MusicException damaged(Exception e) {
        return new MusicException(MusicException.DAMAGED, "The file is damaged or incomplete. Nothing was imported. Download it from TikTok again.", e);
    }

    private static MusicException notAnExport() {
        return new MusicException(MusicException.NOT_AN_EXPORT,
                "This isn't a TikTok data file in JSON. When you ask TikTok for your data, choose the JSON format instead of TXT.");
    }

    private void zip(ZipInputStream zip) throws IOException, MusicException {
        int files = 0;
        boolean json = false;
        byte[] skipped = new byte[1 << 16];
        for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
            if (++files > MAX_FILES) throw new TooLarge();
            InputStream content = limited(zip);
            String name = e.getName().toLowerCase(Locale.ROOT);
            name = name.substring(name.lastIndexOf('/') + 1);
            // macOS packs a "._name" next to each file, which has nothing of the file in it.
            if (!e.isDirectory() && name.endsWith(".json") && !name.startsWith("._")) {
                json = true;
                json(content);
            }
            while (content.read(skipped, 0, skipped.length) >= 0) continue;
        }
        if (!json) throw notAnExport();
    }

    /** Counts what comes out of a file or an archive, so that neither can keep the import busy forever. */
    private InputStream limited(InputStream in) {
        return new FilterInputStream(in) {
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                if (n > 0) bytesUnpacked += n;
                if (bytesUnpacked > maxBytes) throw new TooLarge();
                return n;
            }
        };
    }

    private void json(InputStream in) throws IOException, MusicException {
        JsonStream json = new JsonStream(in);
        int c;
        try {
            c = json.peek();
        } catch (JsonStream.Malformed e) {
            throw notAnExport();
        }
        if (c != '{' && c != '[') throw notAnExport();
        value(json, null);
        json.end();
    }

    /** Looks for the three lists at any depth: their parent was called Activity, Your Activity, and Likes and Favorites. */
    private void value(JsonStream json, Section section) throws IOException {
        int c = json.peek();
        if (c == '{') {
            object(json, section);
        } else if (c == '[') {
            json.open();
            while (json.nextItem()) value(json, section);
        } else {
            json.skip();
        }
    }

    private void object(JsonStream json, Section section) throws IOException {
        String date = null, link = null;
        boolean entry = false;
        json.open();
        for (String key; (key = json.nextKey(MAX_NAME)) != null; ) {
            String name = plain(key);
            boolean isDate = name.equals("date"), isLink = name.equals("link") || name.equals("videolink") || name.equals("soundlink");
            if (section != null && (isDate || isLink)) {
                entry |= isLink;
                String text = null;
                if (json.peek() == '"') text = json.text(MAX_VALUE);
                else json.skip();
                if (isDate) date = text;
                else if (text != null) link = text;
            } else {
                Section inner = section(name);
                value(json, inner == null ? section : inner);
            }
        }
        if (entry) add(section, date, link);
    }

    private static Section section(String name) {
        switch (name) {
            case "likelist": case "itemfavoritelist": return Section.LIKED;
            case "favoritevideos": case "favoritevideolist": return Section.FAVORITES;
            case "favoritesounds": case "favoritesoundlist": return Section.SOUNDS;
            default: return null;
        }
    }

    /** Letters only, in lower case and American spelling, because names differ between layouts. */
    private static String plain(String name) {
        StringBuilder b = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) if (Character.isLetter(name.charAt(i))) b.append(Character.toLowerCase(name.charAt(i)));
        return b.toString().replace("favourite", "favorite");
    }

    private void add(Section section, String date, String link) throws IOException {
        TikTokLink l = TikTokLink.parse(link);
        if (l == null) {
            badLinks++;
            return;
        }
        Found f = found.get(l.key());
        if (f == null) {
            if (found.size() == maxItems) throw new TooLarge();
            found.put(l.key(), f = new Found(l));
        }
        long at = date(date);
        if (section == Section.LIKED) f.likedAt = Math.max(f.likedAt, at);
        else f.favoritedAt = Math.max(f.favoritedAt, at);
    }

    /** Reads a date such as "2024-05-02 18:04:05", which TikTok writes in UTC. */
    static long date(String s) {
        Matcher m = DATE.matcher(s == null ? "" : s.trim());
        if (!m.matches()) return TikTokItem.NO_DATE;
        try {
            LocalDateTime t = LocalDateTime.of(number(m, 1), number(m, 2), number(m, 3), number(m, 4), number(m, 5), number(m, 6));
            ZoneOffset zone = m.group(7) == null ? ZoneOffset.UTC : ZoneOffset.of(m.group(7) + ":" + m.group(8));
            return t.getYear() < 2010 || t.getYear() > 2100 ? TikTokItem.NO_DATE : t.toEpochSecond(zone) * 1000;
        } catch (DateTimeException e) {
            return TikTokItem.NO_DATE;
        }
    }

    private static int number(Matcher m, int group) {
        return m.group(group) == null ? 0 : Integer.parseInt(m.group(group));
    }

    private void progress(boolean now) throws IOException {
        long t = System.nanoTime();
        if (!now && t - lastProgress < PROGRESS_NS) return;
        lastProgress = t;
        if (Thread.currentThread().isInterrupted() || progress != null && !progress.onProgress(bytesRead, found.size())) throw new Stopped();
    }
}
