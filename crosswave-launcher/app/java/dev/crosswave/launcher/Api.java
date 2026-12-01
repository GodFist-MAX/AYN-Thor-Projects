package dev.crosswave.launcher;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Set;
import java.util.TreeSet;

import dev.crosswave.launcher.LocalServer.Req;
import dev.crosswave.launcher.LocalServer.Resp;

/** JSON and image routes for the two pages. */
final class Api {
    private final App app;

    Api(App app) {
        this.app = app;
    }

    Resp handle(Req r) throws Exception {
        switch (r.path) {
            case "/api/home": return Resp.json(home());
            case "/api/status": return Resp.json(status());
            case "/api/theme": return Resp.json(app.themes.resolved(app.themes.current()));
            case "/api/themes": return Resp.json(app.themes.list());
            case "/api/games": return Resp.json(games());
            case "/api/rescan":
                app.games.scan(true);
                return Resp.json(games());
            case "/api/notifs": return Resp.json(Util.obj("list", NotifListener.list(), "feed", NotifListener.feed(),
                    "counts", NotifListener.counts(), "granted", NotifListener.granted(app)));
            case "/api/notifapps": return Resp.json(notifApps());
            case "/api/quick": return Resp.json(app.quick.state());
            case "/api/nowplaying": return Resp.json(NotifListener.nowPlaying(app));
            case "/api/gameinfo": return Resp.json(gameInfo(r));
            case "/api/playlog": return Resp.json(PlayLog.ranking(app));
            case "/api/shots": return Resp.json(PlayLog.screenshots(app));
            case "/api/shortcuts": return Resp.json(app.apps.shortcuts(r.q("pkg")));
            case "/api/settings":
                if ("POST".equals(r.method)) {
                    app.store.update(new JSONObject(r.bodyText()));
                    app.settingsChanged();
                }
                return Resp.json(app.store.settings());
            case "/api/log": {
                String msg = r.bodyText();
                Log.i(App.TAG, "ui: " + msg);
                CoroBugs.scriptError(app, msg);
                return Resp.text(200, "ok");
            }
            case "/theme/file": return app.themes.file(r, r.q("id"), r.q("p"));
            case "/img/app": {
                // Versioned URLs (&v=lastUpdateTime) change with each update and can be kept; bare ones mustn't be.
                Resp res = image(app.apps.icon(r.q("pkg"), r.q("cls")), "image/png");
                if (r.q("v").isEmpty()) res.header("Cache-Control", "no-cache");
                return res;
            }
            case "/img/orb": return image(app.themes.orb(r.q("t"), r.q("k"), parseInt(r.q("s"), 256)), "image/png");
            case "/img/apporb": {
                byte[] b = app.themes.appOrb(r.q("t"), r.q("pkg"), r.q("cls"), parseInt(r.q("s"), 256));
                // No themed version: the app's own icon, so an <img> never breaks.
                return image(b != null ? b : app.apps.icon(r.q("pkg"), r.q("cls")), "image/png");
            }
            case "/img/themeprev": return image(app.themes.previewFrame(r.q("id")), "image/jpeg");
            case "/img/shortcut": return image(app.apps.shortcutIcon(r.q("pkg"), r.q("id")), "image/png");
            case "/img/notif": {
                Bitmap b = NotifListener.icon(r.q("key"));
                return b == null ? Resp.text(404, "none") : image(Util.png(b), "image/png");
            }
            case "/img/np": {
                Bitmap b = NotifListener.art(app);
                Resp res = b == null ? Resp.text(404, "no art") : Resp.bytes(200, "image/png", Util.png(b));
                res.header("Cache-Control", "no-store");
                return res;
            }
            case "/img/file": return imageFile(r);
            case "/img/shot": return shot(r);
            default: return Resp.text(404, "not found");
        }
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return def;
        }
    }

    private static Resp image(byte[] b, String type) {
        if (b == null) return Resp.text(404, "no image");
        Resp r = Resp.bytes(200, type, b);
        r.header("Cache-Control", "max-age=3600");
        return r;
    }

    private JSONObject home() {
        JSONObject o = new JSONObject();
        Util.put(o, "settings", app.store.settings());
        Util.put(o, "apps", app.apps.json());
        Util.put(o, "platforms", Platforms.json(app));
        Util.put(o, "games", games());
        Util.put(o, "history", app.store.history());
        Util.put(o, "theme", app.themes.resolved(app.themes.current()));
        Util.put(o, "badges", NotifListener.counts());
        Util.put(o, "perms", perms());
        String version = "";
        try {
            version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        Util.put(o, "device", Util.obj("model", Build.MODEL, "android", Build.VERSION.RELEASE, "version", version,
                "dualScreen", Screens.bottom(app) != null, "joystickLights", Lights.supported(),
                "thorSettings", Quick.has(app, "com.odin.settings")));
        return o;
    }

    private JSONArray games() {
        JSONArray arr = new JSONArray();
        for (JSONObject g : app.games.list()) {
            JSONObject c = Util.copy(g);
            c.remove("path");
            JSONObject art = g.optJSONObject("art");
            JSONObject urls = new JSONObject();
            if (art != null) {
                for (Iterator<String> it = art.keys(); it.hasNext(); ) {
                    String k = it.next();
                    Util.put(urls, k, Util.fileUrl(art.optString(k)));
                }
            }
            Util.put(c, "art", urls);
            arr.put(c);
        }
        return arr;
    }

    private JSONObject status() {
        JSONObject o = app.quick.state();
        Intent bat = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat != null) {
            int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int st = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            Util.put(o, "battery", scale > 0 ? level * 100 / scale : level);
            Util.put(o, "charging", st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL);
        }
        Util.put(o, "time", System.currentTimeMillis());
        Util.put(o, "notifs", NotifListener.count());
        Util.put(o, "np", NotifListener.nowPlaying(app));
        return o;
    }

    /** Apps for Settings › Notifications: social and network apps that are installed, and anything that posted. */
    private JSONArray notifApps() {
        Set<String> pkgs = new TreeSet<>(NotifListener.posters());
        JSONArray apps = app.apps.json();
        for (int i = 0; i < apps.length(); i++) {
            JSONObject a = apps.optJSONObject(i);
            String k = a.optString("kind");
            if (k.equals("social") || k.equals("network") || k.equals("video") || k.equals("music")
                    || NotifListener.SOCIAL.contains(a.optString("pkg"))) pkgs.add(a.optString("pkg"));
        }
        JSONArray out = new JSONArray();
        for (String p : pkgs) {
            if (p.equals(app.getPackageName())) continue;
            out.put(Util.obj("pkg", p, "label", app.apps.label(p), "allowed", app.store.notifAllowed(p),
                    "social", NotifListener.SOCIAL.contains(p) || "social".equals(app.apps.kind(p)), "updated", app.apps.updated(p)));
        }
        return out;
    }

    private JSONObject gameInfo(Req r) {
        String id = r.q("id");
        if (!id.isEmpty()) {
            JSONObject g = app.games.byId(id);
            return g == null ? new JSONObject() : app.gameInfo.forGame(g);
        }
        return app.gameInfo.forApp(r.q("app"), r.q("title"));
    }

    JSONObject perms() {
        boolean photos = app.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
        return Util.obj("allFiles", Environment.isExternalStorageManager(), "photos", photos, "shizuku", Shell.state(app),
                "listener", NotifListener.granted(app), "home", isDefaultHome(app),
                "shortcuts", app.apps.shortcutsAvailable(), "usage", app.apps.usageAllowed(),
                "write", Settings.System.canWrite(app), "bottomScreen", Screens.bottomEnabled(app));
    }

    static boolean isDefaultHome(Context c) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = c.getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null && ri.activityInfo != null && c.getPackageName().equals(ri.activityInfo.packageName);
    }

    /** Game art and other pictures on shared storage or in the app's files, at the width the page draws them. */
    private Resp imageFile(Req r) throws IOException {
        File f = new File(r.q("p"));
        String canon = f.getCanonicalPath();
        String sd = Environment.getExternalStorageDirectory().getCanonicalPath();
        String files = app.getFilesDir().getCanonicalPath();
        if (!(canon.startsWith(sd + "/") || canon.startsWith(files + "/"))) return Resp.text(403, "forbidden");
        File cf = new File(canon);
        if (!Util.isImage(canon) || !cf.isFile()) return Resp.text(404, "not found");
        int w = parseInt(r.q("w"), 0);
        if (w > 0) {
            byte[] s = scaled(cf, w);
            if (s != null) return image(s, "image/jpeg");
        }
        Resp res = Resp.file(cf, Util.mime(canon));
        res.header("Cache-Control", "max-age=3600");
        return res;
    }

    private byte[] scaled(File f, int w) {
        File dir = new File(app.getCacheDir(), "scaled");
        File c = new File(dir, Util.sha1(f.getAbsolutePath() + f.lastModified() + "@" + w) + ".jpg");
        if (c.isFile()) {
            try (InputStream in = new FileInputStream(c)) {
                return Util.readAll(in);
            } catch (IOException ignored) {
            }
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outWidth <= w) return null;
        int sample = 1;
        while (o.outWidth / (sample * 2) >= w) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), d);
        if (b == null || b.hasAlpha()) return null;
        if (b.getWidth() > w) b = Bitmap.createScaledBitmap(b, w, Math.max(1, Math.round(b.getHeight() * (w / (float) b.getWidth()))), true);
        byte[] out = Util.jpeg(b, 88);
        Util.writeBytes(c, out);
        return out;
    }

    /** A screenshot: a thumbnail at s px, or the whole picture. */
    private Resp shot(Req r) {
        long id;
        try {
            id = Long.parseLong(r.q("id"));
        } catch (NumberFormatException e) {
            return Resp.text(400, "bad id");
        }
        int s = parseInt(r.q("s"), 0);
        try {
            if (s > 0) {
                Bitmap b = app.getContentResolver().loadThumbnail(PlayLog.shotUri(id), new Size(s, s), null);
                return image(Util.jpeg(b, 85), "image/jpeg");
            }
            try (InputStream in = app.getContentResolver().openInputStream(PlayLog.shotUri(id))) {
                if (in == null) return Resp.text(404, "not found");
                return image(Util.readAll(in), "image/png");
            }
        } catch (Exception e) {
            return Resp.text(404, "not found");
        }
    }
}
