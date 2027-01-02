package dev.thorfiles.elevated;

import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The end of the {@link Line} in the process that Shizuku or root has started. It does what {@link Wire} lists and
 * nothing else: it runs no commands and loads nothing. What lies outside {@link Free} places it changes only if the call
 * brings the user's yes along, and that is checked here, against the real path and not the one that was asked for.
 *
 * <p>An app can put a link into its own folder at any moment, also while this reads or writes there. So each call first
 * takes hold of the place, then looks where that really is, and only then does its work, with the place that it holds.
 */
final class Worker {
    private static final String NAME = "This device";
    /** When a part of a list goes out: after so many bytes, or so many milliseconds. */
    private static final int PAGE = 32 * 1024, WAIT = 150;

    private final DeviceSource device;
    private final Rights rights;
    private final Map<Integer, Closeable> open = new ConcurrentHashMap<>();
    private final AtomicInteger numbers = new AtomicInteger();

    /** The root is "/" on a device and another folder in the tests. */
    Worker(File root, Rights rights) throws IOException {
        device = new DeviceSource("", NAME, root.getCanonicalFile(), null);
        this.rights = rights;
    }

    /** The user has to agree before this is changed. */
    private static final class AskFirst extends IOException {
        final String real;

        AskFirst(String real) {
            this.real = real;
        }
    }

    byte[] answer(byte[] call, Line.Pages pages) throws IOException {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(Wire.DONE);
            run(new DataInputStream(new ByteArrayInputStream(call)), out, pages);
            return bytes.toByteArray();
        } catch (AskFirst e) {
            return Wire.message(Wire.ASK, out -> {
                out.writeUTF(Free.area(e.real));
                out.writeUTF(e.real);
            });
        } catch (StoppedException e) {
            return Wire.message(Wire.STOPPED, out -> { });
        } catch (IOException | RuntimeException e) {
            SourceException why = e instanceof SourceException ? (SourceException) e
                    : new SourceException(SourceException.Kind.UNSUPPORTED, "That doesn't work on this device.");
            return Wire.message(Wire.FAILED, out -> {
                out.writeUTF(why.kind.name());
                // The name stands at the start of some sentences and inside others.
                out.writeUTF(why.getMessage().replaceAll("(?<=[a-z] )" + NAME, "this device"));
            });
        }
    }

    private void run(DataInputStream in, DataOutputStream out, Line.Pages pages) throws IOException {
        int what = in.readByte();
        switch (what) {
            case Wire.STAT: {
                FileItem i = device.stat(in.readUTF(), Stop.NEVER);
                out.writeBoolean(i != null);
                if (i != null) Wire.item(out, i);
                break;
            }
            case Wire.LIST:
                list(in.readUTF(), pages);
                break;
            case Wire.OPEN: {
                SeekableByteChannel c = open(in.readUTF());
                out.writeInt(keep(c));
                out.writeLong(c.size());
                break;
            }
            case Wire.READ:
                read(opened(in.readInt(), SeekableByteChannel.class), in.readLong(), in.readInt(), out);
                break;
            case Wire.WRITE: {
                FileSink s = opened(in.readInt(), Writing.class).sink;
                byte[] data = new byte[in.available()];
                in.readFully(data);
                s.write(data);
                break;
            }
            case Wire.PUT: {
                String path = in.readUTF();
                long size = in.readLong();
                boolean replace = in.readBoolean();
                Writing w = put(change(path, Wire.texts(in)), size, replace);
                out.writeInt(keep(w));
                out.writeUTF(FilePath.name(w.sink.part()));
                break;
            }
            case Wire.TIME_OF_NEW:
                opened(in.readInt(), Writing.class).sink.setTime(in.readLong());
                break;
            case Wire.COMMIT:
                opened(in.readInt(), Writing.class).sink.commit();
                break;
            case Wire.CLOSE: {
                Closeable c = open.remove(in.readInt());
                if (c != null) c.close();
                break;
            }
            case Wire.MAKE_FOLDER:
                try (Place p = change(in.readUTF(), Wire.texts(in))) {
                    device.makeFolder(p.way, Stop.NEVER);
                    give(p.folder, p.way, false);
                }
                break;
            case Wire.MOVE: {
                String from = in.readUTF(), to = in.readUTF();
                Set<String> allowed = Wire.texts(in);
                try (Place a = change(from, allowed); Place b = change(to, allowed)) {
                    move(a, b);
                }
                break;
            }
            case Wire.DELETE:
                try (Place p = change(in.readUTF(), Wire.texts(in))) {
                    device.delete(p.way, Stop.NEVER);
                }
                break;
            case Wire.SET_TIME: {
                String path = in.readUTF();
                long time = in.readLong();
                try (Place p = change(path, Wire.texts(in))) {
                    // Java would set the time of what the link leads to.
                    if (Files.isSymbolicLink(device.file(p.way).toPath())) throw new SourceException(SourceException.Kind.UNSUPPORTED, quoted(path) + " is a link, and that keeps its time.");
                    device.setTime(p.way, time, Stop.NEVER);
                }
                break;
            }
            case Wire.SPACE:
                space(in.readUTF(), out);
                break;
            case Wire.FOLLOW: {
                String to = device.follow(in.readUTF(), Stop.NEVER);
                out.writeBoolean(to != null);
                if (to != null) out.writeUTF(to);
                break;
            }
            default:
                throw new IOException("no such call: " + what);
        }
    }

    private int keep(Closeable c) {
        int n = numbers.incrementAndGet();
        open.put(n, c);
        return n;
    }

    private <T> T opened(int number, Class<T> kind) throws IOException {
        Closeable c = open.get(number);
        if (!kind.isInstance(c)) throw new SourceException(SourceException.Kind.OFFLINE, "The file isn't open any more.");
        return kind.cast(c);
    }

    private static String quoted(String path) {
        return path.equals("/") ? "This folder" : "“" + FilePath.name(path) + "”";
    }

    // Places.

    /**
     * Takes hold of a file or folder. Links on the way are followed, but none leads from an app's own folder to anywhere
     * else. The app could have made it to get at files that only root can read, or to have its own written over them.
     */
    private Rights.Held hold(String path) throws IOException {
        Rights.Held h;
        try {
            h = rights.hold(device.file(path));
        } catch (IOException e) {
            // The plain way has a sentence for most reasons.
            if (device.follow(path, Stop.NEVER) != null) throw e;
            throw new SourceException(SourceException.Kind.NOT_FOUND, quoted(path) + " isn't there any more.", e);
        }
        String app = Free.app(path), real = device.pathOf(h.real());
        if (app == null || app.equals(Free.app(real))) return h;
        h.close();
        throw new SourceException(SourceException.Kind.DENIED, quoted(path) + " leads out of the folder of " + app.substring(app.indexOf(' ') + 1)
                + ", to " + real + ". Nothing is read or changed through such a link. Go to that path if you want what is there.");
    }

    private interface Work<T> {
        T on(String way) throws IOException;
    }

    /** Does something with the file or folder itself, wherever links lead to. */
    private <T> T with(String path, Work<T> work) throws IOException {
        try (Rights.Held h = hold(path)) {
            String way = device.pathOf(h.way());
            try {
                return work.on(way);
            } catch (SourceException e) {
                // It knows the file only by the way that was taken.
                throw new SourceException(e.kind, e.getMessage().replace(quoted(way), quoted(path)), e);
            }
        }
    }

    /** Where something is about to change. */
    private static final class Place implements Closeable {
        private final Rights.Held held;
        /** The real path of the item, a way to it, and a way to its folder. */
        final String real, way, folder;

        Place(Rights.Held held, String real, String folder) {
            this.held = held;
            this.real = real;
            this.folder = folder;
            way = FilePath.join(folder, FilePath.name(real));
        }

        @Override
        public void close() {
            held.close();
        }
    }

    /**
     * Where something that is about to change really is: every link on the way is followed, only the item itself isn't.
     * Without that, a link could lead a change somewhere else.
     */
    private Place change(String path, Set<String> allowed) throws IOException {
        String parent = FilePath.parent(path), name = FilePath.name(path);
        if (parent == null) throw new SourceException(SourceException.Kind.DENIED, NAME + " itself can't be changed.");
        if (!FilePath.isName(name)) throw new SourceException(SourceException.Kind.BAD_NAME, quoted(path) + " isn't a name.");
        Rights.Held folder;
        try {
            folder = hold(parent);
        } catch (SourceException e) {
            if (e.kind != SourceException.Kind.NOT_FOUND) throw e;
            throw new SourceException(e.kind, "The folder for " + quoted(path) + " isn't there any more.", e);
        }
        Place p = new Place(folder, FilePath.join(device.pathOf(folder.real()), name), device.pathOf(folder.way()));
        if (Free.is(p.real)) return p;
        for (String a : allowed) if (FilePath.isIn(a, p.real)) return p;
        boolean can = Files.isWritable(folder.way().toPath());
        p.close();
        // No question about something that can't be done anyway.
        if (can) throw new AskFirst(p.real);
        throw new SourceException(SourceException.Kind.DENIED, quoted(path) + " can't be changed: its folder is in a part of the device that can only be read.");
    }

    // Reading.

    private void list(String folder, Line.Pages pages) throws IOException {
        StopSwitch stop = new StopSwitch();
        ByteArrayOutputStream page = new ByteArrayOutputStream(PAGE + 1024);
        DataOutputStream out = new DataOutputStream(page);
        long[] sent = {System.nanoTime()};
        with(folder, way -> {
            device.list(way, i -> {
                try {
                    out.writeUTF(i.name);
                    Wire.item(out, i);
                } catch (IOException e) {
                    throw new IllegalStateException(e); // There is no disk behind it.
                }
                if (page.size() < PAGE && System.nanoTime() - sent[0] < WAIT * 1_000_000L) return;
                if (!pages.page(page.toByteArray())) stop.stop();
                page.reset();
                sent[0] = System.nanoTime();
            }, stop);
            return null;
        });
        stop.check();
        if (page.size() > 0 && !pages.page(page.toByteArray())) throw new StoppedException();
    }

    private SeekableByteChannel open(String path) throws IOException {
        return with(path, way -> {
            Path p = device.file(way).toPath();
            // A pipe would wait for ever, and a whole disk as one file is nothing for a viewer.
            if (!Files.isRegularFile(p) && !Files.isDirectory(p)) {
                throw new SourceException(SourceException.Kind.UNSUPPORTED, quoted(path) + " isn't a file with contents.");
            }
            return device.open(way, Stop.NEVER);
        });
    }

    private static void read(SeekableByteChannel c, long at, int length, DataOutputStream out) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(Math.min(length, Wire.PIECE));
        synchronized (c) {
            c.position(at);
            while (b.hasRemaining() && c.read(b) >= 0) Thread.yield();
        }
        out.write(b.array(), 0, b.position());
    }

    private void space(String path, DataOutputStream out) throws IOException {
        String volume = Free.shared(path);
        // A card's own source knows the biggest file that it can hold.
        Space s = volume == null ? null : new DeviceSource("", NAME, device.file(volume), null).space("/", Stop.NEVER);
        if (s == null) {
            File f = device.file(path);
            s = new Space(f.getTotalSpace(), f.getUsableSpace());
        }
        out.writeLong(s.total);
        out.writeLong(s.free);
        out.writeLong(s.biggestFile);
    }

    // Changing.

    /** A new file on its way, and the folder that it goes into. */
    private static final class Writing implements Closeable {
        final FileSink sink;
        private final Place at;

        Writing(FileSink sink, Place at) {
            this.sink = sink;
            this.at = at;
        }

        @Override
        public void close() throws IOException {
            try {
                sink.close();
            } finally {
                at.close();
            }
        }
    }

    private Writing put(Place p, long size, boolean replace) throws IOException {
        FileSink s = null;
        try {
            s = device.write(p.way, size, replace, Stop.NEVER);
            FileItem old = device.stat(p.way, Stop.NEVER);
            boolean replaced = old != null && !old.link;
            give(replaced ? p.way : p.folder, s.part(), replaced);
            return new Writing(s, p);
        } catch (IOException | RuntimeException e) {
            if (s != null) s.close();
            p.close();
            throw e;
        }
    }

    /** An app must be able to use its own file again after it was changed here. For a new file it is only tried. */
    private void give(String model, String item, boolean must) throws IOException {
        try {
            rights.give(device.file(model), device.file(item));
        } catch (IOException e) {
            if (must) {
                throw new SourceException(SourceException.Kind.DENIED,
                        quoted(model) + " stays as it was, because its owner and rights can't be kept.", e);
            }
        }
    }

    private void move(Place from, Place to) throws IOException {
        boolean same = FilePath.parent(from.real).equals(FilePath.parent(to.real));
        // The ways to the two don't show that one is in the other.
        if (!same && FilePath.isIn(from.real, to.real)) throw new SourceException(SourceException.Kind.UNSUPPORTED, "A folder can't go into itself.");
        if (!same && !rights.same(device.file(from.folder), device.file(to.folder))) {
            throw new SourceException(SourceException.Kind.UNSUPPORTED, quoted(from.real) + " would keep an owner that doesn't fit there.");
        }
        device.move(from.way, same ? FilePath.join(from.folder, FilePath.name(to.real)) : to.way, Stop.NEVER);
    }
}
