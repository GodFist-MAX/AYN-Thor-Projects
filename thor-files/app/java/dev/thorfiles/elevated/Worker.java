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
                FileSink s = opened(in.readInt(), FileSink.class);
                byte[] data = new byte[in.available()];
                in.readFully(data);
                s.write(data);
                break;
            }
            case Wire.PUT: {
                String path = in.readUTF();
                long size = in.readLong();
                boolean replace = in.readBoolean();
                FileSink s = put(change(path, Wire.texts(in)), size, replace);
                out.writeInt(keep(s));
                out.writeUTF(FilePath.name(s.part()));
                break;
            }
            case Wire.TIME_OF_NEW:
                opened(in.readInt(), FileSink.class).setTime(in.readLong());
                break;
            case Wire.COMMIT:
                opened(in.readInt(), FileSink.class).commit();
                break;
            case Wire.CLOSE: {
                Closeable c = open.remove(in.readInt());
                if (c != null) c.close();
                break;
            }
            case Wire.MAKE_FOLDER:
                makeFolder(change(in.readUTF(), Wire.texts(in)));
                break;
            case Wire.MOVE: {
                String from = in.readUTF(), to = in.readUTF();
                Set<String> allowed = Wire.texts(in);
                move(change(from, allowed), change(to, allowed));
                break;
            }
            case Wire.DELETE:
                device.delete(change(in.readUTF(), Wire.texts(in)), Stop.NEVER);
                break;
            case Wire.SET_TIME: {
                String path = in.readUTF();
                long time = in.readLong();
                device.setTime(change(path, Wire.texts(in)), time, Stop.NEVER);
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

    // Reading.

    private void list(String folder, Line.Pages pages) throws IOException {
        StopSwitch stop = new StopSwitch();
        ByteArrayOutputStream page = new ByteArrayOutputStream(PAGE + 1024);
        DataOutputStream out = new DataOutputStream(page);
        long[] sent = {System.nanoTime()};
        device.list(folder, i -> {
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
        stop.check();
        if (page.size() > 0 && !pages.page(page.toByteArray())) throw new StoppedException();
    }

    private SeekableByteChannel open(String path) throws IOException {
        Path p = device.file(path).toPath();
        // A pipe would wait for ever, and a whole disk as one file is nothing for a viewer.
        if (Files.exists(p) && !Files.isRegularFile(p) && !Files.isDirectory(p)) {
            throw new SourceException(SourceException.Kind.UNSUPPORTED, "“" + FilePath.name(path) + "” isn't a file with contents.");
        }
        return device.open(path, Stop.NEVER);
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

    /**
     * Where something that is about to change really is: every link on the way is followed, only the item itself isn't.
     * Without that, a link in an app's folder could lead a change somewhere else.
     */
    private String change(String path, Set<String> allowed) throws IOException {
        String folder = FilePath.parent(path);
        if (folder == null) throw new SourceException(SourceException.Kind.DENIED, NAME + " itself can't be changed.");
        String real = device.follow(folder, Stop.NEVER);
        if (real == null) {
            throw new SourceException(SourceException.Kind.NOT_FOUND, "The folder for “" + FilePath.name(path) + "” isn't there any more.");
        }
        String item = FilePath.join(real, FilePath.name(path));
        if (Free.is(item)) return item;
        for (String a : allowed) if (FilePath.isIn(a, item)) return item;
        // No question about something that can't be done anyway.
        if (!Files.isWritable(device.file(real).toPath())) {
            throw new SourceException(SourceException.Kind.DENIED, "“" + FilePath.name(path) + "” can't be changed: its folder is in a part of the device that can only be read.");
        }
        throw new AskFirst(item);
    }

    private FileSink put(String path, long size, boolean replace) throws IOException {
        FileSink s = device.write(path, size, replace, Stop.NEVER);
        try {
            FileItem old = device.stat(path, Stop.NEVER);
            boolean replaced = old != null && !old.link;
            give(replaced ? path : FilePath.parent(path), s.part(), replaced);
            return s;
        } catch (IOException | RuntimeException e) {
            s.close();
            throw e;
        }
    }

    private void makeFolder(String path) throws IOException {
        device.makeFolder(path, Stop.NEVER);
        give(FilePath.parent(path), path, false);
    }

    /** An app must be able to use its own file again after it was changed here. For a new file it is only tried. */
    private void give(String model, String item, boolean must) throws IOException {
        try {
            rights.give(device.file(model), device.file(item));
        } catch (IOException e) {
            if (must) {
                throw new SourceException(SourceException.Kind.DENIED,
                        "“" + FilePath.name(model) + "” stays as it was, because its owner and rights can't be kept.", e);
            }
        }
    }

    private void move(String from, String to) throws IOException {
        File a = device.file(FilePath.parent(from)), b = device.file(FilePath.parent(to));
        if (!a.equals(b) && !rights.same(a, b)) {
            throw new SourceException(SourceException.Kind.UNSUPPORTED, "“" + FilePath.name(from) + "” would keep an owner that doesn't fit there.");
        }
        device.move(from, to, Stop.NEVER);
    }
}
