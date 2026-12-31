package dev.crosswave.launcher;

import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 * a gallery with one for its videos, each further icon is an app of its own and goes by package/activity. So does the video
 * player of a system app that has a name but no icon.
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
    /** Galleries that may not say so in their manifest. Android's own doesn't. */
    static final Set<String> PHOTO = set("com.android.gallery3d", "com.google.android.apps.photos");

    private static final Pattern JUST_VIDEO = Pattern.compile("(my )?(videos?|movies?|tv)|(video|movie) ?player", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_WORD = Pattern.compile("video|movie|film|cinema|\\btv\\b", Pattern.CASE_INSENSITIVE);
    /** Names of what else opens videos. */
    private static final Pattern OTHER_WORD = Pattern.compile("gall?er|photo|pictur|album|camera|record|file|brows|music|audio|song|mp3"
            + "|radio|podcast|emulat|game", Pattern.CASE_INSENSITIVE);

    /** Symbols for apps that have no monochrome icon of their own, when themed icons are on. */
    static final Map<String, String> GLYPHS = Collections.synchronizedMap(new HashMap<>());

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

    /** The activity a package stands for in the last list, where it has several icons. */
    private volatile Map<String, String> mainIcons = new HashMap<>();

    /** For each package whose list of videos has been opened: whether that was the last of it to open, and not the app itself. */
    private final Map<String, Boolean> videosOpen = new ConcurrentHashMap<>();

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
        Map<String, List<ResolveInfo>> icons = new LinkedHashMap<>();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) icons.computeIfAbsent(ri.activityInfo.packageName, p -> new ArrayList<>()).add(ri);
        Map<String, List<ActivityInfo>> players = videoPlayers();
        for (String pkg : players.keySet()) icons.putIfAbsent(pkg, new ArrayList<>());
        icons.remove(app.getPackageName());
        Map<String, UsageStats> usage = usage(90);
        Set<String> feeds = app.feeds.withSections();
        List<JSONObject> out = new ArrayList<>();
        Map<String, String> kinds = new HashMap<>(), mainIcons = new HashMap<>();
        for (Map.Entry<String, List<ResolveInfo>> e : icons.entrySet()) {
            String pkg = e.getKey();
            List<ResolveInfo> own = e.getValue();
            List<ActivityInfo> opens = players.getOrDefault(pkg, Collections.emptyList());
            ApplicationInfo ai = (own.isEmpty() ? opens.get(0) : own.get(0).activityInfo).applicationInfo;
            String name = String.valueOf(ai.loadLabel(pm)), kind = classify(ai, pkg);
            if (own.size() > 1) {
                own.sort(Comparator.comparingInt(ri -> {
                    String label = String.valueOf(ri.loadLabel(pm));
                    return (isVideo(kind, !opens.isEmpty(), true, label.equals(name) ? "" : label, ri.activityInfo.name, pkg) ? 2 : 0) + (label.equals(name) ? 0 : 1);
                }));
                mainIcons.put(pkg, own.get(0).activityInfo.name);
            }
            boolean video = false;
            for (ResolveInfo ri : own) {
                boolean further = kinds.containsKey(pkg);
                String cls = ri.activityInfo.name, label = String.valueOf(ri.loadLabel(pm));
                boolean byName = !kind.equals("video") && isVideo(kind, !opens.isEmpty(), further, further && label.equals(name) ? "" : label, cls, pkg);
                video |= byName || kind.equals("video");
                JSONObject o = entry(further ? pkg + "/" + cls : pkg, ai, cls, label, byName ? "video" : kind, byName, kinds);
                UsageStats u = further ? null : usage.get(pkg);
                if (u != null) {
                    Util.put(o, "lastUsed", u.getLastTimeUsed());
                    Util.put(o, "fgTime", u.getTotalTimeInForeground());
                }
                if (!further && feeds.contains(pkg)) Util.put(o, "feed", true);
                out.add(o);
            }
            ActivityInfo player = video ? null : player(ai, name, own, opens);
            if (player == null) continue;
            String id = pkg + "/" + player.name;
            GLYPHS.put(id, "video");
            out.add(entry(id, ai, player.name, String.valueOf(player.loadLabel(pm)), "video", true, kinds));
        }
        this.kinds = kinds;
        this.mainIcons = mainIcons;
        Collections.sort(out, (a, b) -> a.optString("label").compareToIgnoreCase(b.optString("label")));
        JSONArray arr = new JSONArray();
        for (JSONObject o : out) arr.put(o);
        return arr;
    }

    private JSONObject entry(String id, ApplicationInfo ai, String cls, String label, String kind, boolean byName, Map<String, String> kinds) {
        kinds.put(id, kind);
        long up = updated(id);
        JSONObject o = Util.obj("pkg", id, "cls", cls, "label", label, "kind", kind,
                "system", (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0, "updated", up,
                "mono", hasMonochrome(id, cls, up), "glyph", GLYPHS.containsKey(id) ? GLYPHS.get(id) : "");
        // The menu leaves such an app where someone put it by hand.
        if (byName) Util.put(o, "byName", true);
        return o;
    }

    /** The activities that say they open videos, by package. Saying it of every kind of file doesn't count. */
    private Map<String, List<ActivityInfo>> videoPlayers() {
        Map<String, List<ActivityInfo>> out = new HashMap<>();
        for (String uri : new String[]{"content://media/external/video/media/1", "file:///sdcard/Movies/1.mp4"}) {
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "video/*");
            for (ResolveInfo ri : pm.queryIntentActivities(view, PackageManager.GET_RESOLVED_FILTER)) {
                boolean video = false;
                for (int i = 0; ri.filter != null && i < ri.filter.countDataTypes(); i++) video |= ri.filter.getDataType(i).startsWith("video");
                if (video) out.computeIfAbsent(ri.activityInfo.packageName, p -> new ArrayList<>()).add(ri.activityInfo);
            }
        }
        return out;
    }

    /**
     * The video player of a system app that has a name of its own but no icon, such as the one in the gallery of many devices.
     * Android shows it by that name where it asks what to open a video with, so people look for it in the menu too.
     */
    private ActivityInfo player(ApplicationInfo ai, String name, List<ResolveInfo> icons, List<ActivityInfo> players) {
        if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0) return null;
        if (icons.isEmpty() && pm.resolveActivity(videosOf(ai.packageName), 0) == null) return null;
        Set<String> taken = new HashSet<>();
        taken.add(name);
        for (ResolveInfo ri : icons) Collections.addAll(taken, String.valueOf(ri.loadLabel(pm)), ri.activityInfo.name, ri.activityInfo.targetActivity);
        for (ActivityInfo a : players) {
            String label = String.valueOf(a.loadLabel(pm));
            if (a.exported && !taken.contains(label) && !taken.contains(a.name) && isVideo("app", true, true, label, a.name, ai.packageName)) return a;
        }
        return null;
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
        if (PHOTO.contains(pkg)) return "photo";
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

    /** Opens an app. A player without an icon only plays a video that it's given, so its app's list of videos opens instead. */
    boolean launch(String id, int displayId) {
        String pkg = pkgOf(id), main = mainIcons.get(id);
        ComponentName icon = main != null ? new ComponentName(pkg, main) : ComponentName.unflattenFromString(id);
        if (icon != null && !hasIcon(icon)) {
            if (start(videosOf(pkg), asLeft(pkg, true), displayId)) return true;
            icon = null;
        }
        int asLeft = asLeft(pkg, false);
        return icon != null && start(Intent.makeMainActivity(icon), asLeft, displayId)
                || start(pm.getLaunchIntentForPackage(pkg), asLeft, displayId);
    }

    /**
     * Android keeps an app and its list of videos in one task, and would bring back whichever was open. So the other one
     * starts anew, and the same one comes back the way it was left.
     */
    private int asLeft(String pkg, boolean videos) {
        Boolean was = videos ? videosOpen.put(pkg, true) : videosOpen.replace(pkg, false);
        if (was == null && !videos) return 0;
        return was != null && was == videos ? Intent.FLAG_ACTIVITY_SINGLE_TOP : Intent.FLAG_ACTIVITY_CLEAR_TASK;
    }

    private boolean hasIcon(ComponentName activity) {
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(activity.getPackageName());
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) if (ri.activityInfo.name.equals(activity.getClassName())) return true;
        return false;
    }

    /** An app's list of videos. A gallery that has none doesn't answer it. */
    private static Intent videosOf(String pkg) {
        return new Intent(Intent.ACTION_VIEW).setType("vnd.android.cursor.dir/video").setPackage(pkg);
    }

    private boolean start(Intent i, int flags, int displayId) {
        if (i == null) return false;
        i.addFlags(flags | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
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
