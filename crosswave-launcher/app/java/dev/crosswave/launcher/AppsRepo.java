package dev.crosswave.launcher;

import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Process;
import android.util.LruCache;
import android.view.Display;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Installed apps, their icons and launcher shortcuts.
 *
 * An app goes by its package, here, in the menu and in what is saved about it. When a package has more than one icon, such as
 * a gallery with one for its videos, each further icon is an app of its own and goes by package/activity.
 */
final class AppsRepo {
    static final Set<String> EMULATORS = set(
            "org.ppsspp.ppsspp", "org.ppsspp.ppssppgold", "xyz.aethersx2.android", "me.magnum.melonds",
            "org.azahar_emu.azahar", "io.github.lime3ds.android", "dev.igawa6.edenduo", "dev.eden.eden_emulator",
            "com.retroarch.aarch64", "com.retroarch", "cyou.joiplay.joiplay", "com.dsemu.drastic",
            "com.github.stenzek.duckstation", "org.dolphinemu.dolphinemu", "io.recompiled.redream",
            "org.citron.citron_emu", "com.armsx2", "xyz.aethersx2.tturnip", "org.vita3k.emulator",
            "com.winlator");
    /** Games that don't say so in their manifest: Android ports, fan games and some store games. */
    static final Set<String> GAMES = set(
            "com.sonofskywalker3.khdays358", "io.github.p5rrecomp",
            "com.sdt.port", "com.x.aniimos", "jp.pokemon.pokemonunite", "jp.pokemon.pokemonchampions",
            "com.kurogame.wutheringwaves.global", "com.sega.persona5.the.phantomx.en", "com.tencent.mhadv",
            "com.droiddeck.launcher");
    static final Set<String> VIDEO = set(
            "com.google.android.videos", "com.google.android.youtube", "com.tubitv", "com.netflix.mediaclient",
            "com.disney.disneyplus", "com.hulu.plus", "com.amazon.avod.thirdpartyclient", "com.crunchyroll.crunchyroid",
            "com.plexapp.android", "org.jellyfin.mobile", "tv.twitch.android.app", "com.tiktok.lite.go",
            "com.zhiliaoapp.musically", "com.wbd.stream", "com.peacocktv.peacockandroid", "org.videolan.vlc",
            "is.xyz.mpv", "com.mxtech.videoplayer.ad");
    static final Set<String> MUSIC = set(
            "com.google.android.apps.youtube.music", "com.spotify.music", "com.apple.android.music",
            "com.soundcloud.android", "com.pandora.android", "com.amazon.mp3", "deezer.android.app", "james.dsp");
    static final Set<String> SOCIAL = set(
            "com.twitter.android", "com.discord", "com.valvesoftware.android.steam.community",
            "com.valvesoftware.steamlink", "com.reddit.frontpage", "org.telegram.messenger", "com.whatsapp",
            "com.instagram.android", "com.facebook.katana", "com.facebook.orca", "com.snapchat.android",
            "com.bsky.app", "com.google.android.apps.messaging");
    static final Set<String> NETWORK = set(
            "com.opera.browser", "com.android.chrome", "org.mozilla.firefox", "com.brave.browser",
            "com.microsoft.emmx", "com.duckduckgo.mobile.android", "com.google.android.apps.chromecast.app",
            "com.google.android.apps.docs", "dev.imranr.obtainium", "com.android.vending", "com.google.android.gm",
            "com.google.android.googlequicksearchbox");

    private static final Pattern JUST_VIDEO = Pattern.compile("(my )?(videos?|movies?|tv)|(video|movie) ?player", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_WORD = Pattern.compile("video|movie|film|cinema|\\btv\\b", Pattern.CASE_INSENSITIVE);
    /** Names of what else opens videos. */
    private static final Pattern OTHER_WORD = Pattern.compile("gall?er|photo|pictur|album|camera|record|file|brows|music|audio|song|mp3"
            + "|radio|podcast|emulat|game", Pattern.CASE_INSENSITIVE);

    /** Symbols for apps that have no monochrome icon of their own, when themed icons are on. */
    static final Map<String, String> GLYPHS = new HashMap<>();

    static {
        String[][] g = {
                {"com.android.settings", "settings"}, {"com.odin.settings", "thor"}, {"com.thorpathfinder.app", "thor"},
                {"com.odin.gameassistant", "thor"}, {"com.google.android.documentsui", "files"},
                {"com.android.documentsui", "files"}, {"pl.solidexplorer2", "files"}, {"com.android.vending", "store"},
                {"com.android.camera2", "camera"}, {"org.codeaurora.snapcam", "camera"}, {"com.android.deskclock", "clock"},
                {"com.google.android.deskclock", "clock"}, {"com.android.calendar", "calendar"},
                {"com.google.android.calendar", "calendar"}, {"com.google.android.gm", "mail"}, {"com.android.email", "mail"},
                {"com.google.android.apps.messaging", "chat"}, {"com.discord", "chat"}, {"org.telegram.messenger", "chat"},
                {"com.whatsapp", "chat"}, {"com.termux", "terminal"}, {"com.android.chrome", "web"},
                {"org.mozilla.firefox", "web"}, {"com.opera.browser", "web"}, {"com.brave.browser", "web"},
                {"com.google.android.youtube", "media"}, {"com.google.android.videos", "media"},
                {"com.google.android.apps.photos", "photos"}, {"com.android.gallery3d", "photos"},
                {"com.google.android.apps.youtube.music", "music"}, {"com.spotify.music", "music"}, {"james.dsp", "music"},
                {"org.videolan.vlc", "video"}, {"is.xyz.mpv", "video"}, {"dev.crossbar.launcher", "video"},
                {"dev.anideck.app", "tv"}, {"org.ppsspp.ppsspp", "ppsspp"}, {"org.ppsspp.ppssppgold", "ppsspp"},
                {"me.magnum.melonds", "melonds"}, {"org.azahar_emu.azahar", "azahar"}, {"xyz.aethersx2.android", "nethersx2"},
                {"com.retroarch.aarch64", "retroarch"}, {"com.retroarch", "retroarch"}, {"cyou.joiplay.joiplay", "joiplay"},
                {"dev.igawa6.edenduo", "switch"}, {"dev.eden.eden_emulator", "switch"}, {"org.vita3k.emulator", "vita"},
                {"com.droiddeck.launcher", "deck"}, {"com.github.stenzek.duckstation", "disc"},
                {"dev.grokbuild.coronamon", "flame"}, {"org.proninyaroslav.libretorrent", "download"},
                {"dev.imranr.obtainium", "download"}, {"moe.shizuku.privileged.api", "terminal"},
                {"com.twitter.android", "social"}, {"com.reddit.frontpage", "social"}, {"com.bsky.app", "social"},
                {"com.instagram.android", "camera"}, {"tv.twitch.android.app", "media"},
                {"com.valvesoftware.android.steam.community", "game"}, {"com.google.android.googlequicksearchbox", "search"},
        };
        for (String[] e : g) GLYPHS.put(e[0], e[1]);
    }

    private final App app;
    private final PackageManager pm;
    private final LauncherApps launcherApps;
    private final Map<String, Boolean> games = new ConcurrentHashMap<>();
    private final Map<String, Boolean> mono = new ConcurrentHashMap<>();
    private final LruCache<String, byte[]> icons = new LruCache<String, byte[]>(12 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, byte[] value) {
            return value.length;
        }
    };

    /** What each app in the last list is, see kind(). */
    private volatile Map<String, String> kinds = new HashMap<>();

    /** Called on the main thread when an app is installed, updated or removed. */
    volatile Runnable onPackagesChanged;

    AppsRepo(App app) {
        this.app = app;
        pm = app.getPackageManager();
        launcherApps = (LauncherApps) app.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        launcherApps.registerCallback(new LauncherApps.Callback() {
            @Override public void onPackageRemoved(String pkg, android.os.UserHandle u) { changed(); }
            @Override public void onPackageAdded(String pkg, android.os.UserHandle u) { changed(); }
            @Override public void onPackageChanged(String pkg, android.os.UserHandle u) { changed(); }
            @Override public void onPackagesAvailable(String[] pkgs, android.os.UserHandle u, boolean replacing) { changed(); }
            @Override public void onPackagesUnavailable(String[] pkgs, android.os.UserHandle u, boolean replacing) { changed(); }
        }, app.main);
    }

    private void changed() {
        games.clear();
        Runnable r = onPackagesChanged;
        if (r != null) r.run();
    }

    /** When the app was last installed or updated: part of its icon's cache key and URL, so updates show their new icon. */
    long updated(String pkg) {
        try {
            return pm.getPackageInfo(pkgOf(pkg), 0).lastUpdateTime;
        } catch (Exception e) {
            return 0;
        }
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    /** The package of an app, which may be one of its further icons. */
    static String pkgOf(String app) {
        int i = app == null ? -1 : app.indexOf('/');
        return i < 0 ? app : app.substring(0, i);
    }

    JSONArray json() {
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = pm.queryIntentActivities(main, 0);
        Map<String, UsageStats> usage = usage(90);
        Set<String> feeds = app.feeds.withSections(), players = videoPlayers();
        List<JSONObject> out = new ArrayList<>();
        Map<String, String> kinds = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : list) {
            String pkg = ri.activityInfo.packageName, cls = ri.activityInfo.name, label = String.valueOf(ri.loadLabel(pm));
            if (pkg.equals(app.getPackageName()) || !seen.add(pkg + "/" + label)) continue;
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            boolean further = kinds.containsKey(pkg);
            String id = further ? pkg + "/" + cls : pkg, kind = classify(ai, pkg);
            boolean byName = !kind.equals("video") && isVideo(kind, players.contains(pkg), further, label, cls, pkg);
            if (byName) kind = "video";
            kinds.put(id, kind);
            long up = updated(pkg);
            JSONObject o = Util.obj("pkg", id, "cls", cls, "label", label, "kind", kind,
                    "system", (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0, "updated", up,
                    "mono", hasMonochrome(pkg, cls, up), "glyph", GLYPHS.containsKey(id) ? GLYPHS.get(id) : "");
            // The menu leaves such an app where someone put it by hand.
            if (byName) Util.put(o, "byName", true);
            UsageStats u = usage.get(id);
            if (u != null) {
                Util.put(o, "lastUsed", u.getLastTimeUsed());
                Util.put(o, "fgTime", u.getTotalTimeInForeground());
            }
            if (feeds.contains(id)) Util.put(o, "feed", true);
            out.add(o);
        }
        this.kinds = kinds;
        Collections.sort(out, (a, b) -> a.optString("label").compareToIgnoreCase(b.optString("label")));
        JSONArray arr = new JSONArray();
        for (JSONObject o : out) arr.put(o);
        return arr;
    }

    /** The packages that say they open videos. Saying it of every kind of file doesn't count. */
    private Set<String> videoPlayers() {
        Set<String> out = new HashSet<>();
        for (String uri : new String[]{"content://media/external/video/media/1", "file:///sdcard/Movies/1.mp4"}) {
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "video/*");
            for (ResolveInfo ri : pm.queryIntentActivities(view, PackageManager.GET_RESOLVED_FILTER)) {
                for (int i = 0; ri.filter != null && i < ri.filter.countDataTypes(); i++) {
                    if (ri.filter.getDataType(i).startsWith("video")) out.add(ri.activityInfo.packageName);
                }
            }
        }
        return out;
    }

    /**
     * Whether an app is for videos that classify() doesn't know as one. Most system apps don't say what they are, and
     * galleries, file managers, browsers, music players and emulators open videos too, so their names decide: the first of
     * label, activity and package that says anything. A further icon can be something else than its package, so it goes by
     * its own two, also when the package says what it is.
     */
    private static boolean isVideo(String kind, boolean opens, boolean further, String label, String cls, String pkg) {
        if (JUST_VIDEO.matcher(label.trim()).matches()) return true;
        if (!opens || !further && !kind.equals("app")) return false;
        String[] names = {label, cls.replace(pkg, ""), further ? "" : pkg};
        for (String name : names) {
            if (OTHER_WORD.matcher(name).find()) return false;
            if (VIDEO_WORD.matcher(name).find()) return true;
        }
        return String.join(" ", names).toLowerCase(Locale.ROOT).contains("player");
    }

    /** Whether a package is a game or an emulator. */
    boolean isGame(String pkg) {
        if (pkg == null) return false;
        Boolean g = games.get(pkg);
        if (g == null) {
            String kind = kind(pkg);
            g = "game".equals(kind) || "emulator".equals(kind);
            games.put(pkg, g);
        }
        return g;
    }

    /** What an app is: game, emulator, video, music, ... or "app". */
    String kind(String pkg) {
        String kind = kinds.get(pkg);
        if (kind != null) return kind;
        try {
            return classify(pm.getApplicationInfo(pkgOf(pkg), 0), pkgOf(pkg));
        } catch (PackageManager.NameNotFoundException e) {
            return "app";
        }
    }

    static String classify(ApplicationInfo ai, String pkg) {
        if (EMULATORS.contains(pkg)) return "emulator";
        if (GAMES.contains(pkg)) return "game";
        if (VIDEO.contains(pkg)) return "video";
        if (MUSIC.contains(pkg)) return "music";
        if (SOCIAL.contains(pkg)) return "social";
        if (NETWORK.contains(pkg)) return "network";
        if (ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags & ApplicationInfo.FLAG_IS_GAME) != 0) return "game";
        switch (ai.category) {
            case ApplicationInfo.CATEGORY_VIDEO: return "video";
            case ApplicationInfo.CATEGORY_AUDIO: return "music";
            case ApplicationInfo.CATEGORY_SOCIAL: return "social";
            case ApplicationInfo.CATEGORY_IMAGE: return "photo";
            default: return "app";
        }
    }

    Map<String, UsageStats> usage(int days) {
        if (!usageAllowed()) return new HashMap<>();
        try {
            UsageStatsManager usm = (UsageStatsManager) app.getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            Map<String, UsageStats> m = usm.queryAndAggregateUsageStats(now - days * 86400_000L, now);
            return m != null ? m : new HashMap<>();
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    boolean usageAllowed() {
        AppOpsManager ops = (AppOpsManager) app.getSystemService(Context.APP_OPS_SERVICE);
        int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private Drawable drawable(String pkg, String cls) throws PackageManager.NameNotFoundException {
        pkg = pkgOf(pkg);
        return cls != null && !cls.isEmpty() ? pm.getActivityIcon(new ComponentName(pkg, cls)) : pm.getApplicationIcon(pkg);
    }

    byte[] icon(String pkg, String cls) {
        String key = pkg + "/" + cls + "@" + updated(pkg);
        byte[] b = icons.get(key);
        if (b != null) return b;
        try {
            b = Util.png(Util.toBitmap(drawable(pkg, cls), 192));
            icons.put(key, b);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The icon for the Digivice's Time Stranger look: the app's monochrome one in white, with the dark edge of that look's
     * own symbols (icons-flat.css) and about their size. The app's usual icon when it has none.
     */
    byte[] flatIcon(String pkg, String cls) {
        String key = "flat:" + pkg + "/" + cls + "@" + updated(pkg);
        byte[] b = icons.get(key);
        if (b != null) return b;
        Bitmap mono = monochrome(pkg, cls);
        Rect ink = mono == null ? new Rect() : ink(mono);
        if (ink.isEmpty()) return icon(pkg, cls);
        int size = 256, edge = 11;
        float scale = 0.72f * size / Math.max(ink.width(), ink.height());
        RectF to = new RectF(0, 0, ink.width() * scale, ink.height() * scale);
        to.offset((size - to.width()) / 2, (size - to.height()) / 2);
        Bitmap dark = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        FlatIcon.outline(new Canvas(dark), mono, ink, to, edge, FlatIcon.DARK);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setAlpha(214);
        c.drawBitmap(dark, 0, 0, p);
        p.setAlpha(255);
        c.drawBitmap(mono, ink, to, p);
        b = Util.png(out);
        icons.put(key, b);
        return b;
    }

    /** The part of a picture that isn't see-through. */
    private static Rect ink(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        Rect r = new Rect(w, h, 0, 0);
        for (int i = 0; i < px.length; i++) {
            if (px[i] >>> 24 < 32) continue;
            int x = i % w, y = i / w;
            r.set(Math.min(r.left, x), Math.min(r.top, y), Math.max(r.right, x + 1), Math.max(r.bottom, y + 1));
        }
        return r;
    }

    private boolean hasMonochrome(String pkg, String cls, long updated) {
        String key = pkg + "/" + cls + "@" + updated;
        Boolean m = mono.get(key);
        if (m == null) {
            try {
                Drawable d = drawable(pkg, cls);
                m = d instanceof AdaptiveIconDrawable && ((AdaptiveIconDrawable) d).getMonochrome() != null;
            } catch (Exception e) {
                m = false;
            }
            mono.put(key, m);
        }
        return m;
    }

    /**
     * The app's own monochrome icon (Android 13's themed icons) drawn white on a 512 px square, sized
     * like Crosswave's symbols: its 66 dp safe zone spans 300 px. Null when the app has none.
     */
    Bitmap monochrome(String pkg, String cls) {
        try {
            Drawable d = drawable(pkg, cls);
            if (!(d instanceof AdaptiveIconDrawable)) return null;
            Drawable m = ((AdaptiveIconDrawable) d).getMonochrome();
            if (m == null) return null;
            m = m.mutate();
            Bitmap b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            int full = Math.round(300f * 108f / 66f);
            int off = (512 - full) / 2;
            m.setBounds(off, off, off + full, off + full);
            m.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            m.draw(c);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    String label(String pkg) {
        try {
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    /** Stops an app that is in the background (Options › Close App). The system won't stop the app on screen. */
    void close(String pkg) {
        ActivityManager am = app.getSystemService(ActivityManager.class);
        if (am != null) am.killBackgroundProcesses(pkgOf(pkg));
    }

    boolean launch(String pkg) {
        return launch(pkg, Display.DEFAULT_DISPLAY);
    }

    boolean launch(String pkg, int displayId) {
        ComponentName icon = ComponentName.unflattenFromString(pkg);
        return icon != null && start(Intent.makeMainActivity(icon), displayId)
                || start(pm.getLaunchIntentForPackage(pkgOf(pkg)), displayId);
    }

    private boolean start(Intent i, int displayId) {
        if (i == null) return false;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            app.startActivity(i, Screens.on(displayId));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    boolean shortcutsAvailable() {
        try {
            return launcherApps.hasShortcutHostPermission();
        } catch (Exception e) {
            return false;
        }
    }

    JSONObject shortcuts(String... pkgs) {
        JSONObject out = new JSONObject();
        if (!shortcutsAvailable()) return out;
        for (String pkg : pkgs) {
            try {
                LauncherApps.ShortcutQuery q = new LauncherApps.ShortcutQuery();
                q.setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                        | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                        | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
                q.setPackage(pkg);
                List<ShortcutInfo> list = launcherApps.getShortcuts(q, Process.myUserHandle());
                if (list == null || list.isEmpty()) continue;
                JSONArray arr = new JSONArray();
                for (ShortcutInfo si : list) {
                    if (!si.isEnabled()) continue;
                    CharSequence label = si.getShortLabel();
                    CharSequence longLabel = si.getLongLabel();
                    arr.put(Util.obj("id", si.getId(), "label", label == null ? si.getId() : label.toString(),
                            "long", longLabel == null ? "" : longLabel.toString()));
                }
                Util.put(out, pkg, arr);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    byte[] shortcutIcon(String pkg, String id) {
        String key = "sc:" + pkg + "/" + id;
        byte[] b = icons.get(key);
        if (b != null) return b;
        try {
            LauncherApps.ShortcutQuery q = new LauncherApps.ShortcutQuery();
            q.setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                    | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                    | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
            q.setPackage(pkg);
            q.setShortcutIds(Collections.singletonList(id));
            List<ShortcutInfo> list = launcherApps.getShortcuts(q, Process.myUserHandle());
            if (list == null || list.isEmpty()) return null;
            Drawable d = launcherApps.getShortcutIconDrawable(list.get(0), app.getResources().getDisplayMetrics().densityDpi);
            if (d == null) return null;
            b = Util.png(Util.toBitmap(d, 160));
            icons.put(key, b);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    String startShortcut(String pkg, String id) {
        try {
            launcherApps.startShortcut(pkg, id, null, Screens.top(), Process.myUserHandle());
            return null;
        } catch (Exception e) {
            return e.getMessage() == null ? "Shortcut unavailable" : e.getMessage();
        }
    }
}
