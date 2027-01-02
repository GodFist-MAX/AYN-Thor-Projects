package dev.thorfiles.share;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;
import java.util.HashMap;
import java.util.Map;

/** What a browser is told about a file. */
final class Types {
    static final String BYTES = "application/octet-stream", TEXT = "text/plain; charset=utf-8", PDF = "application/pdf";
    private static final Map<String, String> SHOWN = new HashMap<>(), OTHERS = new HashMap<>();

    static {
        for (String s : ("jpg image/jpeg,jpeg image/jpeg,jpe image/jpeg,jfif image/jpeg,png image/png,apng image/apng,gif image/gif,"
            + "webp image/webp,avif image/avif,bmp image/bmp,mp3 audio/mpeg,m4a audio/mp4,aac audio/aac,ogg audio/ogg,oga audio/ogg,"
            + "opus audio/ogg,flac audio/flac,wav audio/wav,mp4 video/mp4,m4v video/mp4,webm video/webm,pdf " + PDF).split(",")) {
            SHOWN.put(s.substring(0, s.indexOf(' ')), s.substring(s.indexOf(' ') + 1));
        }
        for (String s : ("zip application/zip,apk application/vnd.android.package-archive,epub application/epub+zip,mkv video/x-matroska,"
            + "mov video/quicktime,heic image/heic,heif image/heif").split(",")) {
            OTHERS.put(s.substring(0, s.indexOf(' ')), s.substring(s.indexOf(' ') + 1));
        }
    }

    private Types() {
    }

    /**
     * The type for a file that the browser shows by itself, or null if it should only save it. Pages and drawings with
     * scripts in them are never shown as what they are: they would run with the rights of the guest.
     */
    static String shown(FileItem f) {
        String t = SHOWN.get(FilePath.ending(f.name));
        if (t != null) return t;
        Kind k = Kind.of(f);
        return k == Kind.TEXT || k == Kind.CODE ? TEXT : null;
    }

    /** The type for a download. */
    static String saved(FileItem f) {
        String e = FilePath.ending(f.name);
        return SHOWN.getOrDefault(e, OTHERS.getOrDefault(e, BYTES));
    }
}
