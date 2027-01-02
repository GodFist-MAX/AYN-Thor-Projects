package dev.thorfiles.archive;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A file that was cut into parts, as one file again. Nothing is copied for that: each part is opened when something in
 * it is read. A missing part leaves a hole, so that whatever lies in the others can still be read.
 */
final class Parts implements Bytes {
    private static final Pattern NUMBER = Pattern.compile("(.+)\\.(\\d{2,5})");
    private static final Pattern PART = Pattern.compile("(.+?)([._-]?part[._-]?)(\\d{1,5})", Pattern.CASE_INSENSITIVE);
    /** As "split" names them: from aa on. No more than the first hundred, because other endings are made of letters as well. */
    private static final Pattern LETTERS = Pattern.compile("(.+\\.(?:zip|7z|tar|gz|tgz|xz|txz|bz2|tbz2?|lzma|apk|xapk|apks|apkm)[._-]?(?:part)?[._-]?)"
            + "([a-d][a-z](?<!b[rz])|a[a-d][a-z]|aa[a-d][a-z])", Pattern.CASE_INSENSITIVE);
    private static final Pattern ZIP = Pattern.compile("(.+)\\.(?:z(\\d{2,5})|zipx?)", Pattern.CASE_INSENSITIVE);

    static final class Part {
        /** Null if it isn't there. */
        final String path;
        final String name;
        final long size, modified;
        long from;

        Part(String path, String name, long size, long modified) {
            this.path = path;
            this.name = name;
            this.size = size;
            this.modified = modified;
        }
    }

    private final FileSource source;
    final List<Part> all;
    /** What the whole file is called, such as "photos.zip" for "photos.zip.001". */
    final String name;
    /** Whether the parts are those of a .zip with .z01, where each place is given as a part and a place in it. */
    final boolean zip;
    /** What a part behind the last one would be called. Null for a .zip with .z01, which knows its last part. */
    final String next;
    private final long size;

    private Parts(FileSource source, List<Part> all, String name, String next) {
        this.source = source;
        this.all = all;
        this.name = name;
        this.next = next;
        zip = next == null;
        long at = 0;
        for (Part p : all) {
            p.from = at;
            at += p.size;
        }
        size = at;
    }

    /** What the whole file is called if this is the name of a part, such as "a.zip" for "a.zip.002" and "a.z01". Else null. */
    static String whole(String name) {
        Matcher m = ZIP.matcher(name);
        if (m.matches()) return m.group(2) == null ? null : m.group(1) + ".zip";
        if ((m = NUMBER.matcher(name)).matches() || (m = PART.matcher(name)).matches()) return m.group(1);
        return (m = LETTERS.matcher(name)).matches() ? bare(m.group(1)) : null;
    }

    private static String bare(String base) {
        return base.replaceFirst("(?i)[._-]?(part)?[._-]?$", "");
    }

    /** All parts that belong to the file with this path, or null if it is a whole file. */
    static Parts of(FileSource source, String path, Stop stop) throws IOException {
        String name = FilePath.name(path), folder = FilePath.parent(path);
        Map<String, FileItem> there = new HashMap<>();
        source.list(folder, i -> {
            if (!i.folder) there.putIfAbsent(i.name.toLowerCase(Locale.ROOT), i);
        }, stop);
        Matcher m = ZIP.matcher(name);
        if (m.matches()) return zip(source, m.group(1), there);
        m = NUMBER.matcher(name);
        if (m.matches()) return numbered(source, m.group(1), m.group(1) + ".", m.group(2), there);
        m = PART.matcher(name);
        if (m.matches()) return numbered(source, m.group(1), m.group(1) + m.group(2), m.group(3), there);
        m = LETTERS.matcher(name);
        return m.matches() ? lettered(source, m.group(1), m.group(2), there) : null;
    }

    private static Parts numbered(FileSource source, String whole, String base, String number, Map<String, FileItem> there) {
        // "a.part1" to "a.part12" have numbers of different lengths, "a.001" to "a.012" don't.
        String low = base.toLowerCase(Locale.ROOT);
        int digits = number.length(), last = -1, first = -1;
        List<FileItem> found = new ArrayList<>();
        for (int i = 0, gap = 0; i < 100_000 && gap < 1000; i++, gap++) {
            FileItem f = there.get(low + pad(i, digits));
            if (f == null && digits > 1) f = there.get(low + i);
            while (found.size() <= i) found.add(null);
            if (f == null) continue;
            found.set(i, f);
            if (first < 0) first = i;
            last = i;
            gap = 0;
        }
        // A name such as "report.2024" has a number too. Only a first part makes it one of several.
        if (first < 0 || first > 1 && !Formats.canLookInside(whole)) return null;
        int start = first == 0 ? 0 : 1;
        List<Part> all = new ArrayList<>();
        for (int i = start; i <= last; i++) all.add(part(found.get(i), base + pad(i, digits)));
        return new Parts(source, sized(all), whole, base + pad(last + 1, digits));
    }

    private static Parts lettered(FileSource source, String base, String letters, Map<String, FileItem> there) {
        String low = base.toLowerCase(Locale.ROOT);
        List<Part> all = new ArrayList<>();
        int last = -1, n = letters.length();
        for (int i = 0, gap = 0; i < 20_000 && gap < 100; i++, gap++) {
            String end = letters(i, n);
            if (end == null) break;
            FileItem f = there.get(low + end);
            all.add(part(f, base + end));
            if (f == null) continue;
            last = i;
            gap = 0;
        }
        if (last < 0) return null;
        String next = letters(last + 1, n);
        return new Parts(source, sized(new ArrayList<>(all.subList(0, last + 1))), bare(base), base + (next == null ? "…" : next));
    }

    private static Parts zip(FileSource source, String base, Map<String, FileItem> there) {
        String low = base.toLowerCase(Locale.ROOT);
        List<Part> all = new ArrayList<>();
        int last = 0;
        for (int i = 1, gap = 0; i < 100_000 && gap < 1000; i++, gap++) {
            FileItem f = there.get(low + ".z" + pad(i, 2));
            all.add(part(f, base + ".z" + pad(i, 2)));
            if (f == null) continue;
            last = i;
            gap = 0;
        }
        FileItem end = there.get(low + ".zip");
        if (end == null) end = there.get(low + ".zipx");
        all = new ArrayList<>(all.subList(0, last));
        all.add(part(end, base + ".zip"));
        return new Parts(source, sized(all), base + ".zip", null);
    }

    /** The same parts, if the archive says that there are more of them. Those at the end of the list are missing then. */
    Parts with(int count) {
        if (count <= all.size() || !zip) return this;
        List<Part> more = new ArrayList<>(all.subList(0, all.size() - 1));
        String base = name.substring(0, name.length() - 4);
        while (more.size() < count - 1) more.add(part(null, base + ".z" + pad(more.size() + 1, 2)));
        more.add(all.get(all.size() - 1));
        return new Parts(source, sized(more), name, null);
    }

    private static Part part(FileItem f, String name) {
        return f == null ? new Part(null, name, -1, -1) : new Part(f.path, f.name, Math.max(0, f.size), f.modified);
    }

    /** All parts but the last have the same size, so a missing one is as big as the others. */
    private static List<Part> sized(List<Part> all) {
        long usual = 0;
        for (int i = 0; i < all.size() - 1 && usual == 0; i++) usual = Math.max(0, all.get(i).size);
        if (usual == 0) usual = Math.max(1, all.get(all.size() - 1).size);
        List<Part> sized = new ArrayList<>();
        for (Part p : all) sized.add(p.path == null ? new Part(null, p.name, usual, -1) : p);
        return sized;
    }

    private static String pad(int n, int digits) {
        StringBuilder b = new StringBuilder(Integer.toString(n));
        while (b.length() < digits) b.insert(0, '0');
        return b.toString();
    }

    private static String letters(int n, int count) {
        char[] c = new char[count];
        for (int i = count - 1; i >= 0; i--, n /= 26) c[i] = (char) ('a' + n % 26);
        return n > 0 ? null : new String(c);
    }

    /** The names of the parts that aren't there. */
    List<String> missing() {
        List<String> names = new ArrayList<>();
        for (Part p : all) if (p.path == null) names.add(p.name);
        return names;
    }

    /** Says which parts aren't there, or null if all are. */
    String lack() {
        List<String> names = missing();
        int n = names.size();
        if (n == 0) return null;
        String some = n == 1 ? names.get(0) : String.join(", ", names.subList(0, Math.min(n - 1, 3))) + " and " + (n <= 4 ? names.get(n - 1) : n - 3 + " more");
        int i = 0;
        while (all.get(i).path != null) i++;
        return (n == 1 ? "Part " + (i + 1) + " of " + all.size() + " is missing" : n + " of " + all.size() + " parts are missing") + (hidden() ? "" : ": " + some);
    }

    /** Where it goes on behind the first missing part at or after this place. The size of all if nothing follows. */
    long behindHole(long at) {
        boolean hole = false;
        for (Part p : all) {
            if (p.path == null) hole |= p.from + p.size > at;
            else if (hole) return p.from;
        }
        return size;
    }

    /** Names from a private place don't get into messages. */
    boolean hidden() {
        return source.can().contains(Can.PRIVATE);
    }

    private IOException gone(int i) {
        return Fail.missing("Part " + (i + 1) + " of " + all.size() + " is missing" + (hidden() ? "." : ": " + all.get(i).name));
    }

    @Override
    public long size() {
        return size;
    }

    @Override
    public SeekableByteChannel open(Stop stop) {
        return new ReadChannel() {
            private int now = -1;
            private SeekableByteChannel in;

            @Override
            public int read(ByteBuffer to) throws IOException {
                check();
                if (!to.hasRemaining()) return 0;
                if (at >= size) return -1;
                int i = now >= 0 ? now : 0;
                while (i > 0 && at < all.get(i).from) i--;
                while (at >= all.get(i).from + all.get(i).size) i++;
                Part p = all.get(i);
                if (i != now) {
                    if (in != null) in.close();
                    in = null;
                    now = -1;
                    if (p.path == null) throw gone(i);
                    in = source.open(p.path, stop);
                    now = i;
                }
                if (in.position() != at - p.from) in.position(at - p.from);
                int limit = to.limit(), n;
                long left = p.from + p.size - at;
                if (to.remaining() > left) to.limit(to.position() + (int) left);
                try {
                    n = in.read(to);
                } finally {
                    to.limit(limit);
                }
                if (n < 0) throw Fail.damaged("Part " + (now + 1) + " is shorter than it was a moment ago.");
                at += n;
                return n;
            }

            @Override
            public long size() {
                return size;
            }

            @Override
            void closed() throws IOException {
                if (in != null) in.close();
            }
        };
    }
}
