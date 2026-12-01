package dev.crosswave.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Puts what LibreTorrent finishes where the video library expects it. LibreTorrent saves into Download/
 * under the release's own name, and it never tells MediaStore a file is done, so Android can keep the
 * file hidden from other apps as "pending". On LibreTorrent's "Torrent finished" notification:
 * <ul>
 * <li>each episode ("[Group] Show E05 [1080p].mkv", "Show.S01E05.1080p.mkv", "[Group] Show - 05.mkv") moves
 * to Movies/&lt;Show (Year)&gt;/Season &lt;N&gt;/&lt;Show&gt; - S01E05 - &lt;Title&gt;.&lt;ext&gt; on internal storage. A show that
 * already has a folder there or on an SD card keeps its folder and season names (the library merges both
 * volumes). The year and episode titles come from TVmaze;</li>
 * <li>every file of the download is scanned, which publishes it.</li>
 * </ul>
 * Movies, games and anything else that isn't an episode stay where they are. A rename keeps the MediaStore
 * id, so resume spots and play history follow the file. Moves are logged in organized.json.
 */
final class Organizer {
    static final String TAG = "CrosswaveOrganize";
    static final String LIBRETORRENT = "org.proninyaroslav.libretorrent";
    private static final String FINISHED_CHANNEL = LIBRETORRENT + ".FINISH_NOTIFY_CHAN_ID";
    private static final String CHANNEL = "organized";
    private static final Set<String> VIDEO = new HashSet<>(Arrays.asList("mkv", "mp4", "m4v", "avi", "webm", "mov", "ts", "m2ts", "wmv", "flv"));
    private static final Pattern SEASON_DIR = Pattern.compile("(?i)^(?:season|series|s)\\s*0*(\\d{1,2})$");
    private static final Pattern FOLDER_EXTRA = Pattern.compile("((19|20)\\d\\d|season|series|s\\d|complete|batch)\\b.*");
    private static final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    /** Finished notifications seen this run (text and post time); organized.json covers earlier runs. */
    private static final Set<String> seen = new HashSet<>();

    private Organizer() {
    }

    /** Every notification the listener sees; acts on LibreTorrent's "Torrent finished" ones. */
    static void notification(StatusBarNotification sbn) {
        if (!LIBRETORRENT.equals(sbn.getPackageName())) return;
        // CrossBar has the same organizer; with both installed, only CrossBar moves the files.
        if (crossBarInstalled()) return;
        Notification n = sbn.getNotification();
        if (!FINISHED_CHANNEL.equals(n.getChannelId())) return;
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (text == null || text.length() == 0) return;
        String name = text.toString(), key = name + "@" + sbn.getPostTime();
        synchronized (seen) {
            if (!seen.add(key)) return;
        }
        worker.execute(() -> finished(name, key, 0));
    }

    private static boolean crossBarInstalled() {
        try {
            App.I.getPackageManager().getPackageInfo("dev.crossbar.launcher", 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** For adb (RecentProvider "organize"): handles a download by name in Download/ or Movies/, or by path. No notification. */
    static JSONObject now(String nameOrPath) {
        try {
            return worker.submit(() -> handle(nameOrPath, "adb@" + System.currentTimeMillis(), false)).get(90, TimeUnit.SECONDS);
        } catch (Exception e) {
            return Util.obj("error", String.valueOf(e));
        }
    }

    private static void finished(String name, String key, int attempt) {
        if (logged(key)) return;
        if (locate(name) == null) {
            // With LibreTorrent's own "Move after download" on, the file may still be on its way.
            if (attempt < 4) worker.schedule(() -> finished(name, key, attempt + 1), 20, TimeUnit.SECONDS);
            else Log.i(TAG, "finished download not found: " + name);
            return;
        }
        handle(name, key, true);
    }

    private static JSONObject handle(String nameOrPath, String key, boolean announce) {
        File top = locate(nameOrPath);
        JSONArray moved = new JSONArray(), scanned = new JSONArray();
        if (top == null) return Util.obj("error", "not found: " + nameOrPath);
        List<File> files = new ArrayList<>();
        collect(top, files, 0);
        boolean organize = App.I.store.bool("organizeEpisodes");
        List<String> paths = new ArrayList<>();
        List<Placed> placed = new ArrayList<>();
        for (File f : files) {
            String ext = Util.ext(f.getName()).toLowerCase(Locale.ROOT);
            EpisodeName ep = organize && VIDEO.contains(ext) ? EpisodeName.parse(f.getName()) : null;
            Placed p = ep == null ? null : move(f, ep, ext);
            if (p != null) {
                placed.add(p);
                moved.put(new JSONArray().put(f.getPath()).put(p.file.getPath()));
                paths.add(p.file.getPath());
                Log.i(TAG, "moved " + f + " -> " + p.file);
            } else {
                paths.add(f.getPath());
                scanned.put(f.getPath());
            }
        }
        log(key, nameOrPath, moved);
        // The scan publishes files Android still has as pending, and fills in their length and size.
        MediaScannerConnection.scanFile(App.I, paths.toArray(new String[0]), null, (path, uri) -> {
            long id;
            try {
                id = ContentUris.parseId(uri);
            } catch (RuntimeException e) {
                return;
            }
            for (Placed p : placed) {
                if (!p.file.getPath().equals(path)) continue;
                App.I.store.videoRenamed(id, episodeLabel(p.ep, p.title), p.showDir + " · " + p.seasonDir);
                if (announce) announce(App.I, p, id);
            }
        });
        return Util.obj("moved", moved, "scanned", scanned);
    }

    /** A download by its name in Download/ or Movies/ (internal storage), or an absolute path for adb. */
    private static File locate(String nameOrPath) {
        if (nameOrPath == null || nameOrPath.isEmpty()) return null;
        File root = Environment.getExternalStorageDirectory();
        if (nameOrPath.startsWith("/")) {
            File f = new File(nameOrPath);
            return f.exists() && f.getPath().startsWith(root.getPath() + "/") && !f.getPath().contains("/Android/") ? f : null;
        }
        // Torrent names come from the internet: one plain file or folder name, nothing else.
        if (nameOrPath.contains("/") || nameOrPath.equals(".") || nameOrPath.equals("..")) return null;
        for (String dir : new String[]{Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_MOVIES}) {
            File f = new File(new File(root, dir), nameOrPath);
            if (f.exists()) return f;
        }
        // The torrent library swaps characters a file name can't hold (":" and the like), so compare loosely too.
        String want = EpisodeName.norm(nameOrPath);
        File[] downloads = new File(root, Environment.DIRECTORY_DOWNLOADS).listFiles();
        if (downloads != null && !want.isEmpty()) for (File f : downloads) if (EpisodeName.norm(f.getName()).equals(want)) return f;
        return null;
    }

    private static void collect(File f, List<File> out, int depth) {
        if (out.size() >= 500 || f.getName().startsWith(".")) return;
        if (f.isFile()) {
            out.add(f);
        } else if (f.isDirectory() && depth < 3) {
            File[] kids = f.listFiles();
            if (kids == null) return;
            Arrays.sort(kids);
            for (File k : kids) collect(k, out, depth + 1);
        }
    }

    /** Where an episode went and what it is, for the notification. */
    private static final class Placed {
        final File file;
        final EpisodeName ep;
        final String title, showDir, seasonDir;

        Placed(File file, EpisodeName ep, String title, String showDir, String seasonDir) {
            this.file = file;
            this.ep = ep;
            this.title = title;
            this.showDir = showDir;
            this.seasonDir = seasonDir;
        }
    }

    private static Placed move(File f, EpisodeName ep, String ext) {
        TvMaze.Show tv = TvMaze.find(App.I.getFilesDir(), ep.show, ep.year);
        int year = ep.year > 0 ? ep.year : tv != null ? tv.year : 0;
        String tvTitle = tv == null ? null : tv.title(ep.season, ep.episode);
        String title = tvTitle != null ? tvTitle : ep.title;
        File movies = new File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_MOVIES);
        List<File> roots = movieRoots(movies);
        String showDir = showFolder(roots, ep.show);
        if (showDir == null) showDir = safe(ep.show) + (year > 0 ? " (" + year + ")" : "");
        String seasonDir = seasonFolder(roots, showDir, ep.season);
        File season = new File(new File(movies, showDir), seasonDir);
        if (!season.isDirectory() && !season.mkdirs()) {
            Log.w(TAG, "can't make " + season);
            return null;
        }
        String base = safe(ep.show) + " - " + ep.code() + (title.isEmpty() ? "" : " - " + safe(title));
        File to = new File(season, base + "." + ext);
        for (int i = 2; to.exists() && i < 100; i++) to = new File(season, base + " (" + i + ")." + ext);
        if (to.exists() || !f.renameTo(to)) {
            Log.w(TAG, "couldn't move " + f + " to " + to);
            return null;
        }
        return new Placed(to, ep, title, showDir, seasonDir);
    }

    /** Movies/ on internal storage and on each SD card. */
    private static List<File> movieRoots(File internal) {
        List<File> roots = new ArrayList<>();
        roots.add(internal);
        try {
            for (StorageVolume v : App.I.getSystemService(StorageManager.class).getStorageVolumes()) {
                File dir = v.getDirectory();
                if (dir != null && v.isRemovable()) roots.add(new File(dir, Environment.DIRECTORY_MOVIES));
            }
        } catch (RuntimeException ignored) {
        }
        return roots;
    }

    /** The folder the show already has: its name, maybe followed by a year, seasons or release details. */
    private static String showFolder(List<File> roots, String show) {
        String want = EpisodeName.norm(show);
        for (File root : roots) {
            File[] dirs = root.listFiles(File::isDirectory);
            if (dirs == null) continue;
            Arrays.sort(dirs);
            for (File d : dirs) {
                String n = EpisodeName.norm(d.getName());
                if (n.equals(want) || (n.startsWith(want + " ") && FOLDER_EXTRA.matcher(n.substring(want.length() + 1)).matches()))
                    return d.getName();
            }
        }
        return null;
    }

    /** The show's folder for that season ("Season 1", "Season 01", "S01") on any volume, else "Season N" ("Specials" for 0). */
    private static String seasonFolder(List<File> roots, String showDir, int season) {
        for (File root : roots) {
            File[] dirs = new File(root, showDir).listFiles(File::isDirectory);
            if (dirs == null) continue;
            for (File d : dirs) {
                Matcher m = SEASON_DIR.matcher(d.getName().trim());
                if (m.matches() && Integer.parseInt(m.group(1)) == season) return d.getName();
                if (season == 0 && d.getName().equalsIgnoreCase("Specials")) return d.getName();
            }
        }
        return season == 0 ? "Specials" : "Season " + season;
    }

    /** A name that's safe as a file or folder name everywhere, SD cards included. */
    static String safe(String s) {
        String t = s.replace(":", " -").replaceAll("[\\\\/*?\"<>|\\p{Cntrl}]", "").replaceAll("\\s+", " ").trim();
        t = t.replaceAll("[. ]+$", "");
        return t.length() > 120 ? t.substring(0, 120).trim() : t;
    }

    // ---------- the log ----------

    private static File logFile() {
        return new File(App.I.getFilesDir(), "organized.json");
    }

    private static boolean logged(String key) {
        JSONObject log = Util.readJson(logFile());
        JSONArray items = log == null ? null : log.optJSONArray("items");
        if (items != null) for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o != null && key.equals(o.optString("key"))) return true;
        }
        return false;
    }

    private static void log(String key, String name, JSONArray moved) {
        JSONObject log = Util.readJson(logFile());
        JSONArray items = log == null ? null : log.optJSONArray("items");
        JSONArray out = new JSONArray();
        if (items != null) for (int i = Math.max(0, items.length() - 199); i < items.length(); i++) out.put(items.opt(i));
        out.put(Util.obj("key", key, "name", name, "at", System.currentTimeMillis(), "moved", moved));
        Util.writeText(logFile(), Util.obj("items", out).toString());
    }

    // ---------- telling the user ----------

    /** A quiet notification; tapping it plays the episode, with the rest of its season around it in the player. */
    private static void announce(Context c, Placed p, long id) {
        String sub = p.showDir + " · " + p.seasonDir;
        JSONArray list = new JSONArray();
        int index = 0;
        String rel = Environment.DIRECTORY_MOVIES + "/" + p.showDir + "/" + p.seasonDir + "/";
        try (Cursor cur = c.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME},
                MediaStore.Video.Media.RELATIVE_PATH + "=?", new String[]{rel}, null)) {
            List<Object[]> rows = new ArrayList<>();
            while (cur != null && cur.moveToNext()) rows.add(new Object[]{cur.getLong(0), cur.getString(1)});
            rows.sort((a, b) -> natural((String) a[1], (String) b[1]));
            for (Object[] r : rows) {
                EpisodeName e = EpisodeName.parse((String) r[1]);
                if ((long) r[0] == id) index = list.length();
                list.put(Util.obj("id", r[0], "title", e == null ? Util.baseName((String) r[1]) : episodeLabel(e, e.title), "sub", sub));
            }
        } catch (RuntimeException ignored) {
        }
        if (list.length() == 0) list.put(Util.obj("id", id, "title", episodeLabel(p.ep, p.title), "sub", sub));
        Intent open = new Intent(c, PlayerActivity.class)
                .setData(MediaRepo.uri("video", id))
                .putExtra(PlayerActivity.EXTRA_LIST, list.toString())
                .putExtra(PlayerActivity.EXTRA_INDEX, index)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Downloaded episodes", NotificationManager.IMPORTANCE_LOW));
        nm.notify("organized:" + id, 1, new Notification.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(p.ep.show + " · " + episodeLabel(p.ep, p.title))
                .setContentText("Ready in Video › Folders › Movies › " + p.showDir)
                .setContentIntent(PendingIntent.getActivity(c, (int) id, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build());
    }

    /** As the menu shows it: "S01E02 · Explode". */
    private static String episodeLabel(EpisodeName e, String title) {
        return title == null || title.isEmpty() ? e.code() : e.code() + " · " + title;
    }

    /** Text order with numbers compared by value, like the menu's folders. */
    static int natural(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i), y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String na = a.substring(si, i).replaceFirst("^0+(?=.)", ""), nb = b.substring(sj, j).replaceFirst("^0+(?=.)", "");
                int c = na.length() != nb.length() ? Integer.compare(na.length(), nb.length()) : na.compareTo(nb);
                if (c != 0) return c;
            } else {
                int c = Character.compare(Character.toLowerCase(x), Character.toLowerCase(y));
                if (c != 0) return c;
                i++;
                j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }
}
