package dev.thorfiles.apk;

import dev.thorfiles.archive.ArchiveSource;
import dev.thorfiles.archive.Formats;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An app as it comes: one .apk, a file with several of them (.apks, .xapk, .apkm), or several in a folder. Nothing in it is
 * taken at its word: names, versions and permissions come from the .apk files themselves.
 */
final class Bundle implements Closeable {
    private static final int LARGEST_LIST = 16 << 20, MOST = 2000;

    /** One .apk. */
    static final class Part {
        final Spot spot;
        final String name;
        final long size;
        /** Null if it can't be read, and then there is a reason. */
        final Apk apk;
        final String fault;
        /** When the app wants it: "install-time", "on-demand", "fast-follow", or null if nothing says so. */
        final String delivery;

        private Part(Spot spot, long size, Apk apk, String fault, String delivery) {
            this.spot = spot;
            this.size = size;
            this.apk = apk;
            this.fault = fault;
            this.delivery = delivery != null || apk == null ? delivery : apk.delivery;
            name = spot.name();
        }

        ApkFile open(Stop stop) throws IOException {
            return new ApkFile(spot.source.open(spot.path, stop), stop);
        }
    }

    /** A large file that the app expects beside itself. */
    static final class Extra {
        final Spot spot;
        /** Where it belongs on the storage, such as "/Android/obb/com.example.game/main.1.com.example.game.obb". */
        final String path;
        final long size;

        private Extra(Spot spot, String path, long size) {
            this.spot = spot;
            this.path = path;
            this.size = size;
        }
    }

    final Spot file;
    /** The main part comes first. */
    final List<Part> parts = new ArrayList<>();
    final List<Extra> extras = new ArrayList<>();
    /** What the user should know, in sentences. */
    final List<String> notes = new ArrayList<>();
    /** Files for other kinds of devices that aren't in the list of parts. */
    private int others;
    private ArchiveSource inside;
    private int users = 1;

    private Bundle(Spot file) {
        this.file = file;
    }

    /**
     * Reads what an app is made of.
     *
     * @param around the files beside it, in which its other parts are looked for if it has some. Null if they aren't known:
     *         then the folder is read if need be
     */
    static Bundle open(Spot file, List<FileItem> around, Device device, Stop stop) throws IOException {
        Bundle b = new Bundle(file.hold());
        try {
            b.read(around, device, stop);
            return b;
        } catch (IOException | RuntimeException | Error e) {
            b.close();
            throw e;
        }
    }

    /** An app whose parts are known already, such as an installed one. The main part is the first. */
    static Bundle of(List<Spot> files, Stop stop) throws IOException {
        Bundle b = new Bundle(files.get(0).hold());
        try {
            for (Spot s : files) b.parts.add(part(new Spot(b.file.source, s.path), null, stop));
            if (b.base().apk == null) throw Raw.damaged();
            return b;
        } catch (IOException | RuntimeException | Error e) {
            b.close();
            throw e;
        }
    }

    Part base() {
        return parts.get(0);
    }

    int others() {
        return others;
    }

    /** Whether it is a file with several others in it. */
    boolean packed() {
        return inside != null;
    }

    private void read(List<FileItem> around, Device device, Stop stop) throws IOException {
        IOException fault;
        try {
            Part one = part(file, null, stop);
            if (one.apk != null) {
                if (several(one)) beside(one, around, stop);
                else parts.add(one);
                // Each part could say something else about what stands in the table.
                if (parts.size() > 1 && base().apk.vague) throw Apk.hides();
                return;
            }
            fault = new SourceException(SourceException.Kind.DAMAGED, one.fault);
        } catch (SourceException e) {
            if (e.kind != SourceException.Kind.UNSUPPORTED) throw e;
            fault = e;
        }
        inside = new ArchiveSource(file);
        Set<String> files;
        try {
            files = new LinkedHashSet<>(inside.files(stop));
        } catch (SourceException e) {
            boolean old = e.kind == SourceException.Kind.UNSUPPORTED && FilePath.ending(file.name()).equals("apkm");
            throw old ? new SourceException(e.kind, "This .apkm is damaged, or an old one that only APKMirror's own app can open.") : e.kind == SourceException.Kind.UNSUPPORTED ? fault : e;
        }
        notes.addAll(inside.notes());
        unpack(files, device, stop);
        if (parts.size() > 1 && base().apk.vague) throw Apk.hides();
        if (parts.isEmpty()) throw fault instanceof SourceException && ((SourceException) fault).kind == SourceException.Kind.DAMAGED ? fault
                : new SourceException(SourceException.Kind.UNSUPPORTED, "There is no app in this file.");
    }

    /** Null as the fault of a file means that nobody else can read it either. */
    private static Part part(Spot s, String delivery, Stop stop) throws IOException {
        FileItem i = s.source.stat(s.path, stop);
        if (i == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "This file isn't there any more.");
        try (ApkFile f = new ApkFile(s.source.open(s.path, stop), stop)) {
            return new Part(s, f.size, new Apk(f), null, delivery);
        } catch (SourceException e) {
            if (e.kind != SourceException.Kind.DAMAGED) throw e;
            return new Part(s, i.size, null, e.getMessage(), delivery);
        }
    }

    private byte[] small(String path, Stop stop) throws IOException {
        FileItem i = inside.stat(path, stop);
        if (i == null || i.folder || i.size > LARGEST_LIST) return null;
        try (SeekableByteChannel c = inside.open(path, stop)) {
            ByteBuffer b = ByteBuffer.allocate((int) c.size());
            while (b.hasRemaining() && c.read(b) >= 0) stop.check();
            return b.array();
        }
    }

    private Json json(String path, Stop stop) throws IOException {
        byte[] b = small(path, stop);
        if (b == null) return null;
        try {
            return Json.read(new String(b, StandardCharsets.UTF_8));
        } catch (SourceException e) {
            return null;
        }
    }

    private void unpack(Set<String> files, Device device, Stop stop) throws IOException {
        Map<String, String> wanted = null;
        byte[] toc = small("/toc.pb", stop);
        int listed = 0, missing = 0;
        if (toc != null) {
            try {
                Toc t = new Toc(toc);
                listed = t.all;
                wanted = t.parts(device);
                if (wanted == null && listed > 0) notes.add("This file has no version of the app for this device.");
                if (wanted != null) for (String path : wanted.keySet()) if (!files.contains("/" + path)) missing++;
                if (missing > 0) notes.add(missing == 1 ? "A part that should be in this file is missing." : missing + " parts that should be in this file are missing.");
            } catch (SourceException damaged) {
                notes.add("The list in this file is damaged. All of its parts are shown.");
            }
        }
        List<Part> all = new ArrayList<>();
        for (String path : files) {
            if (!FilePath.ending(path).equals("apk") || path.startsWith("/Android/")) continue;
            if (wanted != null && !wanted.containsKey(path.substring(1))) continue;
            if (all.size() == MOST) {
                notes.add("This file has more than " + MOST + " parts. Only the first ones are shown.");
                break;
            }
            try {
                all.add(part(new Spot(inside, path), wanted == null ? null : wanted.get(path.substring(1)), stop));
            } catch (StoppedException e) {
                throw e;
            } catch (SourceException e) {
                if (e.kind == SourceException.Kind.OFFLINE || e.kind == SourceException.Kind.LOCKED) throw e;
                all.add(new Part(new Spot(inside, path), inside.stat(path, stop).size, null, e.getMessage(), null));
            }
        }
        others = Math.max(0, listed - all.size());
        Part base = base(all, device);
        if (base == null) {
            for (Part p : all) if (p.fault != null) throw new SourceException(SourceException.Kind.DAMAGED, p.fault);
            return;
        }
        all.remove(base);
        parts.add(base);
        parts.addAll(all);
        extras(files, base.apk.id, json("/manifest.json", stop), stop);
    }

    /** The main part. If there are several, the newest that this device can run. */
    private static Part base(List<Part> all, Device device) {
        Part best = null;
        for (Part p : all) {
            if (p.apk == null || p.apk.part != null) continue;
            if (best == null) best = p;
            boolean runs = p.apk.min <= device.sdk, ran = best.apk.min <= device.sdk;
            if (runs != ran ? runs : p.apk.code > best.apk.code) best = p;
        }
        if (best != null) return best;
        for (Part p : all) if (p.apk != null) return p;
        return null;
    }

    /** Whether others belong to it. Android calls an installed app's main part "base.apk", and that can have parts that it doesn't need. */
    private static boolean several(Part p) {
        return p.apk.part != null || p.apk.needsParts || !p.apk.neededTypes.isEmpty() || p.name.equals("base.apk");
    }

    /** Parts of the same version that lie beside it. */
    private void beside(Part one, List<FileItem> around, Stop stop) throws IOException {
        List<Part> all = new ArrayList<>();
        all.add(one);
        List<FileItem> folder = around == null ? new ArrayList<>() : around;
        if (around == null) {
            try {
                file.source.list(FilePath.parent(file.path), folder::add, stop);
            } catch (StoppedException e) {
                throw e;
            } catch (SourceException e) {
                // Then nobody knows what lies beside it.
            }
        }
        for (FileItem i : folder) {
            if (i.folder || i.path.equals(file.path) || !Formats.isPackage(i.name) || all.size() == MOST) continue;
            try {
                Part p = part(new Spot(file.source, i.path), null, stop);
                if (p.apk != null && p.apk.id.equals(one.apk.id) && p.apk.code == one.apk.code && (p.apk.part == null || !has(all, p.apk.part))) all.add(p);
            } catch (StoppedException e) {
                throw e;
            } catch (SourceException e) {
                // It isn't one of them then.
            }
        }
        Part base = one;
        for (Part p : all) if (base.apk.part != null && p.apk.part == null) base = p;
        parts.add(base);
        for (Part p : all) if (p != base && p.apk.part != null) parts.add(p);
    }

    private static boolean has(List<Part> all, String part) {
        for (Part p : all) if (part.equals(p.apk.part)) return true;
        return false;
    }

    /** What belongs into Android/obb and Android/data. Everything that would go to another app's folder is left out. */
    private void extras(Set<String> files, String id, Json list, Stop stop) throws IOException {
        Map<String, String> from = new LinkedHashMap<>();
        for (String f : files) if (f.startsWith("/Android/obb/") || f.startsWith("/Android/data/")) from.put(f, f);
        if (list != null) {
            for (Json e : list.at("expansions").all()) {
                String path = e.at("file").text(), to = e.at("install_path").text();
                path = path == null ? null : FilePath.clean(path);
                to = to == null ? null : FilePath.clean(to);
                if (path == null || to == null || !files.contains(path)) notes.add("A file that belongs to this app is missing.");
                else from.put(path, to);
            }
        }
        int foreign = 0;
        for (Map.Entry<String, String> e : from.entrySet()) {
            String to = e.getValue();
            if (!to.startsWith("/Android/obb/" + id + "/") && !to.startsWith("/Android/data/" + id + "/")) foreign++;
            else extras.add(new Extra(new Spot(inside, e.getKey()), to, inside.stat(e.getKey(), stop).size));
        }
        if (foreign > 0) notes.add(foreign == 1 ? "One file wants to go into another app's folder. It is left out." : foreign + " files want to go into other apps' folders. They are left out.");
    }

    /** Somebody else needs it as well, and closes it too. */
    synchronized Bundle hold() {
        users++;
        return this;
    }

    @Override
    public synchronized void close() throws IOException {
        if (--users != 0) return;
        if (inside != null) inside.close();
        file.release();
    }
}
