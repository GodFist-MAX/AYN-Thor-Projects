package dev.crosswave.launcher;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;

import dev.crosswave.launcher.cast.CastSession;
import dev.crosswave.launcher.cast.MediaServer;
import dev.crosswave.launcher.cast.MkvSubs;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What a TV gets for one library video, served from the Thor while it plays: the file (with byte ranges, so the TV
 * can seek), its text subtitle tracks as WebVTT, and its thumbnail. The TV plays the file's first sound track.
 */
final class VideoCast {
    static final class Built {
        final CastSession.Media media = new CastSession.Media();
        /** The addresses serving it, freed when the next video replaces it. */
        final List<String> urls = new ArrayList<>();
        /** The subtitle tracks the TV has, by label, and their Subs.Track keys. */
        final List<String> trackNames = new ArrayList<>(), trackKeys = new ArrayList<>();
        Bitmap thumb;
    }

    private VideoCast() {
    }

    /**
     * Reads the whole file for its subtitles, so it runs off the main thread. wantKey: the Subs.Track key of the
     * subtitles to show, or null for none.
     */
    static Built build(Context c, long id, String title, String sub, long startMs, long knownMs, String wantKey) throws IOException {
        MediaServer server = MediaServer.get();
        if (!server.start(c)) throw new IOException("Connect the Thor to Wi-Fi to cast");
        Uri uri = MediaRepo.uri("video", id);
        ContentResolver cr = c.getContentResolver();
        String name = "", mime = "";
        try (Cursor q = cr.query(uri, new String[] {MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.MIME_TYPE}, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                name = q.getString(0) == null ? "" : q.getString(0);
                mime = q.getString(1) == null ? "" : q.getString(1);
            }
        }
        String ext = kind(name, mime);
        String type, alt = "";
        switch (ext) {
            case "mp4": case "m4v": case "mov": type = "video/mp4"; break;
            case "mkv": type = "video/webm"; alt = "video/mp4"; break;
            case "webm": type = "video/webm"; break;
            default: throw new IOException("TVs can't play ." + (ext.isEmpty() ? "this kind of" : ext) + " files. MP4, MKV and WebM videos can be cast");
        }
        long size;
        try (ParcelFileDescriptor p = open(cr, uri)) {
            size = p.getStatSize();
        }
        Built b = new Built();
        b.media.url = keep(b, server.addFile("video." + ext, new MediaServer.Source() {
            @Override public long length() {
                return size;
            }

            @Override public String type() {
                return type;
            }

            @Override public InputStream open(long offset) throws IOException {
                FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(VideoCast.open(cr, uri));
                in.getChannel().position(offset);
                return in;
            }
        }));
        b.media.type = type;
        b.media.altType = alt;
        b.media.title = title;
        b.media.subtitle = sub;
        b.media.startAt = startMs / 1000.0;
        b.media.duration = knownMs / 1000.0;
        if ("mkv".equals(ext) || "webm".equals(ext)) subtitles(cr, uri, server, b, wantKey);
        try {
            Bitmap t = cr.loadThumbnail(uri, new Size(640, 360), null);
            ByteArrayOutputStream jpg = new ByteArrayOutputStream();
            t.compress(Bitmap.CompressFormat.JPEG, 85, jpg);
            b.media.image = keep(b, server.addBytes("cover.jpg", "image/jpeg", jpg.toByteArray()));
            b.thumb = t;
        } catch (IOException | RuntimeException e) {
            Log.d(App.TAG, "cast: no thumbnail: " + e);
        }
        return b;
    }

    /** The text tracks inside the file, labeled as the player labels them. */
    private static void subtitles(ContentResolver cr, Uri uri, MediaServer server, Built b, String wantKey) {
        List<MkvSubs.Track> tracks;
        try (ParcelFileDescriptor p = open(cr, uri); FileInputStream in = new FileInputStream(p.getFileDescriptor())) {
            tracks = MkvSubs.read(in.getChannel());
        } catch (IOException | RuntimeException e) {
            Log.w(App.TAG, "cast: subtitles: " + e);
            return;
        }
        for (MkvSubs.Track t : tracks) {
            if (t.vtt.isEmpty()) continue;
            Subs.Track s = new Subs.Track(t.number, t.codec, t.language, t.name, t.isDefault, t.forced, null);
            int n = b.trackNames.size() + 1;
            String url = keep(b, server.addText("subs" + n + ".vtt", "text/vtt; charset=utf-8", t.vtt.toString()));
            b.media.tracks.add(new CastSession.Track(n, url, s.label(), bcp47(t.language)));
            b.trackNames.add(s.label());
            b.trackKeys.add(s.key());
            if (b.media.activeTrack == 0 && s.key().equals(wantKey)) b.media.activeTrack = n;
        }
        // The next episode's tracks can be titled differently: then the first in the same language.
        if (b.media.activeTrack == 0 && wantKey != null && !wantKey.equals("off")) {
            String lang = wantKey.substring(0, Math.max(0, wantKey.indexOf('|')));
            for (int k = 0; k < b.trackKeys.size() && b.media.activeTrack == 0; k++) {
                if (!lang.isEmpty() && b.trackKeys.get(k).startsWith(lang + "|")) b.media.activeTrack = k + 1;
            }
        }
    }

    /** mp4, mkv, webm, mov… from the MIME type, else the file name's extension. */
    private static String kind(String name, String mime) {
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "video/mp4": return "mp4";
            case "video/x-matroska": return "mkv";
            case "video/webm": return "webm";
            case "video/quicktime": return "mov";
            default:
        }
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** "eng" → "en": the TV wants BCP 47 tags. */
    private static String bcp47(String code) {
        if (code == null || code.isEmpty() || "und".equals(code)) return "";
        String c = code.toLowerCase(Locale.ROOT);
        if (c.length() != 3) return c;
        for (String two : Locale.getISOLanguages()) {
            try {
                if (new Locale(two).getISO3Language().equals(c)) return two;
            } catch (RuntimeException ignored) {
            }
        }
        return c;
    }

    private static String keep(Built b, String url) {
        b.urls.add(url);
        return url;
    }

    private static ParcelFileDescriptor open(ContentResolver cr, Uri uri) throws IOException {
        ParcelFileDescriptor p = cr.openFileDescriptor(uri, "r");
        if (p == null) throw new IOException("The video isn't on the Thor anymore");
        return p;
    }
}
