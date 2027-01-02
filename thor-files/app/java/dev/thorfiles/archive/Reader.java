package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Knows one kind of archive. It reads the list of what is inside in small steps, whenever somebody waits for it, and
 * finds the bytes of each file. A step that was stopped can be taken again.
 */
abstract class Reader implements Closeable {
    final Bytes file;
    final Tree tree = new Tree();
    final Setup setup;
    /** Where the next step starts. */
    private long place;
    private Feed in;
    private Relay stop;
    private boolean done;
    /** What the archive doesn't keep to, in sentences for the user. */
    private final List<String> notes = new ArrayList<>();
    private int outside, tooLong;
    private String charset;
    private final List<byte[]> samples = new ArrayList<>();
    private final Object looking = new Object();
    private Feed near;
    private Relay nearStop;
    private volatile boolean closed;

    /** What doesn't come from the archive itself. */
    static final class Setup {
        /** The device's language, such as "ja". */
        String language = "en";
        /** The encoding that the user chose for names, or null. */
        String charset;
        /** What the file is called, for archives that don't name what is in them. */
        String name = "";
        long modified = -1;
        /** True if the archive is in a private place. Then no message has a name from it. */
        boolean hidden;
        Packed.Way way;
        /** Passwords that have opened something, in the bytes that this kind of archive makes of them. */
        final List<byte[]> passwords = new ArrayList<>();

        synchronized void password(byte[] p) {
            passwords.add(p);
        }

        synchronized List<byte[]> passwords() {
            return new ArrayList<>(passwords);
        }

        synchronized void forget() {
            for (byte[] p : passwords) Passwords.wipe(p);
            passwords.clear();
        }
    }

    /** Something that reads a few bytes from the archive. */
    interface Look<T> {
        T at(Feed in) throws IOException;
    }

    Reader(Bytes file, Setup setup) {
        this.file = file;
        this.setup = setup;
    }

    /** Reads on. Returns false at the end of the list. What it changes before it throws has to be right as it is. */
    abstract boolean step(Feed in) throws IOException;

    /** The bytes of a file in the archive. */
    abstract Bytes bytes(Tree.Node file, Stop stop) throws IOException;

    /** The path that a link leads to, as it stands in the archive, or null. */
    abstract String target(Tree.Node link, Stop stop) throws IOException;

    /** The checksum of a file's bytes, or null if the archive has none or checks it by itself. */
    Long crc(Tree.Node file) {
        return null;
    }

    /** Files that are read in this order are read from the front of the archive to its back. */
    long order(Tree.Node file) {
        return 0;
    }

    /** Whether the archive around this file is damaged and nothing tells if the file is right. */
    boolean doubtful(Tree.Node file) {
        return false;
    }

    /** How many bytes have to be unpacked before the first one of this file comes. */
    long way(Tree.Node file, Stop stop) throws IOException {
        return 0;
    }

    /** How fast that goes, in bytes per second, or 0 if nothing tells yet. */
    double speed() {
        return 0;
    }

    /** The encoding of names that don't say theirs. Remembers some of them, so that the user can choose by looking at them. */
    final Charset guess(List<byte[]> odd, boolean dos) {
        Charset c = setup.charset != null ? Charset.forName(setup.charset) : Encodings.guess(odd, setup.language, dos);
        synchronized (this) {
            charset = c.name();
            for (int i = 0; i < odd.size() && samples.size() < 20; i++) samples.add(odd.get(i));
        }
        return c;
    }

    /** The encoding that old names were read with, or null if there are none. */
    final synchronized String charset() {
        return charset;
    }

    final synchronized List<byte[]> samples() {
        return new ArrayList<>(samples);
    }

    /** Whether several files share the same bytes, which only traps do. */
    boolean trap() {
        return false;
    }

    /** Whether any of the files needs a password. */
    boolean encrypted() {
        return false;
    }

    /** Tries a password. Returns whether it opens something that was closed. */
    boolean unlock(char[] password, Stop stop) throws IOException {
        return false;
    }

    final boolean done() {
        return done;
    }

    /** The stop of the step that runs right now, for what it does apart from the feed. */
    final Stop stop() {
        return stop;
    }

    final long place() {
        return place;
    }

    /** One step, by one thread at a time. */
    final boolean more(Stop stop) throws IOException {
        if (done) return false;
        try {
            if (in == null) {
                this.stop = new Relay(stop);
                in = file.feed(this.stop);
            } else {
                this.stop.use(stop);
            }
            stop.check();
            in.seek(place);
            boolean more = step(in);
            place = in.position();
            if (more && !tree.full()) return true;
            if (more) note("This archive holds more files than this device has memory for. The first " + tree.count() + " are shown.");
            finish();
            return false;
        } catch (IOException e) {
            close(in);
            in = null;
            if (stop.stopped()) throw e instanceof StoppedException ? e : new StoppedException();
            finish();
            throw e;
        } catch (OutOfMemoryError e) {
            Packed.free();
            finish();
            throw Fail.unsupported("The list of this archive needs more memory than an app gets on this device. What was found before that is here.");
        }
    }

    private void finish() throws IOException {
        done = true;
        close(in);
        in = null;
        if (outside > 0) note(outside == 1 ? "One name in this archive points outside of it. Here it's inside."
                : outside + " names in this archive point outside of it. Here they're inside.");
        long older = tree.replaced();
        if (older > 0) note(older == 1 ? "An older version of one file is left out. The newest one is here." : older + " older versions of files are left out. The newest ones are here.");
        if (tooLong > 0) note(tooLong == 1 ? "One file is left out, because its path is too long." : tooLong + " files are left out, because their paths are too long.");
    }

    private static void close(Feed in) throws IOException {
        if (in != null) in.close();
    }

    /** Lets go of a stream that was unpacked for these bytes. They can still be read then, but not as fast. */
    static void close(Bytes b) throws IOException {
        if (b instanceof PackedBytes) ((PackedBytes) b).stream.close();
    }

    /**
     * Reads something small. The feed stays open for the next time, because files that are opened one after the other
     * mostly follow each other in the archive as well.
     */
    final <T> T look(Stop stop, Look<T> look) throws IOException {
        synchronized (looking) {
            try {
                if (near == null) {
                    nearStop = new Relay(stop);
                    near = file.feed(nearStop);
                } else {
                    nearStop.use(stop);
                }
                T t = look.at(near);
                nearStop.use(Stop.NEVER);
                if (closed) letGo();
                return t;
            } catch (IOException | RuntimeException | Error e) {
                letGo();
                throw e;
            }
        }
    }

    private void letGo() throws IOException {
        close(near);
        near = null;
    }

    /** Files can still be opened after that, but nothing stays open for the next ones. */
    final boolean closed() {
        return closed;
    }

    final synchronized void note(String what) {
        if (!notes.contains(what)) notes.add(what);
    }

    final synchronized List<String> notes() {
        return new ArrayList<>(notes);
    }

    /** Puts a file, a folder or a link into the tree under the name that the archive has for it. */
    final void add(String name, boolean windows, boolean folder, Tree.Node n) {
        if (name.length() > Tree.LONGEST) {
            tooLong++;
            return;
        }
        Names.Path p = Names.path(name, windows);
        if (p.outside) outside++;
        int depth = p.parts.size();
        if (depth == 0) return;
        if (depth > Tree.DEEPEST) {
            tooLong++;
            return;
        }
        if (folder || p.folder && !n.link) {
            Tree.Node f = tree.folder(p.parts, depth);
            if (n.modified >= 0) f.modified = n.modified;
        } else {
            tree.add(tree.folder(p.parts, depth - 1), p.parts.get(depth - 1), n);
        }
    }

    /** What a message about a file without a password says. */
    final IOException locked(Tree.Node file, boolean first) {
        return Fail.locked((setup.hidden ? "This file" : "“" + file.name + "”") + (first ? " needs a password." : " has another password than the ones before."));
    }

    /** Opens the bytes of a file so that damage shows: too few, too many, or a wrong sum. */
    final SeekableByteChannel open(Tree.Node file, Stop stop) throws IOException {
        return new Entry(bytes(file, stop), file.size, crc(file), () -> doubtful(file), setup.way, stop);
    }

    @Override
    public void close() throws IOException {
        closed = true;
        close(in);
        in = null;
        synchronized (looking) {
            letGo();
        }
    }
}
