package dev.crosswave.launcher;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** .lkd files the user imported. Nothing here is shipped inside the app. */
final class LkdLibrary {
    private static final int MAX_BYTES = 48 * 1024 * 1024;

    private LkdLibrary() {
    }

    static File dir(Context c) {
        File ext = new File(Store.EXT_DIR, "lkd");
        if (ext.isDirectory() || ext.mkdirs()) return ext;
        File priv = c.getExternalFilesDir("lkd");
        if (priv != null && (priv.isDirectory() || priv.mkdirs())) return priv;
        File local = new File(c.getFilesDir(), "lkd");
        local.mkdirs();
        return local;
    }

    static List<File> list(Context c) {
        List<File> out = new ArrayList<>();
        File[] dirs = new File[]{new File(Store.EXT_DIR, "lkd"), c.getExternalFilesDir("lkd"), new File(c.getFilesDir(), "lkd")};
        for (File d : dirs) {
            File[] files = d == null ? null : d.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (!f.isFile() || !f.getName().toLowerCase(Locale.ROOT).endsWith(".lkd")) continue;
                boolean seen = false;
                for (File have : out) if (have.getName().equals(f.getName())) seen = true;
                if (!seen) out.add(f);
            }
        }
        Collections.sort(out, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return out;
    }

    /** A file name from the picker, never a path. preview is the desktop preview's sample, not storage. */
    static File find(Context c, String id) {
        if (id == null || id.isEmpty() || "off".equals(id) || "preview".equals(id)) return null;
        if (id.indexOf('/') >= 0 || id.indexOf('\\') >= 0 || id.contains("..")) return null;
        if (!id.toLowerCase(Locale.ROOT).endsWith(".lkd")) return null;
        for (File f : list(c)) if (f.getName().equals(id)) return f;
        return null;
    }

    static File importStream(Context c, InputStream in, String suggested) throws IOException {
        File dest = unique(dir(c), safeName(suggested));
        File tmp = new File(dest.getParentFile(), dest.getName() + ".part");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384];
                int n, total = 0;
                while ((n = in.read(buf)) >= 0) {
                    total += n;
                    if (total > MAX_BYTES) throw new IOException("file is larger than 48 MB");
                    out.write(buf, 0, n);
                }
            }
            LkdFile.decode(read(tmp));
            if (!tmp.renameTo(dest)) throw new IOException("could not save the animation");
            return dest;
        } catch (IOException e) {
            tmp.delete();
            if ("file is larger than 48 MB".equals(e.getMessage()) || "could not save the animation".equals(e.getMessage())) throw e;
            throw new IOException("that file is not an .lkd animation");
        }
    }

    static File importUrl(Context c, String raw) throws IOException {
        Uri uri = Uri.parse(raw == null ? "" : raw.trim());
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme)) throw new IOException("use an https link");
        HttpURLConnection conn = (HttpURLConnection) new URL(uri.toString()).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "Crosswave");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException("the link returned " + code);
            if (conn.getURL() == null || !"https".equalsIgnoreCase(conn.getURL().getProtocol())) {
                throw new IOException("use an https link");
            }
            String name = uri.getLastPathSegment();
            try (InputStream in = conn.getInputStream()) {
                return importStream(c, in, name);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] read(File f) throws IOException {
        byte[] data = new byte[(int) f.length()];
        try (InputStream in = new java.io.FileInputStream(f)) {
            int got = 0;
            while (got < data.length) {
                int n = in.read(data, got, data.length - got);
                if (n < 0) break;
                got += n;
            }
            if (got != data.length) throw new IOException("short read");
        }
        return data;
    }

    private static String safeName(String suggested) {
        String base = suggested == null ? "" : suggested;
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (base.isEmpty() || ".".equals(base) || "..".equals(base)) base = "animation";
        if (!base.toLowerCase(Locale.ROOT).endsWith(".lkd")) base = base + ".lkd";
        if (base.length() > 80) base = base.substring(base.length() - 80);
        return base;
    }

    private static File unique(File folder, String name) {
        File f = new File(folder, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; i < 1000; i++) {
            File next = new File(folder, stem + "-" + i + ext);
            if (!next.exists()) return next;
        }
        return new File(folder, stem + "-" + System.currentTimeMillis() + ext);
    }
}
