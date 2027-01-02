package dev.thorfiles.apk;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Environment;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** The installed apps as files. Copying one away is a backup: it has all parts of the app in it. */
final class AppsSource implements FileSource {
    static final String ID = "apps", SYSTEM = "/System apps";
    static final AppsSource ALL = new AppsSource();
    /** The single parts of an app, which no folder shows. "/.parts/com.example.clock/base.apk". */
    private static final String PARTS = "/.parts/";

    /** An app's name in the user's language. Asking Android for it takes longer than everything else here. */
    private static final class Label {
        final long time;
        final Locale language;
        final String text;

        Label(long time, Locale language, String text) {
            this.time = time;
            this.language = language;
            this.text = text;
        }
    }

    private final Map<String, Label> labels = new ConcurrentHashMap<>();
    private final Map<String, AppFile> known = new ConcurrentHashMap<>();

    private AppsSource() {
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Installed apps";
    }

    @Override
    public Set<Can> can() {
        return EnumSet.of(Can.WATCH);
    }

    // Finding them.

    private static PackageInfo info(String id) {
        try {
            return Phone.apps().getPackageInfo(id, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private String label(PackageInfo p) {
        Label l = labels.get(p.packageName);
        Locale now = Locale.getDefault();
        if (l == null || l.time != p.lastUpdateTime || !l.language.equals(now)) {
            l = new Label(p.lastUpdateTime, now, Looks.plain(p.applicationInfo.loadLabel(Phone.apps()).toString()));
            labels.put(p.packageName, l);
        }
        return l.text;
    }

    private static List<File> parts(ApplicationInfo a) {
        List<File> all = new ArrayList<>();
        all.add(new File(a.sourceDir));
        if (a.splitSourceDirs != null) for (String s : a.splitSourceDirs) all.add(new File(s));
        return all;
    }

    private static File obb() {
        return new File(Environment.getExternalStorageDirectory(), "Android/obb");
    }

    /** Whether the large files of the apps can be seen. Android shows them only to apps that may install others. */
    static boolean seesLarge() {
        return obb().list() != null;
    }

    private static List<File> large(String id) {
        List<File> all = new ArrayList<>();
        File[] files = new File(obb(), id).listFiles();
        if (files != null) for (File f : files) if (f.isFile() && !FileSink.isPart(f.getName())) all.add(f);
        all.sort(Comparator.comparing(File::getName));
        return all;
    }

    private AppFile make(PackageInfo p) {
        return new AppFile(p.packageName, label(p), Facts.version(p), p.getLongVersionCode(), p.lastUpdateTime, Phone.isSystem(p.applicationInfo), Phone.isUpdated(p.applicationInfo), parts(p.applicationInfo), large(p.packageName));
    }

    private static FileItem item(String path, AppFile a) {
        return FileItem.file(path, a.size, a.time);
    }

    /** Goes through all apps of a folder. They always come in the same order, so that those with the same name keep theirs. */
    private void all(boolean system, Consumer<FileItem> out, Stop stop) throws IOException {
        List<PackageInfo> all = Phone.apps().getInstalledPackages(0);
        all.sort(Comparator.comparing(p -> p.packageName));
        Map<String, AppFile> now = new HashMap<>();
        for (PackageInfo p : all) {
            stop.check();
            if (p.applicationInfo == null || p.applicationInfo.sourceDir == null || Phone.isSystem(p.applicationInfo) != system) continue;
            AppFile a = make(p);
            String folder = system ? SYSTEM : "/", path = FilePath.join(folder, a.name(false));
            if (now.containsKey(path)) path = FilePath.join(folder, a.name(true));
            now.put(path, a);
            known.put(path, a);
            out.accept(item(path, a));
        }
        known.entrySet().removeIf(e -> e.getValue().system == system && !now.containsKey(e.getKey()));
    }

    /** The app behind a path, or null. */
    private AppFile app(String path, Stop stop) throws IOException {
        boolean system = path.startsWith(SYSTEM + "/");
        if (!path.startsWith("/") || path.equals("/") || path.equals(SYSTEM) || path.startsWith(PARTS)) return null;
        AppFile a = known.get(path);
        if (a != null && same(a, info(a.id))) return a;
        all(system, i -> { }, stop);
        return known.get(path);
    }

    private static boolean same(AppFile a, PackageInfo p) {
        return p != null && p.lastUpdateTime == a.time && p.applicationInfo.sourceDir.equals(a.parts.get(0).getPath());
    }

    AppFile need(String path, Stop stop) throws IOException {
        AppFile a = app(path, stop);
        if (a == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "This app isn't installed any more.");
        return a;
    }

    /** Which app it is, if that is known without looking. */
    AppFile quick(String path) {
        return known.get(path);
    }

    /** Where the app with this package name was the last time, or null. */
    String path(String id) {
        for (Map.Entry<String, AppFile> e : known.entrySet()) if (e.getValue().id.equals(id)) return e.getKey();
        return null;
    }

    /** All about an installed app. Its parts are read where they are. */
    Facts facts(String id, Stop stop) throws IOException {
        PackageInfo p = info(id);
        if (p == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "This app isn't installed any more.");
        String path = path(id);
        if (path == null || !same(known.get(path), p)) all(Phone.isSystem(p.applicationInfo), i -> { }, stop);
        List<Spot> parts = new ArrayList<>();
        for (File f : parts(p.applicationInfo)) parts.add(new Spot(this, PARTS + id + "/" + f.getName()));
        return Facts.of(Bundle.of(parts, stop), Phone.device(), p.applicationInfo, stop);
    }

    private static File part(String path) {
        if (!path.startsWith(PARTS)) return null;
        PackageInfo p = info(FilePath.name(FilePath.parent(path)));
        if (p == null) return null;
        for (File f : parts(p.applicationInfo)) if (f.getName().equals(FilePath.name(path))) return f;
        return null;
    }

    // As a source.

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        if (path.equals("/") || path.equals(SYSTEM)) return FileItem.folder(path, -1);
        File f = part(path);
        if (f != null) return FileItem.file(path, f.length(), f.lastModified());
        AppFile a = app(path, stop);
        return a == null ? null : item(path, a);
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        if (folder.equals("/")) out.accept(FileItem.folder(SYSTEM, -1));
        else if (!folder.equals(SYSTEM)) throw new SourceException(SourceException.Kind.NOT_FOUND, "There is no such folder among the apps.");
        all(folder.equals(SYSTEM), out, stop);
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        File f = part(path);
        return f != null ? AppFile.open(f) : need(path, stop).open(stop);
    }

    @Override
    public File file(String path) {
        AppFile a = known.get(path);
        return a == null ? part(path) : a.one();
    }

    @Override
    public Closeable watch(String folder, Runnable changed) {
        return Phone.onChange(id -> changed.run());
    }

    @Override
    public Space space(String path, Stop stop) {
        return null;
    }

    private static SourceException only() {
        return new SourceException(SourceException.Kind.UNSUPPORTED, "This is a list of the installed apps. Files can only be copied out of it.");
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        throw only();
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        throw only();
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        throw only();
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        throw only();
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        throw only();
    }

    /** The apps among these items that are known. */
    List<AppFile> apps(List<FileItem> items) {
        List<AppFile> all = new ArrayList<>();
        for (FileItem i : items) {
            AppFile a = known.get(i.path);
            if (a != null) all.add(a);
        }
        return Collections.unmodifiableList(all);
    }
}
