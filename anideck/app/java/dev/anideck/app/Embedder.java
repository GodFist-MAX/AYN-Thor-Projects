package dev.anideck.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Puts a download's subtitles inside its video file, an MKV, so every player shows them (CrossBar's too). The
 * track with all the dialogue in the subtitle language from Settings goes first and is the default. Downloads
 * from before this, MP4s with their subtitles kept as files in the app, are rewritten this way once.
 */
final class Embedder {
    /** A download's subtitle files as MKV tracks, the default one first. */
    static final class Picked {
        final List<Mkv.TextTrack> tracks = new ArrayList<>();
        /** {name, lang, default} of each track that goes in, in the file's order. */
        final JSONArray inFile = new JSONArray();
        /** Subtitle records that stay files: ones that couldn't be read as text subtitles. */
        final JSONArray left = new JSONArray();
        /** The files that went in, to delete once the MKV is saved. */
        final List<File> files = new ArrayList<>();
    }

    private Embedder() {
    }

    /** subs: the download's subtitle records, {name, lang, path, mime}. */
    static Picked pick(JSONArray subs) {
        Picked out = new Picked();
        List<JSONObject> recs = new ArrayList<>();
        List<Mkv.TextTrack> read = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int i = 0; subs != null && i < subs.length(); i++) {
            JSONObject s = subs.optJSONObject(i);
            if (s == null) continue;
            File f = new File(App.str(s, "path"));
            Mkv.TextTrack t = null;
            try {
                if (f.isFile() && f.length() < (16 << 20)) t = SubText.read(Files.readAllBytes(f.toPath()));
            } catch (IOException | RuntimeException e) {
                Log.w(App.TAG, "subtitle file " + f.getName() + ": " + e);
            }
            if (t == null) {
                out.left.put(s);
                continue;
            }
            String lang = App.str(s, "lang"), name = App.str(s, "name").isEmpty() ? lang : App.str(s, "name");
            t.name = name.isEmpty() ? "Subtitles " + (read.size() + 1) : name;
            t.language = SubText.language(lang.isEmpty() ? name : lang);
            recs.add(s);
            read.add(t);
            labels.add(t.name);
        }
        String want = App.I.choice("subLang");
        int first = SubText.pick(labels, want);
        for (int i : SubText.order(labels, want)) {
            Mkv.TextTrack t = read.get(i);
            t.isDefault = i == first;
            out.tracks.add(t);
            out.inFile.put(App.obj("name", t.name, "lang", App.str(recs.get(i), "lang"), "default", t.isDefault));
            out.files.add(new File(App.str(recs.get(i), "path")));
        }
        return out;
    }

    /**
     * Writes the MKV beside a downloaded MP4 or TS, in the same folder and under the same name, and checks that it
     * plays. Returns the new file; the old one is left for the caller to delete. Throws, leaving no new file, when
     * it can't be done.
     */
    static Uri beside(ContentResolver cr, Uri src, Picked p, Remux.Progress progress) throws IOException {
        String name, folder;
        try (Cursor c = cr.query(src, new String[] {MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH}, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new IOException("the episode isn't in the media library");
            name = c.getString(0);
            folder = c.getString(1);
        }
        if (name == null || folder == null) throw new IOException("the episode file has no name");
        int dot = name.lastIndexOf('.');
        Uri out = Downloader.newVideo(cr, folder, (dot > 0 ? name.substring(0, dot) : name) + ".mkv", "video/x-matroska");
        try (ParcelFileDescriptor in = cr.openFileDescriptor(src, "r"); ParcelFileDescriptor o = cr.openFileDescriptor(out, "rw")) {
            if (in == null || o == null) throw new IOException("no file");
            long expect = Remux.duration(Remux.fd(in.getFileDescriptor()));
            Remux.toMkv(Collections.singletonList(Remux.fd(in.getFileDescriptor())), p.tracks, o.getFileDescriptor(), progress);
            if (!Remux.plays(Remux.fd(o.getFileDescriptor()), expect)) throw new IOException("the MKV didn't check out");
        } catch (IOException | RuntimeException e) {
            Downloader.deleteQuietly(cr, out);
            throw e;
        }
        Downloader.publish(cr, out);
        return out;
    }

    /** Rewrites a finished download, an MP4 or TS with its subtitle files beside it, as an MKV holding them, and updates its record. */
    static void convert(Context c, JSONObject r, Remux.Progress progress) throws IOException {
        Downloads dl = Downloads.get(c);
        String id = App.str(r, "id");
        Picked p = pick(r.optJSONArray("subs"));
        if (p.tracks.isEmpty()) throw new IOException("none of its subtitle files could be read");
        ContentResolver cr = c.getContentResolver();
        Uri old = Uri.parse(App.str(r, "uri"));
        Uri out = beside(cr, old, p, progress);
        String path = Downloader.pathOf(cr, out);
        long size = Downloader.sizeOf(cr, out, r.optLong("size"));
        dl.update(id, true, "uri", out.toString(), "file", path == null ? "" : path, "size", size, "got", size,
                "subs", p.left, "subsIn", p.inFile, "embed", "done");
        if (dl.get(id) == null) {
            // Deleted while it was being rewritten.
            Downloader.deleteQuietly(cr, out);
            throw new IOException("the episode was deleted");
        }
        Downloader.deleteQuietly(cr, old);
        for (File f : p.files) f.delete();
        if (p.left.length() == 0) Downloads.deleteTree(dl.subsDir(id));
    }
}
