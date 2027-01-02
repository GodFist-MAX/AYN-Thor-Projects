package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * An installed app as one file that holds everything needed to install it again: its .apk if that is all, an .apks with all
 * of its parts, or an .xapk if large files lie beside them.
 */
final class AppFile {
    private static final int LONGEST = 200;

    final String id, label, version;
    final long code;
    /** When it was installed or updated. */
    final long time;
    /** Whether it came with the device, and whether that version was updated since. */
    final boolean system, updated;
    /** The main part comes first. */
    final List<File> parts;
    /** What lies in its folder in Android/obb. */
    final List<File> large;
    final long size;
    /** Null if one .apk is all. */
    private final Packing packed;

    AppFile(String id, String label, String version, long code, long time, boolean system, boolean updated, List<File> parts, List<File> large) {
        this.id = id;
        this.label = label;
        this.version = version;
        this.code = code;
        this.time = time;
        this.system = system;
        this.updated = updated;
        this.parts = parts;
        this.large = large;
        packed = parts.size() == 1 && large.isEmpty() ? null : large.isEmpty() ? set() : extended();
        size = packed == null ? parts.get(0).length() : packed.size();
    }

    /** What the file is called. Some apps share their name, and then the package's name has to stand in it too. */
    String name(boolean withId) {
        String called = plain(label), s = (called.isEmpty() ? id : called) + " " + plain(version), more = withId ? " (" + id + ")" : "";
        int room = LONGEST - more.length(), i = 0;
        for (int size = 0; i < s.length(); i += Character.charCount(s.codePointAt(i))) {
            size += new String(Character.toChars(s.codePointAt(i))).getBytes(StandardCharsets.UTF_8).length;
            if (size > room) break;
        }
        return s.substring(0, i).trim() + more + (packed == null ? ".apk" : large.isEmpty() ? ".apks" : ".xapk");
    }

    /** Without signs that some storage doesn't take in a name. */
    private static String plain(String s) {
        return Looks.plain(s).replaceAll("[/\\\\:*?\"<>|]", "-").replaceAll("^[. ]+", "");
    }

    /** The real file, if the app is only one. */
    File one() {
        return packed == null ? parts.get(0) : null;
    }

    SeekableByteChannel open(Stop stop) throws IOException {
        return packed == null ? open(parts.get(0)) : packed.open(stop);
    }

    static SeekableByteChannel open(File f) throws IOException {
        try {
            return FileChannel.open(f.toPath(), StandardOpenOption.READ);
        } catch (NoSuchFileException e) {
            throw new SourceException(SourceException.Kind.NOT_FOUND, "This app was changed or uninstalled in the meantime.", e);
        } catch (AccessDeniedException e) {
            throw new SourceException(SourceException.Kind.DENIED, "Android lets nobody read this app.", e);
        }
    }

    // How it is put together.

    private static void add(Packing p, String name, File f) {
        p.add(name, f.length(), f.lastModified(), stop -> open(f));
    }

    private Packing set() {
        Packing p = new Packing();
        for (int i = 0; i < parts.size(); i++) add(p, i == 0 ? "base.apk" : parts.get(i).getName(), parts.get(i));
        return p;
    }

    /** The way in which other app stores pack apps with large files. */
    private Packing extended() {
        Packing p = new Packing();
        StringBuilder b = new StringBuilder("{\"xapk_version\":2,\"package_name\":").append(quoted(id)).append(",\"name\":").append(quoted(label)).append(",\"version_code\":\"").append(code)
                .append("\",\"version_name\":").append(quoted(version)).append(",\"split_apks\":[");
        long all = 0;
        for (int i = 0; i < parts.size(); i++) {
            String file = parts.get(i).getName(), name = i == 0 ? id + ".apk" : file.startsWith("split_") ? file.substring(6) : file;
            add(p, name, parts.get(i));
            all += parts.get(i).length();
            b.append(i == 0 ? "" : ",").append("{\"file\":").append(quoted(name)).append(",\"id\":").append(quoted(i == 0 ? "base" : name.replaceAll("\\.apk$", ""))).append('}');
        }
        b.append("],\"expansions\":[");
        for (int i = 0; i < large.size(); i++) {
            String path = "Android/obb/" + id + "/" + large.get(i).getName();
            add(p, path, large.get(i));
            all += large.get(i).length();
            b.append(i == 0 ? "" : ",").append("{\"file\":").append(quoted(path)).append(",\"install_location\":\"EXTERNAL_STORAGE\",\"install_path\":").append(quoted(path)).append('}');
        }
        b.append("],\"total_size\":").append(all).append('}');
        p.add("manifest.json", b.toString().getBytes(StandardCharsets.UTF_8), time);
        return p;
    }

    private static String quoted(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}
