package dev.crosswave.launcher;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Environment;
import android.util.Log;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Themes in Cocoon's format: the built-in Crosswave (assets/themes/crosswave), the user's own in
 * /sdcard/Crosswave/themes, and every theme Cocoon has downloaded (/sdcard/Cocoon/themes, read-only,
 * with the sound, music and platform-art packs their asset_refs name in /sdcard/Cocoon/assets), plus
 * "CrossBar Classic" (no files: CrossBar's own wallpapers, symbols and sounds).
 * Also draws the theme's glass orbs: its own art where it has some, else a symbol on its empty orb.
 */
final class Themes {
    static final String BUILTIN = "crosswave";
    static final String CLASSIC = "classic";
    private static final JSONObject CLASSIC_JSON = Util.obj("name", "CrossBar Classic", "author", "Crosswave",
            "description", "CrossBar's own look: its wallpapers for each category, the light wave, white symbols and synthesized sounds.",
            "theme_mode", "OLED", "classic", true, "color_scheme", Util.obj("accent_gradient_start", "#2F6BFF",
                    "accent_gradient_end", "#7AA2FF", "accent_glow", "#662F6BFF", "selection_gradient_start", "#FFFFFF",
                    "selection_gradient_end", "#D7E0EF", "card_gradient_start", "#F0141A2E", "card_gradient_end", "#F8080C18",
                    "text_secondary", "#B4BFD6", "tile_border", "#66FFFFFF"));
    static final File OWN = new File(Store.EXT_DIR, "themes");
    static final File COCOON = new File(Environment.getExternalStorageDirectory(), "Cocoon/themes");
    static final File COCOON_PACKS = new File(Environment.getExternalStorageDirectory(), "Cocoon/assets");
    static final String[] IMG = {".png", ".webp", ".jpg", ".jpeg", ".gif"};
    static final String[] WALL = {".png", ".webp", ".jpg", ".jpeg", ".gif", ".mp4", ".webm", ".mov", ".mkv"};
    static final String[] FONT = {".ttf", ".otf", ".woff2", ".woff"};
    static final String[] AUDIO = {".wav", ".ogg", ".mp3", ".m4a", ".aac", ".flac"};
    /** Crosswave's 12 orbs. A theme with most of them (a Crosswave variant) gives up its empty orb (see lift). */
    static final String[] ORB_ICONS = {"azahar", "game", "joiplay", "melonds", "music", "nethersx2", "photos", "ppsspp",
            "retroarch", "settings", "video", "web"};
    static final String[] FOLDERS = {"game", "joiplay", "music", "photos", "retroarch", "settings", "video", "web"};
    /** CrossBar's wallpaper keys (the categories and emulators); "all" is a theme's set for categories without their own. */
    static final String[] WALL_KEYS = {"settings", "photo", "music", "video", "tv", "game", "apps", "network", "friends",
            "psp", "nds", "n3ds", "ps2", "switch", "retroarch", "rpgmaker", "android", "all"};
    static final String[] SOUNDS = {"back", "discord_close", "discord_open", "error", "folder_close", "folder_open",
            "grid_zoom_in", "grid_zoom_out", "launch", "navigate", "notification", "open_edit", "pop", "reorder_pickup",
            "reorder_place", "retroachievements", "saving", "saving_end", "screen_swap", "select", "slider_decrease",
            "slider_increase"};
    static final String[] PLATFORMS = {"psp", "ps2", "nds", "n3ds", "switch", "psx", "gba", "gbc", "gb", "nes", "snes",
            "n64", "genesis", "dreamcast", "gc", "wii", "wiiu", "saturn", "retroarch", "rpgmaker"};
    /** Symbols for platforms a theme has no art for. */
    static final Map<String, String> PLATFORM_GLYPH = new HashMap<>();

    static {
        String[][] g = {{"psp", "vita"}, {"ps2", "nethersx2"}, {"nds", "melonds"}, {"n3ds", "azahar"}, {"switch", "switch"},
                {"psx", "disc"}, {"gba", "ppsspp"}, {"gbc", "ppsspp"}, {"gb", "ppsspp"}, {"nes", "cart"}, {"snes", "cart"},
                {"n64", "cart"}, {"genesis", "cart"}, {"dreamcast", "disc"}, {"gc", "disc"}, {"wii", "game"},
                {"wiiu", "game"}, {"saturn", "disc"}, {"retroarch", "retroarch"}, {"rpgmaker", "joiplay"},
                {"emulators", "retroarch"}};
        for (String[] e : g) PLATFORM_GLYPH.put(e[0], e[1]);
    }

    /** One theme folder, in the APK's assets or on shared storage. */
    final class Theme {
        final String id;
        final String asset;
        final File dir;
        final JSONObject json;
        final long stamp;
        /** Store packs (asset_refs) by category: sounds, music, smart_folders, icon_overlays. */
        final Map<String, File> packs = new HashMap<>();

        Theme(String id, String asset, File dir, JSONObject json, long stamp) {
            this.id = id;
            this.asset = asset;
            this.dir = dir;
            this.json = json;
            this.stamp = stamp;
            JSONArray refs = json.optJSONArray("asset_refs");
            for (int i = 0; refs != null && i < refs.length(); i++) {
                JSONObject r = refs.optJSONObject(i);
                if (r == null) continue;
                String cat = r.optString("category"), rid = r.optString("id");
                if (cat.isEmpty() || rid.isEmpty() || rid.contains("/") || rid.contains("..")) continue;
                File p = new File(new File(COCOON_PACKS, cat), rid);
                if (p.isDirectory()) packs.put(cat, p);
            }
        }

        String name() {
            String n = json.optString("name");
            return n.isEmpty() ? id : n;
        }

        /** Whether a relative path exists, in the theme or in the pack for its first folder. */
        boolean has(String rel) {
            if (asset != null) return assetExists(asset + "/" + rel);
            if (dir == null) return false;
            if (new File(dir, rel).isFile()) return true;
            File pack = pack(rel);
            return pack != null && new File(pack, rel).isFile();
        }

        private File pack(String rel) {
            int s = rel.indexOf('/');
            return s > 0 ? packs.get(rel.substring(0, s)) : null;
        }

        File file(String rel) {
            if (asset != null || dir == null) return null;
            File f = new File(dir, rel);
            if (f.isFile()) return f;
            File pack = pack(rel);
            return pack != null && new File(pack, rel).isFile() ? new File(pack, rel) : null;
        }

        /** rel with whichever of the extensions exists, or null. A name that already has one is tried as is first. */
        String find(String rel, String[] exts) {
            if (rel == null || rel.isEmpty()) return null;
            String lower = rel.toLowerCase(Locale.ROOT);
            for (String e : exts) if (lower.endsWith(e) && has(rel)) return rel;
            String base = rel;
            int dot = rel.lastIndexOf('.');
            if (dot > rel.lastIndexOf('/')) base = rel.substring(0, dot);
            for (String e : exts) if (has(base + e)) return base + e;
            return null;
        }

        /** Files directly in a folder of the theme (or its pack), sorted by name. */
        List<String> list(String folder) {
            List<String> out = new ArrayList<>();
            if (asset != null) {
                for (String n : assetList(asset + "/" + folder)) out.add(folder + "/" + n);
            } else if (dir != null) {
                File[] fs = new File(dir, folder).listFiles();
                if ((fs == null || fs.length == 0) && packs.get(folder) != null) fs = new File(packs.get(folder), folder).listFiles();
                if (fs != null) for (File f : fs) if (f.isFile() && !f.getName().startsWith(".")) out.add(folder + "/" + f.getName());
            }
            out.sort(String::compareToIgnoreCase);
            return out;
        }

        InputStream open(String rel) throws IOException {
            if (asset != null) return assets.open(asset + "/" + rel);
            File f = file(rel);
            if (f == null) throw new IOException("not found");
            return new FileInputStream(f);
        }

        String url(String rel) {
            return rel == null ? null : "/theme/file?id=" + Util.enc(id) + "&p=" + Util.enc(rel) + "&v=" + stamp;
        }
    }

    private final App app;
    private final AssetManager assets;
    private final Map<String, Set<String>> assetDirs = new HashMap<>();
    private List<Theme> cache;
    private long cacheAt;
    private final LruCache<String, byte[]> orbs = new LruCache<String, byte[]>(16 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, byte[] value) {
            return value.length;
        }
    };
    private final Map<String, Bitmap> bases = new HashMap<>();

    Themes(App app) {
        this.app = app;
        assets = app.getAssets();
    }

    private synchronized Set<String> assetDir(String dir) {
        Set<String> s = assetDirs.get(dir);
        if (s == null) {
            s = new HashSet<>();
            try {
                String[] names = assets.list(dir);
                if (names != null) s.addAll(Arrays.asList(names));
            } catch (IOException ignored) {
            }
            assetDirs.put(dir, s);
        }
        return s;
    }

    private boolean assetExists(String path) {
        int s = path.lastIndexOf('/');
        return assetDir(path.substring(0, s)).contains(path.substring(s + 1));
    }

    private List<String> assetList(String dir) {
        List<String> out = new ArrayList<>();
        for (String n : assetDir(dir)) if (n.contains(".")) out.add(n);
        return out;
    }

    // ---------- discovery ----------

    synchronized List<Theme> all() {
        long now = System.currentTimeMillis();
        if (cache != null && now - cacheAt < 15000) return cache;
        List<Theme> out = new ArrayList<>();
        try (InputStream in = assets.open("themes/" + BUILTIN + "/theme.json")) {
            out.add(new Theme(BUILTIN, "themes/" + BUILTIN, null, new JSONObject(new String(Util.readAll(in), "UTF-8")), 1));
        } catch (Exception e) {
            Log.e(App.TAG, "built-in theme missing", e);
        }
        scan(OWN, "cw:", out);
        scan(COCOON, "cocoon:", out);
        out.add(new Theme(CLASSIC, null, null, CLASSIC_JSON, 1));
        cache = out;
        cacheAt = now;
        return out;
    }

    private void scan(File root, String prefix, List<Theme> out) {
        File[] dirs = root.listFiles();
        if (dirs == null) return;
        Arrays.sort(dirs);
        for (File d : dirs) {
            // Cocoon's copy of Crosswave is the theme built in here.
            if (!d.isDirectory() || prefix.equals("cocoon:") && d.getName().equals("crosswave")) continue;
            File tj = new File(d, "theme.json");
            JSONObject j = tj.isFile() ? Util.readJson(tj) : null;
            if (j == null) continue;
            out.add(new Theme(prefix + d.getName(), null, d, j, tj.lastModified()));
        }
    }

    Theme byId(String id) {
        for (Theme t : all()) if (t.id.equals(id)) return t;
        return null;
    }

    Theme current() {
        Theme t = byId(app.store.str("theme"));
        return t != null ? t : byId(BUILTIN);
    }

    JSONArray list() {
        JSONArray arr = new JSONArray();
        for (Theme t : all()) {
            String preview = t.find("preview", IMG);
            JSONObject w = wallpapers(t);
            String url = preview != null ? t.url(preview) : "image".equals(w.optString("mainType")) ? w.optString("main")
                    : "/img/themeprev?id=" + Util.enc(t.id) + "&v=" + t.stamp;
            if (t.dir == null && t.asset == null) url = "";
            arr.put(Util.obj("id", t.id, "name", t.name(), "author", t.json.optString("author"),
                    "description", t.json.optString("description"), "source",
                    t.asset != null || t.dir == null ? "built-in" : t.id.startsWith("cocoon:") ? "Cocoon" : "Crosswave",
                    "preview", url, "previewType", "image",
                    "accent", Colors.css(t.json.optJSONObject("color_scheme"), "accent_gradient_start", "#1AA7FF")));
        }
        return arr;
    }

    private JSONObject wallpapers(Theme t) {
        JSONObject o = new JSONObject();
        for (String[] k : new String[][]{{"main", "wallpaper_main", "main"}, {"external", "wallpaper_external", "external"}}) {
            String name = t.json.optString(k[1], k[2]);
            String rel = t.find("wallpapers/" + name, WALL);
            if (rel == null) rel = t.find(name, WALL);
            if (rel == null) continue;
            Util.put(o, k[0], t.url(rel));
            String e = Util.ext(rel);
            Util.put(o, k[0] + "Type", e.equals("mp4") || e.equals("webm") || e.equals("mov") || e.equals("mkv") ? "video" : "image");
        }
        return o;
    }

    /** A theme's pictures for each menu category, in dir/<key>/ like CrossBar's own sets: {key: [url]}. */
    private JSONObject categoryWalls(Theme t, String dir) {
        JSONObject o = new JSONObject();
        for (String key : WALL_KEYS) {
            JSONArray a = new JSONArray();
            for (String rel : t.list(dir + "/" + key)) if (Util.isImage(rel) && !rel.toLowerCase(Locale.ROOT).endsWith(".gif")) a.put(t.url(rel));
            if (a.length() > 0) Util.put(o, key, a);
        }
        return o;
    }

    /** A folder a theme names for its pictures: under wallpapers/, which is all WallLayer may open. */
    private static boolean wallDir(String rel) {
        return rel.equals("wallpapers") || rel.startsWith("wallpapers/") && !rel.contains("..");
    }

    /** theme.json "wallpaper_sets" [{id, name, dir}]: whole sets of category pictures the user can swap between
     *  (Theme Settings › Theme Backgrounds). dir defaults to wallpapers, the set every theme has. */
    private JSONArray wallSets(Theme t) {
        JSONArray out = new JSONArray(), in = t.json.optJSONArray("wallpaper_sets");
        for (int i = 0; in != null && i < in.length(); i++) {
            JSONObject s = in.optJSONObject(i);
            String id = s == null ? "" : s.optString("id"), dir = s == null ? "" : s.optString("dir", "wallpapers");
            if (id.isEmpty() || !wallDir(dir)) continue;
            out.put(Util.obj("id", id, "name", s.optString("name", id), "walls", categoryWalls(t, dir)));
        }
        return out;
    }

    /** theme.json "live_wallpapers" [{id, name, file}]: videos under wallpapers/ that play behind every category when
     *  Theme Settings › Live Wallpaper picks one. */
    private JSONArray liveWalls(Theme t) {
        JSONArray out = new JSONArray(), in = t.json.optJSONArray("live_wallpapers");
        for (int i = 0; in != null && i < in.length(); i++) {
            JSONObject l = in.optJSONObject(i);
            String id = l == null ? "" : l.optString("id"), rel = l == null ? "" : l.optString("file");
            if (id.isEmpty() || !wallDir(rel) || !WallLayer.isVideo(rel) || !t.has(rel)) continue;
            out.put(Util.obj("id", id, "name", l.optString("name", id), "url", t.url(rel)));
        }
        return out;
    }

    /** Everything the pages need to draw a theme, with file URLs. */
    JSONObject resolved(Theme t) {
        JSONObject j = t.json;
        JSONObject o = Util.obj("id", t.id, "name", t.name(), "author", j.optString("author"),
                "description", j.optString("description"), "credits", j.optString("credits"),
                "mode", j.optString("theme_mode", "OLED").toUpperCase(Locale.ROOT), "stamp", t.stamp,
                "builtIn", t.asset != null || t.dir == null, "classic", j.optBoolean("classic"));
        Util.put(o, "colors", Colors.scheme(j.optJSONObject("color_scheme")));
        JSONObject settings = j.optJSONObject("settings");
        Util.put(o, "settings", settings == null ? new JSONObject() : settings);
        Util.put(o, "wall", wallpapers(t));
        Util.put(o, "walls", categoryWalls(t, "wallpapers"));
        Util.put(o, "wallSets", wallSets(t));
        Util.put(o, "lives", liveWalls(t));
        // theme.json "wave" (Crosswave's own key; Cocoon ignores it): the moving light the theme draws over its
        // pictures, "ribbon" (CrossBar's) or "vibranium".
        Util.put(o, "wave", j.optString("wave", ""));
        Util.put(o, "fonts", fonts(t));
        JSONObject folder = new JSONObject(), heroes = new JSONObject(), icons = new JSONObject(), smart = new JSONObject();
        for (String f : FOLDERS) {
            String a = t.find("folder_art/" + f, IMG);
            if (a != null) Util.put(folder, f, t.url(a));
            String h = t.find("folder_art/" + f + "-hero", IMG);
            if (h != null) Util.put(heroes, f, t.url(h));
        }
        for (String n : t.list("icons")) {
            String b = Util.baseName(n.substring(6));
            if (Util.isImage(n)) Util.put(icons, b, t.url(n));
        }
        for (String p : PLATFORMS) smartArt(t, "smart_folders/by_platform/" + p, p, smart);
        smartArt(t, "smart_folders/emulators", "emulators", smart);
        Util.put(o, "folderArt", folder);
        Util.put(o, "heroes", heroes);
        Util.put(o, "icons", icons);
        Util.put(o, "smart", smart);
        JSONObject overlays = new JSONObject();
        for (String p : PLATFORMS) {
            String ov = t.find("icon_overlays/" + p + "/overlay", IMG), mask = t.find("icon_overlays/" + p + "/mask", IMG);
            if (ov != null && mask != null) Util.put(overlays, p, Util.obj("overlay", t.url(ov), "mask", t.url(mask)));
        }
        Util.put(o, "overlays", overlays);
        JSONObject sounds = new JSONObject();
        for (String s : SOUNDS) {
            String rel = t.find("sounds/" + s, AUDIO);
            if (rel != null) Util.put(sounds, s, t.url(rel));
        }
        Util.put(o, "sounds", sounds);
        JSONArray music = new JSONArray();
        for (String rel : musicFiles(t)) music.put(t.url(rel));
        Util.put(o, "music", music);
        Util.put(o, "musicMode", j.optString("music_playback_mode", "IN ORDER"));
        Util.put(o, "musicVolume", j.optDouble("music_volume", 0.32));
        Util.put(o, "sfxVolume", j.optDouble("sfx_volume", 0.55));
        JSONArray lights = j.optJSONArray("lights");
        if (lights == null) {
            JSONObject cs = j.optJSONObject("color_scheme");
            lights = new JSONArray().put(Colors.css(cs, "accent_gradient_start", "#1AA7FF"))
                    .put(Colors.css(cs, "accent_gradient_end", "#7CDBFF"));
        }
        Util.put(o, "lights", lights);
        return o;
    }

    private void smartArt(Theme t, String rel, String key, JSONObject out) {
        String icon = t.find(rel + "/icon", IMG), hero = t.find(rel + "/hero", IMG), logo = t.find(rel + "/logo", IMG);
        if (icon == null && hero == null) return;
        JSONObject s = new JSONObject();
        if (icon != null) Util.put(s, "icon", t.url(icon));
        if (hero != null) Util.put(s, "hero", t.url(hero));
        if (logo != null) Util.put(s, "logo", t.url(logo));
        Util.put(out, key, s);
    }

    /** A still of a theme whose wallpaper is a video (or a GIF), for the theme picker; cached in the app's files. */
    byte[] previewFrame(String id) {
        Theme t = byId(id);
        if (t == null || t.asset != null) return null;
        File cache = new File(app.getFilesDir(), "previews/" + Util.sha1(t.id + "@" + t.stamp) + ".jpg");
        if (cache.isFile()) {
            try (InputStream in = new FileInputStream(cache)) {
                return Util.readAll(in);
            } catch (IOException ignored) {
            }
        }
        Bitmap frame = null;
        for (String[] k : new String[][]{{"wallpaper_main", "main"}, {"wallpaper_external", "external"}}) {
            String rel = t.find("wallpapers/" + t.json.optString(k[0], k[1]), WALL);
            File f = rel == null ? null : t.file(rel);
            if (f == null) continue;
            if (Util.isImage(f.getName())) {
                frame = BitmapFactory.decodeFile(f.getPath());
            } else {
                android.media.MediaMetadataRetriever mr = new android.media.MediaMetadataRetriever();
                try {
                    mr.setDataSource(f.getPath());
                    frame = mr.getFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                } catch (Exception e) {
                    Log.w(App.TAG, "no frame from " + f.getName() + ": " + e);
                } finally {
                    try {
                        mr.release();
                    } catch (Exception ignored) {
                    }
                }
            }
            if (frame != null) break;
        }
        if (frame == null) return null;
        int w = Math.min(960, frame.getWidth());
        Bitmap small = Bitmap.createScaledBitmap(frame, w, Math.max(1, Math.round(frame.getHeight() * (w / (float) frame.getWidth()))), true);
        byte[] out = Util.jpeg(small, 86);
        Util.writeBytes(cache, out);
        return out;
    }

    /** The theme's background music in its playlist order (names compared without case), then any other tracks. */
    List<String> musicFiles(Theme t) {
        List<String> files = new ArrayList<>();
        for (String rel : t.list("music")) {
            String e = "." + Util.ext(rel);
            for (String a : AUDIO) if (a.equals(e)) files.add(rel);
        }
        List<String> out = new ArrayList<>();
        String pl = t.json.optString("music_playlist");
        if (!pl.isEmpty()) {
            for (String want : pl.split("\\|\\|")) {
                String w = Util.baseName(new File(want.trim()).getName()).toLowerCase(Locale.ROOT);
                for (String f : files) {
                    if (!out.contains(f) && Util.baseName(new File(f).getName()).toLowerCase(Locale.ROOT).equals(w)) out.add(f);
                }
            }
        }
        for (String f : files) if (!out.contains(f)) out.add(f);
        return out;
    }

    /**
     * theme.json "fonts" (Crosswave's own key; Cocoon ignores it): [{file, unicode_range, weight}], up to four, as
     * file URLs for the pages' @font-face rules. All of them make one family, so a display face can take part of
     * the characters (say the capitals, "U+0041-005A") while a text face takes the rest.
     */
    private JSONArray fonts(Theme t) {
        JSONArray out = new JSONArray(), in = t.json.optJSONArray("fonts");
        for (int i = 0; in != null && i < in.length() && out.length() < 4; i++) {
            JSONObject f = in.optJSONObject(i);
            String rel = f == null ? null : t.find(f.optString("file"), FONT);
            if (rel == null || rel.contains("..")) continue;
            JSONObject o = Util.obj("url", t.url(rel));
            String range = f.optString("unicode_range"), weight = f.optString("weight");
            if (range.matches("[Uu+0-9A-Fa-f?, -]{1,200}")) Util.put(o, "range", range);
            if (weight.matches("[0-9 ]{1,9}")) Util.put(o, "weight", weight);
            out.put(o);
        }
        return out;
    }

    /** A theme's wallpaper file for WallLayer, or null when the theme ships inside the app or the file is missing.
     *  Videos and GIFs may live under wallpapers/ or as a single file at the theme root. */
    File wallFile(String id, String rel) {
        Theme t = byId(id);
        if (t == null || t.asset != null || rel == null || rel.contains("..") || rel.startsWith("/")) return null;
        if (!rel.startsWith("wallpapers/") && !rootMotion(rel)) return null;
        return t.file(rel);
    }

    /** A video or GIF named at the theme root. wallpapers() falls back to that when wallpapers/ has no match. */
    private static boolean rootMotion(String rel) {
        return rel.indexOf('/') < 0 && (WallLayer.isVideo(rel) || rel.toLowerCase(Locale.ROOT).endsWith(".gif"));
    }

    /** A theme file for the pages: /theme/file?id=&p= (byte ranges for video wallpapers). */
    LocalServer.Resp file(LocalServer.Req req, String id, String rel) throws IOException {
        Theme t = byId(id);
        if (t == null || rel == null || rel.isEmpty() || rel.contains("..") || rel.startsWith("/")) return LocalServer.Resp.text(404, "not found");
        String type = Util.mime(rel);
        LocalServer.Resp r;
        if (t.asset != null) {
            try (InputStream in = t.open(rel)) {
                r = LocalServer.Resp.bytes(200, type, Util.readAll(in));
            } catch (IOException e) {
                return LocalServer.Resp.text(404, "not found");
            }
        } else {
            File f = t.file(rel);
            if (f == null) return LocalServer.Resp.text(404, "not found");
            r = LocalServer.Resp.ranged(req, f.length(), type, offset -> {
                FileInputStream in = new FileInputStream(f);
                in.getChannel().position(offset);
                return in;
            });
        }
        r.header("Cache-Control", "max-age=86400");
        return r;
    }

    // ---------- orbs ----------

    /**
     * A system icon for a theme. key is "folder:game" (folder art), "plat:psp" (a platform's smart folder),
     * "smart:emulators", or "glyph:apps" (one of Crosswave's symbols). The theme's own picture wins; else
     * the symbol is drawn on the theme's empty orb. edged: see standOut.
     */
    byte[] orb(String themeId, String key, int size, boolean edged) {
        Theme t = themeId == null || themeId.isEmpty() ? current() : byId(themeId);
        if (t == null) t = current();
        int s = Math.max(64, Math.min(512, size));
        String ck = t.id + "@" + t.stamp + "|" + key + "|" + s + (edged ? "|e" : "");
        byte[] b = orbs.get(ck);
        if (b != null) return b;
        if (key.equals("base")) {
            b = Util.png(Bitmap.createScaledBitmap(base(t), s, s, true));
            orbs.put(ck, b);
            return b;
        }
        int c = key.indexOf(':');
        String kind = c > 0 ? key.substring(0, c) : "glyph", name = c > 0 ? key.substring(c + 1) : key;
        String art = null, glyph = name;
        switch (kind) {
            case "folder":
                art = t.find("folder_art/" + name, IMG);
                if (art == null) art = t.find("icons/" + name, IMG);
                break;
            case "plat":
                art = t.find("smart_folders/by_platform/" + name + "/icon", IMG);
                glyph = PLATFORM_GLYPH.containsKey(name) ? PLATFORM_GLYPH.get(name) : "game";
                break;
            case "smart":
                art = t.find("smart_folders/" + name + "/icon", IMG);
                glyph = PLATFORM_GLYPH.containsKey(name) ? PLATFORM_GLYPH.get(name) : name;
                break;
            default:
                art = t.find("icons/" + name, IMG);
                if (art == null) art = t.find("folder_art/" + name, IMG);
                break;
        }
        Bitmap out = null;
        if (art != null) {
            try (InputStream in = t.open(art)) {
                out = BitmapFactory.decodeStream(in);
            } catch (IOException ignored) {
            }
        }
        boolean own = out != null;
        if (!own) {
            Bitmap g = glyph(glyph);
            if (g == null) g = glyph("apps");
            out = compose(base(t), g);
        }
        out = Bitmap.createScaledBitmap(out, s, s, true);
        b = Util.png(edged && own ? standOut(out) : out);
        orbs.put(ck, b);
        return b;
    }

    /**
     * A theme's art with only dark parts can't be seen on a black wallpaper, and one with only light parts can't on a
     * white one. Such a picture gets a thin outline of the other kind. Art with both kinds stays as it is.
     */
    static Bitmap standOut(Bitmap art) {
        int n = 64, solid = 0, light = 0, dark = 0;
        int[] px = new int[n * n];
        Bitmap.createScaledBitmap(art, n, n, true).getPixels(px, 0, n, 0, 0, n, n);
        for (int p : px) {
            if (Color.alpha(p) < 160) continue;
            float l = Color.luminance(p);
            solid++;
            if (l > 0.1f) light++; // 3:1 on black
            if (l < 0.3f) dark++; // 3:1 on white
        }
        if (Math.min(light, dark) > solid / 16) return art;
        Bitmap out = Bitmap.createBitmap(art.getWidth(), art.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        outline(c, art.extractAlpha(), light < dark ? 0xfff4f1ff : Color.BLACK);
        c.drawBitmap(art, 0, 0, null);
        return out;
    }

    private static void outline(Canvas c, Bitmap mask, int color) {
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setColor(color);
        float r = c.getWidth() / 64f;
        for (int i = 0; i < 16; i++) {
            c.drawBitmap(mask, r * (float) Math.cos(i * Math.PI / 8), r * (float) Math.sin(i * Math.PI / 8), p);
        }
    }

    /** An app's themed icon: its own monochrome icon, else Crosswave's symbol for it, on the theme's orb. */
    byte[] appOrb(String themeId, String pkg, String cls, int size) {
        Theme t = themeId == null || themeId.isEmpty() ? current() : byId(themeId);
        if (t == null) t = current();
        int s = Math.max(64, Math.min(512, size));
        String ck = t.id + "@" + t.stamp + "|app:" + pkg + "/" + cls + "@" + app.apps.updated(pkg) + "|" + s;
        byte[] b = orbs.get(ck);
        if (b != null) return b;
        Bitmap g = app.apps.monochrome(pkg, cls);
        if (g == null && AppsRepo.GLYPHS.containsKey(pkg)) g = glyph(AppsRepo.GLYPHS.get(pkg));
        if (g == null) return null;
        b = Util.png(Bitmap.createScaledBitmap(compose(base(t), g), s, s, true));
        orbs.put(ck, b);
        return b;
    }

    private Bitmap glyph(String name) {
        if (name == null || !name.matches("[a-z0-9_]+")) return null;
        try (InputStream in = assets.open("www/glyphs/" + name + ".png")) {
            return BitmapFactory.decodeStream(in);
        } catch (IOException e) {
            return null;
        }
    }

    /** The theme's orb with no symbol: its orb.png, one lifted from its Crosswave-style icons, or one drawn in its colors. */
    synchronized Bitmap base(Theme t) {
        String key = t.id + "@" + t.stamp;
        Bitmap b = bases.get(key);
        if (b != null) return b;
        String own = t.find("orb", new String[]{".png", ".webp"});
        if (own != null) {
            try (InputStream in = t.open(own)) {
                b = BitmapFactory.decodeStream(in);
            } catch (IOException ignored) {
            }
        }
        if (b == null) {
            File cacheFile = new File(app.getFilesDir(), "orbs/" + Util.sha1(key) + ".png");
            if (cacheFile.isFile()) b = BitmapFactory.decodeFile(cacheFile.getPath());
            if (b == null) {
                b = lift(t);
                if (b != null) Util.writeBytes(cacheFile, Util.png(b));
            }
        }
        if (b == null) b = drawOrb(t.json.optJSONObject("color_scheme"));
        if (b.getWidth() != 512) b = Bitmap.createScaledBitmap(b, 512, 512, true);
        if (!b.isMutable() || b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
        bases.put(key, b);
        return b;
    }

    /**
     * Each pixel from the icons whose symbol (grown by its glow: www/glyphs/cover) is farthest away; the
     * middle, where every icon has a symbol, is filled from its surroundings. tools/make_glyphs.py does the
     * same for the built-in orb.
     */
    private Bitmap lift(Theme t) {
        int n = 512 * 512;
        float[] r = new float[n], g = new float[n], bl = new float[n], w = new float[n], seen = new float[n];
        int[] alpha = null;
        int used = 0;
        int[] px = new int[n], cv = new int[n];
        for (String name : ORB_ICONS) {
            String rel = t.find("icons/" + name, IMG);
            if (rel == null) continue;
            Bitmap ic, cover;
            try (InputStream in = t.open(rel); InputStream ci = assets.open("www/glyphs/cover/" + name + ".png")) {
                ic = BitmapFactory.decodeStream(in);
                cover = BitmapFactory.decodeStream(ci);
            } catch (IOException e) {
                continue;
            }
            if (ic == null || cover == null) continue;
            if (ic.getWidth() != 512 || ic.getHeight() != 512) ic = Bitmap.createScaledBitmap(ic, 512, 512, true);
            ic.getPixels(px, 0, 512, 0, 0, 512, 512);
            cover.getPixels(cv, 0, 512, 0, 0, 512, 512);
            if (alpha == null) {
                alpha = new int[n];
                for (int i = 0; i < n; i++) alpha[i] = px[i] >>> 24;
            }
            for (int i = 0; i < n; i++) {
                float c = (cv[i] & 0xff) / 255f;
                float k = 1 - c;
                k *= k;
                k *= k;
                k *= k;
                k += 1e-9f;
                int p = px[i];
                r[i] += k * ((p >> 16) & 0xff);
                g[i] += k * ((p >> 8) & 0xff);
                bl[i] += k * (p & 0xff);
                w[i] += k;
                if (k > seen[i]) seen[i] = k;
            }
            used++;
        }
        if (used < 8) return null;
        float[] clear = new float[n];
        for (int i = 0; i < n; i++) {
            r[i] /= w[i];
            g[i] /= w[i];
            bl[i] /= w[i];
            clear[i] = Math.max(0, Math.min(1, (seen[i] - 0.35f) / 0.5f));
        }
        for (int radius : new int[]{6, 14, 30}) {
            float[] den = blur(clear, radius);
            float[] fr = blur(mul(r, clear), radius), fg = blur(mul(g, clear), radius), fb = blur(mul(bl, clear), radius);
            for (int i = 0; i < n; i++) {
                if (clear[i] >= 0.98f || den[i] <= 0.05f) continue;
                float tt = 1 - clear[i];
                r[i] = r[i] * (1 - tt) + fr[i] / den[i] * tt;
                g[i] = g[i] * (1 - tt) + fg[i] / den[i] * tt;
                bl[i] = bl[i] * (1 - tt) + fb[i] / den[i] * tt;
                clear[i] = Math.max(clear[i], Math.min(1, den[i] * 2));
            }
        }
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = (alpha[i] << 24) | (clamp(r[i]) << 16) | (clamp(g[i]) << 8) | clamp(bl[i]);
        }
        return Bitmap.createBitmap(out, 512, 512, Bitmap.Config.ARGB_8888);
    }

    private static int clamp(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }

    private static float[] mul(float[] a, float[] b) {
        float[] o = new float[a.length];
        for (int i = 0; i < a.length; i++) o[i] = a[i] * b[i];
        return o;
    }

    /** Three box blurs, about a Gaussian of the given size. */
    private static float[] blur(float[] src, int radius) {
        int r = Math.max(1, Math.round(radius * 0.9f));
        float[] a = src.clone(), b = new float[src.length];
        for (int pass = 0; pass < 3; pass++) {
            box(a, b, r, true);
            box(b, a, r, false);
        }
        return a;
    }

    private static void box(float[] in, float[] out, int r, boolean horizontal) {
        int w = 512, h = 512;
        float scale = 1f / (2 * r + 1);
        for (int line = 0; line < (horizontal ? h : w); line++) {
            float acc = 0;
            for (int k = -r; k <= r; k++) acc += at(in, line, k, horizontal);
            for (int x = 0; x < (horizontal ? w : h); x++) {
                int idx = horizontal ? line * w + x : x * w + line;
                out[idx] = acc * scale;
                acc += at(in, line, x + r + 1, horizontal) - at(in, line, x - r, horizontal);
            }
        }
    }

    private static float at(float[] a, int line, int i, boolean horizontal) {
        i = Math.max(0, Math.min(511, i));
        return horizontal ? a[line * 512 + i] : a[i * 512 + line];
    }

    /** A glass orb in the theme's accent colors, for themes with no orb art of their own. */
    static Bitmap drawOrb(JSONObject cs) {
        int accent = Colors.parse(Colors.css(cs, "accent_gradient_start", "#1AA7FF"));
        int accent2 = Colors.parse(Colors.css(cs, "accent_gradient_end", "#7CDBFF"));
        int rim = Colors.parse(Colors.css(cs, "tile_border", "#66D7EEFF"));
        Bitmap b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float cx = 255.5f, cy = 255f, R = 198f;
        int deep = Colors.mix(accent, Color.BLACK, 0.28f), mid = Colors.mix(accent, Color.WHITE, 0.3f),
                edge = Colors.mix(Color.WHITE, accent2, 0.18f);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setColor(Colors.withAlpha(Colors.mix(accent2, Color.WHITE, 0.4f), 0x80));
        glow.setMaskFilter(new BlurMaskFilter(7, BlurMaskFilter.Blur.OUTER));
        c.drawCircle(cx, cy, R, glow);
        Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        body.setShader(new RadialGradient(cx, cy + 16, R * 1.04f, new int[]{deep, deep, mid, edge},
                new float[]{0f, 0.3f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, R, body);
        Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        shine.setShader(new LinearGradient(0, cy - R, 0, cy - R * 0.35f, Colors.withAlpha(Color.WHITE, 0xb8),
                Colors.withAlpha(Color.WHITE, 0), Shader.TileMode.CLAMP));
        c.save();
        c.rotate(-32, cx - 92, cy - 120);
        c.drawOval(new RectF(cx - 170, cy - 168, cx - 20, cy - 104), shine);
        c.restore();
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3.2f);
        ring.setColor(Colors.withAlpha(Colors.mix(rim, Color.WHITE, 0.35f), 0xe6));
        c.drawCircle(cx, cy, R - 1.6f, ring);
        return b;
    }

    /** The empty orb, a soft shadow and the white symbol (as tools/make_glyphs.py's preview). */
    static Bitmap compose(Bitmap base, Bitmap glyph) {
        Bitmap out = base.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(out);
        Bitmap mask = glyph.extractAlpha();
        Paint blur = new Paint();
        blur.setMaskFilter(new BlurMaskFilter(5, BlurMaskFilter.Blur.NORMAL));
        int[] off = new int[2];
        Bitmap shadow = mask.extractAlpha(blur, off);
        Paint sp = new Paint(Paint.FILTER_BITMAP_FLAG);
        sp.setColor(Color.argb(97, 6, 18, 60));
        c.drawBitmap(shadow, off[0], off[1] + 3, sp);
        // A pale orb is too light for a white symbol.
        if (Color.luminance(base.getPixel(base.getWidth() / 2, base.getHeight() / 2)) > 0.3f) outline(c, mask, 0xff0b1220);
        Paint wp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        wp.setColor(Color.WHITE);
        c.drawBitmap(mask, 0, 0, wp);
        return out;
    }

    /** Cocoon color values: #RRGGBB, #AARRGGBB or rgba(r,g,b,a). */
    static final class Colors {
        static final JSONObject DEFAULTS = Util.obj(
                "background_gradient_start", "#000000", "background_gradient_end", "#02060C",
                "card_gradient_start", "#CC0B1520", "card_gradient_end", "#E6071018",
                "text_primary", "#F5F8FC", "text_secondary", "#A9BFD2", "icon_tint", "#E8F4FF",
                "tile_background", "#14FFFFFF", "tile_border", "#66D7EEFF",
                "toggle_off_gradient_start", "#1A2430", "toggle_off_gradient_end", "#121820",
                "toggle_thumb_gradient_start", "#F4FBFF", "toggle_thumb_gradient_end", "#D5E8F6",
                "drop_shadow", "#80000000", "inner_shadow_light", "#40FFFFFF", "inner_shadow_dark", "#80000000",
                "success", "#3DDC97", "warning", "#F0C14A", "divider", "#33485C6A",
                "accent_gradient_start", "#1AA7FF", "accent_gradient_end", "#7CDBFF", "accent_glow", "#661AA7FF",
                "selection_gradient_start", "#E8F7FF", "selection_gradient_end", "#3EC4FF");

        /** The theme's 24 colors as CSS rgba(), Crosswave's where it has none. */
        static JSONObject scheme(JSONObject cs) {
            JSONObject out = new JSONObject();
            for (Iterator<String> it = DEFAULTS.keys(); it.hasNext(); ) {
                String k = it.next();
                Util.put(out, k, rgba(parse(css(cs, k, DEFAULTS.optString(k)))));
            }
            if (cs != null && !cs.has("selection_gradient_start") && cs.has("accent_gradient_start")) {
                // Store themes have no selection colors; Cocoon's highlight then follows the accent.
                Util.put(out, "selection_gradient_start", rgba(Colors.mix(parse(css(cs, "accent_gradient_start", "#FFFFFF")), Color.WHITE, 0.55f)));
                Util.put(out, "selection_gradient_end", rgba(parse(css(cs, "accent_gradient_end", "#3EC4FF"))));
            }
            return out;
        }

        static String css(JSONObject cs, String k, String def) {
            String v = cs == null ? "" : cs.optString(k).trim();
            return v.isEmpty() ? def : v;
        }

        static int parse(String s) {
            try {
                s = s.trim();
                if (s.startsWith("rgba(") || s.startsWith("rgb(")) {
                    String[] p = s.substring(s.indexOf('(') + 1, s.indexOf(')')).split(",");
                    int a = p.length > 3 ? Math.round(Float.parseFloat(p[3].trim()) * 255) : 255;
                    return Color.argb(a, Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()));
                }
                if (s.startsWith("#") && s.length() == 4) {
                    s = "#" + s.charAt(1) + s.charAt(1) + s.charAt(2) + s.charAt(2) + s.charAt(3) + s.charAt(3);
                }
                return Color.parseColor(s);
            } catch (Exception e) {
                return Color.WHITE;
            }
        }

        static String rgba(int c) {
            return "rgba(" + Color.red(c) + "," + Color.green(c) + "," + Color.blue(c) + ","
                    + String.format(Locale.ROOT, "%.3f", Color.alpha(c) / 255f) + ")";
        }

        static int mix(int a, int b, float t) {
            return Color.argb(255, Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                    Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                    Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
        }

        static int withAlpha(int c, int a) {
            return (c & 0x00ffffff) | (a << 24);
        }
    }
}
