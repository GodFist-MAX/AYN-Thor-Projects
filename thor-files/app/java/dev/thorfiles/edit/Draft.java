package dev.thorfiles.edit;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Keeps unsaved text on the device until it is saved: a copy of the file as it was opened, and a log of every change
 * since. When Android ends the app, or the app crashes, the same text comes back from it, with the steps to undo. Both
 * are encrypted with a key of their own, because the text may come from the vault.
 *
 * <p>A change is in the log {@link #WAIT_MS} after it was made at the latest, and at once after {@link #flush()}.
 */
public final class Draft implements TextDoc.Log {
    /** Where the keys of the drafts are kept, so that nobody else can read them. Without its key a draft is only noise. */
    public interface Keys {
        /** Returns once it is stored for good. */
        void put(String draft, byte[] key) throws IOException;

        /** Null if there is none. */
        byte[] get(String draft) throws IOException;

        void remove(String draft);

        /** All drafts that have one. */
        List<String> drafts();
    }

    /** What the draft is of. */
    public static final class About {
        public final String source, path, name;
        /** The file's size and time when it was opened or saved last; -1 if not known. */
        public final long size, modified;
        /** It lies in a private place, so neither its name nor its text may show while that is locked. */
        public final boolean hidden;

        public About(Spot file, String name, long size, long modified) {
            this(file.source.id(), file.path, name, size, modified, file.isPrivate());
        }

        private About(String source, String path, String name, long size, long modified, boolean hidden) {
            this.source = source;
            this.path = path;
            this.name = name;
            this.size = size;
            this.modified = modified;
            this.hidden = hidden;
        }

        /** The same file somewhere else. Another storage may keep its time less exactly, so that isn't known until someone looks. */
        About at(Spot to) {
            return new About(to, to.name(), size, to.source.id().equals(source) ? modified : -1);
        }

        private About seen(long modified) {
            return new About(source, path, name, size, modified, hidden);
        }

        /** The same after it went there, where it has this time if that is known. Without a place, a private one has it now that isn't known yet. */
        private About to(Spot to, long modified) {
            if (to == null) return new About(source, path, name, size, this.modified, true);
            About a = at(to);
            return a.modified < 0 ? a.seen(modified) : a;
        }
    }

    static final long WAIT_MS = 300, AGAIN_MS = 5000, LONGEST_MS = 3000;
    private static final int VERSION = 3;
    /** The length and the nonce in front of each piece of the log, and how many bytes one piece has at most. */
    private static final int HEAD = 4 + 12, PIECE = 1 << 18;
    private static final int START = 1, REPLACE = 2, EDITS = 3, ENDS = 4, ENCODING = 5, UNDO = 6, REDO = 7, CARET = 8, SAVED = 9, MOVED = 10;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ScheduledExecutorService WRITER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "drafts");
        t.setDaemon(true);
        return t;
    });

    /** The ones that are in use now. Nobody may take them for left over, not even while a large file is still being read. */
    private static final Map<File, Draft> OPEN = new ConcurrentHashMap<>();
    /** Whoever holds this may look at drafts that nobody has open, and nobody opens one meanwhile. */
    static final Object LEFT = new Object();

    final File folder;
    private final Keys keys;
    private SecretKey key;
    private FileChannel log;
    private long logAt;
    private volatile About about;
    private Bytes base;
    /** The base is in memory and isn't written yet. It is as soon as something changes. */
    private volatile boolean baseWaits;
    /** How many changes the text had since it was opened. Undo counts as one too. */
    private int changes;
    /** The log ends behind so many changes, because there wasn't enough memory for the next one. */
    private int last = Integer.MAX_VALUE;
    private Load.Result loaded;
    /**
     * Changes that aren't in the log yet: the ones that are on their way into it, or null, and the ones since. The first
     * stay here until all of them are in the log, because without them every later one would land in the wrong place.
     */
    private Waiting writing, waiting = new Waiting();
    private boolean scheduled, closed;
    /** Nobody uses it any more, and it only waits until all of it is written. With a full storage that takes long. */
    private boolean leaving;
    private volatile long lastChange;
    private volatile IOException problem;
    private volatile Runnable onProblem;
    private TextDoc doc;
    private int loggedAnchor, loggedCaret;

    private Draft(File folder, Keys keys) {
        this.folder = folder;
        this.keys = keys;
        OPEN.put(folder, this);
    }

    static boolean isOpen(File folder) {
        return OPEN.containsKey(folder);
    }

    // ---------- a new one ----------

    /** A draft of a small file, whose bytes are in memory. Nothing is written before the first change. */
    static Draft inMemory(File root, Keys keys, Bytes bytes) {
        Draft d = new Draft(folder(root), keys);
        d.base = bytes;
        d.baseWaits = true;
        return d;
    }

    /** A draft whose copy of the file is written while the file is being read. */
    static Draft onDisk(File root, Keys keys) throws IOException {
        Draft d = new Draft(folder(root), keys);
        d.make();
        d.base = Sealed.create(new File(d.folder, "base"), d.key);
        return d;
    }

    private static File folder(File root) {
        byte[] r = new byte[8];
        RANDOM.nextBytes(r);
        StringBuilder name = new StringBuilder();
        for (byte b : r) name.append(String.format("%02x", b));
        return new File(root, name.toString());
    }

    private void make() throws IOException {
        Files.createDirectories(folder.toPath());
        byte[] k = new byte[32];
        RANDOM.nextBytes(k);
        key = new SecretKeySpec(k, "AES");
        keys.put(folder.getName(), k);
    }

    Bytes base() {
        return base;
    }

    Sealed sealed() {
        return (Sealed) base;
    }

    /** From now on every change of the document goes to the log. */
    void follow(TextDoc doc, Load.Result loaded, About about) throws IOException {
        this.doc = doc;
        this.loaded = loaded;
        this.about = about;
        if (!baseWaits) start();
        doc.setLog(this);
    }

    private void start() throws IOException {
        // It was opened before if the storage was full then.
        if (log != null) log.close();
        log = FileChannel.open(new File(folder, "log").toPath(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.READ, StandardOpenOption.WRITE);
        logAt = 0;
        Waiting b = new Waiting();
        DataOutputStream o = new DataOutputStream(b);
        o.writeByte(START);
        o.writeByte(VERSION);
        write(o, about);
        o.writeLong(base.size());
        string(o, loaded.encoding.charset.name());
        o.writeBoolean(loaded.encoding.hasMark());
        record(b.bytes(), b.size());
    }

    private static void write(DataOutputStream o, About a) throws IOException {
        string(o, a.source);
        string(o, a.path);
        string(o, a.name);
        o.writeLong(a.size);
        o.writeLong(a.modified);
        o.writeBoolean(a.hidden);
    }

    private static About readAbout(DataInputStream in) throws IOException {
        return new About(string(in), string(in), string(in), in.readLong(), in.readLong(), in.readBoolean());
    }

    // ---------- the log ----------

    private interface Op {
        void write(DataOutputStream o) throws IOException;
    }

    private void change(Op op) {
        changes++;
        lastChange = System.currentTimeMillis();
        if (changes > last) return;
        try {
            add(op);
        } catch (OutOfMemoryError e) {
            // Without this change every later one would land in the wrong place. So the text before it is what is kept.
            synchronized (this) {
                last = changes - 1;
                problem = said(e);
            }
            tell();
        }
    }

    private synchronized void add(Op op) {
        if (closed) return;
        int before = waiting.size();
        boolean whole = false;
        try {
            op.write(new DataOutputStream(waiting));
            whole = true;
        } catch (IOException e) {
            throw new AssertionError(e);
        } finally {
            // With half a change in it, nothing behind that could be read.
            if (!whole) waiting.cut(before);
        }
        writeIn(WAIT_MS);
    }

    private synchronized void writeIn(long ms) {
        if (scheduled) return;
        WRITER.schedule(this::work, ms, TimeUnit.MILLISECONDS);
        scheduled = true;
    }

    private static final class Waiting extends ByteArrayOutputStream {
        byte[] bytes() {
            return buf;
        }

        void cut(int to) {
            count = to;
        }
    }

    private boolean allWritten() {
        return writing == null && waiting.size() == 0;
    }

    /** What has to go into the log next: first what couldn't be written the last time. */
    private synchronized Waiting next() {
        if (writing == null) {
            Waiting empty = new Waiting();
            writing = waiting;
            waiting = empty;
        }
        return writing;
    }

    private void work() {
        writeWaiting();
        leaveIfWritten();
    }

    private void writeWaiting() {
        int parts;
        synchronized (this) {
            scheduled = false;
            if (closed || allWritten()) return;
            parts = writing != null && waiting.size() > 0 ? 2 : 1;
        }
        try {
            if (baseWaits) {
                make();
                try (Sealed copy = Sealed.create(new File(folder, "base"), key)) {
                    byte[] block = new byte[Sealed.BLOCK];
                    for (long at = 0; at < base.size(); at += block.length) {
                        int n = (int) Math.min(block.length, base.size() - at);
                        base.read(at, block, 0, n);
                        copy.add(block, 0, n);
                    }
                    copy.finish();
                }
                start();
                baseWaits = false;
            }
            for (; parts > 0; parts--) {
                Waiting w = next();
                record(w.bytes(), w.size());
                synchronized (this) {
                    writing = null;
                }
            }
            boolean well;
            synchronized (this) {
                well = problem == null || last < Integer.MAX_VALUE;
                if (!well) problem = null;
            }
            if (!well) tell();
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            // Nothing is lost while the app runs: what couldn't be written is tried again.
            writeIn(AGAIN_MS);
            problem = said(e);
            tell();
        }
    }

    private void tell() {
        Runnable r = onProblem;
        if (r != null) r.run();
    }

    private static IOException said(Throwable e) {
        String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        if (m.contains("no space left") || m.contains("quota exceeded")) return new SourceException(SourceException.Kind.NO_SPACE, "The device's storage is full.", e);
        return e instanceof IOException ? (IOException) e : new IOException(e);
    }

    /**
     * One record: some changes, which count only if all of them are there. A record that was cut off is left out when reading.
     * It goes into the log in pieces, because a change with many megabytes would need the same room in memory once more.
     */
    private void record(byte[] plain, int size) throws IOException {
        long start = logAt;
        boolean whole = false;
        try {
            for (int at = 0; at < size; at += PIECE) piece(plain, at, Math.min(PIECE, size - at), size - at > PIECE);
            // By itself, Android may wait half a minute with that, and the battery can be gone by then.
            log.force(false);
            whole = true;
        } finally {
            if (!whole) takeBack(start);
        }
    }

    /** One piece: its length, which is negative if more of this record follow, a nonce, and the sealed bytes. */
    private void piece(byte[] plain, int from, int size, boolean more) throws IOException {
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        int sealed = size + Sealed.TAG;
        ByteBuffer b = ByteBuffer.allocate(HEAD + sealed).putInt(more ? -sealed : sealed).put(nonce);
        try {
            cipher(Cipher.ENCRYPT_MODE, nonce, more).doFinal(plain, from, size, b.array(), HEAD);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
        b.clear();
        while (b.hasRemaining()) logAt += log.write(b, logAt);
    }

    /** For the piece that begins at {@link #logAt}. Nobody can move it, or take the ones behind it away without a trace. */
    private Cipher cipher(int mode, byte[] nonce, boolean more) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, key, new GCMParameterSpec(Sealed.TAG * 8, nonce));
        c.updateAAD(ByteBuffer.allocate(9).putLong(logAt).put((byte) (more ? 1 : 0)).array());
        return c;
    }

    private void takeBack(long start) {
        logAt = start;
        try {
            log.truncate(start);
        } catch (IOException e) {
            // Half a record is left out when reading, and the next one is written over it.
        }
    }

    /** Writes all changes now and waits for it. For the moment before Android may end the app. */
    public void flush() {
        await(begin());
    }

    /** Begins to write all changes now. It belongs to the thread of the text, while any other one may {@link #await} its end. */
    Future<?> begin() {
        TextDoc d = doc;
        boolean any;
        synchronized (this) {
            any = !closed && !nothingYet();
        }
        if (d != null && any && (d.anchor() != loggedAnchor || d.caret() != loggedCaret)) {
            loggedAnchor = d.anchor();
            loggedCaret = d.caret();
            add(o -> {
                o.writeByte(CARET);
                number(o, loggedAnchor);
                number(o, loggedCaret);
            });
        }
        return WRITER.submit(this::writeWaiting);
    }

    /** Waits for it, but not for long. Says why the changes can't be kept, or null. */
    IOException await(Future<?> written) {
        try {
            written.get(LONGEST_MS, TimeUnit.MILLISECONDS);
            return problem;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new IOException(e);
        } catch (TimeoutException e) {
            return new IOException("the storage takes too long", e);
        } catch (ExecutionException e) {
            return said(e.getCause());
        }
    }

    /** Waits until all that was asked for so far is written, also by the ones that were closed just now, but not for long. */
    static void settle() {
        try {
            WRITER.submit(() -> { }).get(LONGEST_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // Whoever writes finds out by itself what is wrong.
        }
    }

    /** Why unsaved text can't be kept at the moment, such as a full storage; null if all is well. */
    public IOException problem() {
        return problem;
    }

    /** Hears when there is a problem, and when it is gone. */
    public void onProblem(Runnable r) {
        onProblem = r;
    }

    /** What could be read from the log, or is waiting to be written. */
    public About about() {
        return about;
    }

    @Override
    public void replace(int from, int to, String with, boolean joined, int caret) {
        change(o -> {
            o.writeByte(REPLACE);
            number(o, from);
            number(o, to - from);
            string(o, with);
            o.writeBoolean(joined);
        });
        loggedAnchor = loggedCaret = caret;
    }

    @Override
    public void edits(Edits e, int anchor, int caret) {
        change(o -> {
            o.writeByte(EDITS);
            number(o, e.count());
            int at = 0;
            String last = null;
            for (int i = 0; i < e.count(); i++) {
                number(o, e.from(i) - at);
                number(o, e.to(i) - e.from(i));
                at = e.to(i);
                boolean same = e.with(i).equals(last);
                o.writeBoolean(same);
                if (!same) string(o, last = e.with(i));
            }
            number(o, anchor);
            number(o, caret);
        });
        loggedAnchor = anchor;
        loggedCaret = caret;
    }

    @Override
    public void ends(LineEnd to) {
        change(o -> {
            o.writeByte(ENDS);
            o.writeByte(to.ordinal());
        });
    }

    @Override
    public void encoding(Encoding e) {
        change(o -> {
            o.writeByte(ENCODING);
            string(o, e.charset.name());
            o.writeBoolean(e.hasMark());
        });
    }

    @Override
    public void undo() {
        change(o -> o.writeByte(UNDO));
    }

    @Override
    public void redo() {
        change(o -> o.writeByte(REDO));
    }

    /** A number for the text as it is now, to say later which text was saved: the user can go on typing meanwhile. */
    int now() {
        return changes;
    }

    /** The text that had this number is in the file now. */
    synchronized void saved(About a, int number) {
        about = a;
        if (nothingYet()) return;
        add(o -> {
            o.writeByte(SAVED);
            number(o, Math.min(number, last));
            write(o, a);
        });
    }

    /** The file has another path now. */
    synchronized void moved(Spot to) {
        is(about.at(to));
    }

    /** Nobody has changed the file since it went to another storage, and this is the time it has there. Any thread may say so. */
    synchronized void seen(About of, long modified) {
        if (about == of) is(of.seen(modified));
    }

    private synchronized void is(About a) {
        about = a;
        if (nothingYet()) return;
        add(o -> {
            o.writeByte(MOVED);
            write(o, a);
        });
    }

    /** There is no log, and nothing is on its way into one. */
    private boolean nothingYet() {
        return baseWaits && allWritten();
    }

    /**
     * The same for a draft that nobody has open. Without a place, its file went to a private one that isn't known yet.
     * modified: the time that the file has there, or -1.
     */
    static void moved(File folder, Keys keys, Spot to, long modified) throws IOException {
        synchronized (LEFT) {
            Draft waits = back(folder);
            if (waits != null) {
                waits.is(waits.about.to(to, modified));
                waits.close();
                return;
            }
            Draft d = reopen(folder, keys);
            Look look = null;
            try {
                look = d.look();
                if (look == null) return;
                Waiting b = new Waiting();
                DataOutputStream o = new DataOutputStream(b);
                o.writeByte(MOVED);
                write(o, d.about.to(to, modified));
                // What was cut off at the end makes room, or else the new record could never be reached.
                d.log.truncate(d.logAt);
                d.record(b.bytes(), b.size());
            } finally {
                d.log.close();
                // The time says when the user wrote last.
                if (look != null) new File(folder, "log").setLastModified(look.changed);
                OPEN.remove(folder);
            }
        }
    }

    private static void number(DataOutputStream o, int n) throws IOException {
        while ((n & ~0x7F) != 0) {
            o.writeByte(n & 0x7F | 0x80);
            n >>>= 7;
        }
        o.writeByte(n);
    }

    private static int number(DataInputStream in) throws IOException {
        int n = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = in.readUnsignedByte();
            n |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return n;
        }
        throw new IOException("bad number");
    }

    /** In UTF-8, except for what that can't hold: half a pair of surrogates, as a keyboard may send it before the other half. */
    private static void string(DataOutputStream o, String s) throws IOException {
        int n = utf8(s);
        o.writeBoolean(n >= 0);
        if (n < 0) {
            number(o, s.length() * 2);
            o.writeChars(s);
            return;
        }
        number(o, n);
        // In parts, because a huge text would need the same room in memory once more.
        for (int from = 0, to; from < s.length(); from = to) {
            to = Math.min(s.length(), from + 8192);
            if (to < s.length() && Character.isLowSurrogate(s.charAt(to))) to--;
            o.write(s.substring(from, to).getBytes(StandardCharsets.UTF_8));
        }
    }

    /** How many bytes it takes in UTF-8. -1 if it has half a pair of surrogates. */
    private static int utf8(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) n++;
            else if (c < 0x800) n += 2;
            else if (!Character.isSurrogate(c)) n += 3;
            else if (Character.isLowSurrogate(c) || i + 1 == s.length() || !Character.isLowSurrogate(s.charAt(++i))) return -1;
            else n += 4;
        }
        return n;
    }

    private static String string(DataInputStream in) throws IOException {
        boolean fits = in.readBoolean();
        int n = number(in);
        if (n < 0 || n > in.available()) throw new EOFException();
        byte[] b = new byte[n];
        in.readFully(b);
        return fits ? new String(b, StandardCharsets.UTF_8) : ByteBuffer.wrap(b).asCharBuffer().toString();
    }

    // ---------- one from before ----------

    /** Opens a draft that an earlier run of the app left. Throws if it can't be read or isn't whole. */
    static Draft reopen(File folder, Keys keys) throws IOException {
        synchronized (LEFT) {
            if (isOpen(folder)) throw new IOException("the draft is open already");
            byte[] k = keys.get(folder.getName());
            if (k == null) throw new IOException("the draft has no key");
            FileChannel log = FileChannel.open(new File(folder, "log").toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE);
            Draft d = new Draft(folder, keys);
            d.key = new SecretKeySpec(k, "AES");
            d.log = log;
            return d;
        }
    }

    /** Null for one that was cut off before it held anything. */
    static Look peek(File folder, Keys keys) throws IOException {
        synchronized (LEFT) {
            if (!new File(folder, "log").exists()) return null;
            Draft d = reopen(folder, keys);
            try {
                return d.look();
            } finally {
                d.log.close();
                OPEN.remove(folder);
            }
        }
    }

    /** Deletes one that nobody has open. */
    static void discard(File folder, Keys keys) {
        synchronized (LEFT) {
            if (!isOpen(folder)) remove(folder, keys);
        }
    }

    // ---------- one that couldn't be written yet ----------

    /** The folders of the ones in there that were closed and are only in memory until there is room for them. */
    static List<File> waiting(File root) {
        List<File> all = new ArrayList<>();
        for (Draft d : OPEN.values()) if (d.waits() != null && root.equals(d.folder.getParentFile())) all.add(d.folder);
        return all;
    }

    /** What the one in this folder is of. Null unless it is such a one. */
    static Look waits(File folder) {
        Draft d = OPEN.get(folder);
        return d == null ? null : d.waits();
    }

    private synchronized Look waits() {
        if (!leaving || closed) return null;
        Look l = new Look();
        l.about = about;
        l.unsaved = true;
        l.changed = lastChange;
        return l;
    }

    /** Such a one is in use again from now on, with its text and all steps back. Null if it isn't such a one. */
    static Draft back(File folder) {
        Draft d = OPEN.get(folder);
        if (d == null) return null;
        synchronized (d) {
            if (!d.leaving || d.closed) return null;
            d.leaving = false;
            return d;
        }
    }

    TextDoc doc() {
        return doc;
    }

    // ---------- one from before, read again ----------

    /** Lets go of a draft that couldn't be restored, and leaves it on the device. */
    void leave() {
        end(false);
    }

    /** The changes of the next record. Null at the end, and where a record was cut off. */
    private byte[] nextRecord() throws IOException {
        long start = logAt;
        ByteArrayOutputStream all = null;
        while (true) {
            ByteBuffer head = ByteBuffer.allocate(HEAD);
            long room = log.size() - logAt - HEAD;
            if (room < Sealed.TAG) break;
            fill(head, logAt);
            int n = head.getInt(0);
            boolean more = n < 0;
            if (more) n = -n;
            if (n < Sealed.TAG || n > room) break;
            byte[] sealed = new byte[n];
            fill(ByteBuffer.wrap(sealed), logAt + HEAD);
            byte[] plain;
            try {
                plain = cipher(Cipher.DECRYPT_MODE, Arrays.copyOfRange(head.array(), 4, HEAD), more).doFinal(sealed);
            } catch (GeneralSecurityException e) {
                break;
            }
            logAt += HEAD + n;
            if (all == null && !more) return plain;
            if (all == null) all = new ByteArrayOutputStream();
            all.write(plain, 0, plain.length);
            if (!more) return all.toByteArray();
        }
        logAt = start;
        return null;
    }

    private void fill(ByteBuffer b, long at) throws IOException {
        while (b.hasRemaining()) {
            int n = log.read(b, at + b.position());
            if (n < 0) throw new EOFException();
        }
    }

    /** What a draft is of, and whether it has anything that isn't saved. Cheap: it doesn't load the text. */
    static final class Look {
        About about;
        boolean unsaved;
        long changed;
        private int count, saved;
    }

    Look look() throws IOException {
        Look l = new Look();
        logAt = 0;
        l.changed = new File(folder, "log").lastModified();
        for (byte[] r = nextRecord(); r != null; r = nextRecord()) {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(r));
            while (in.available() > 0) {
                int op = in.readUnsignedByte();
                switch (op) {
                    case START:
                        if (in.readUnsignedByte() != VERSION) throw new IOException("a draft of another version");
                        l.about = readAbout(in);
                        in.readLong();
                        string(in);
                        in.readBoolean();
                        break;
                    case SAVED:
                        l.saved = number(in);
                        l.about = readAbout(in);
                        break;
                    case MOVED:
                        l.about = readAbout(in);
                        break;
                    case CARET:
                        number(in);
                        number(in);
                        break;
                    default:
                        skip(op, in);
                        l.count++;
                }
            }
        }
        if (l.about == null) return null;
        l.unsaved = l.count != l.saved;
        about = l.about;
        return l;
    }

    private static void skip(int op, DataInputStream in) throws IOException {
        switch (op) {
            case REPLACE:
                number(in);
                number(in);
                string(in);
                in.readBoolean();
                break;
            case EDITS: {
                int n = number(in);
                for (int i = 0; i < n; i++) {
                    number(in);
                    number(in);
                    if (!in.readBoolean()) string(in);
                }
                number(in);
                number(in);
                break;
            }
            case ENDS:
                in.readUnsignedByte();
                break;
            case ENCODING:
                string(in);
                in.readBoolean();
                break;
            case UNDO: case REDO:
                break;
            default:
                throw new IOException("unknown change " + op);
        }
    }

    /** Makes the document again as it was, and goes on writing to the same log. */
    TextDoc restore(Stop stop) throws IOException {
        // The text that was saved last can be one in the middle of the log, so look first which one it is.
        Look look = look();
        if (look == null) throw new IOException("no start");
        int saved = look.saved;
        logAt = 0;
        TextDoc t = null;
        Rope savedText = null;
        Encoding savedEncoding = null;
        for (byte[] r = nextRecord(); r != null; r = nextRecord()) {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(r));
            while (in.available() > 0) {
                int op = in.readUnsignedByte();
                if (op == START) {
                    if (in.readUnsignedByte() != VERSION) throw new IOException("a draft of another version");
                    about = readAbout(in);
                    base = Sealed.open(new File(folder, "base"), key, in.readLong());
                    Encoding e = Encoding.named(string(in), in.readBoolean());
                    if (e == null) throw new IOException("unknown encoding");
                    loaded = Load.as(base, e, false, null, stop);
                    t = new TextDoc(loaded.text, loaded.encoding, loaded.end);
                } else {
                    if (t == null) throw new IOException("no start");
                    if (redo(op, in, t)) changes++;
                }
                if (changes == saved && savedText == null) {
                    savedText = t.text();
                    savedEncoding = t.encoding();
                }
            }
        }
        if (t == null) throw new IOException("no start");
        if (savedText != null) t.markSaved(savedText, savedEncoding);
        log.truncate(logAt);
        doc = t;
        loggedAnchor = t.anchor();
        loggedCaret = t.caret();
        t.setLog(this);
        return t;
    }

    /** True if it changed the text. */
    private boolean redo(int op, DataInputStream in, TextDoc t) throws IOException {
        switch (op) {
            case REPLACE: {
                int from = number(in), removed = number(in);
                String with = string(in);
                t.apply(from, from + removed, with, TextDoc.Kind.TYPE, in.readBoolean(), 0);
                break;
            }
            case EDITS: {
                int n = number(in), at = 0;
                Edits e = new Edits();
                String last = null;
                for (int i = 0; i < n; i++) {
                    int from = at + number(in), to = from + number(in);
                    if (!in.readBoolean()) last = string(in);
                    e.add(from, to, last);
                    at = to;
                }
                int anchor = number(in), caret = number(in);
                t.take(e.apply(t.text()), e, anchor, caret, t.end());
                break;
            }
            case ENDS:
                t.setEnd(LineEnd.values()[in.readUnsignedByte()]);
                break;
            case ENCODING: {
                Encoding e = Encoding.named(string(in), in.readBoolean());
                if (e == null) throw new IOException("unknown encoding");
                t.setEncoding(e);
                break;
            }
            case UNDO:
                t.undo();
                break;
            case REDO:
                t.redo();
                break;
            case CARET:
                t.select(number(in), number(in));
                return false;
            case SAVED:
                number(in);
                about = readAbout(in);
                return false;
            case MOVED:
                about = readAbout(in);
                return false;
            default:
                throw new IOException("unknown change " + op);
        }
        return true;
    }

    Load.Result loaded() {
        return loaded;
    }

    // ---------- the end ----------

    /**
     * Closes the draft and leaves it on the device, for the next start of the app. It doesn't wait for that. What can't be
     * written because the storage is full stays in memory and is tried again, see {@link #back}.
     */
    void close() {
        begin();
        synchronized (this) {
            leaving = true;
        }
        WRITER.execute(this::leaveIfWritten);
    }

    /** On the writer's thread. */
    private void leaveIfWritten() {
        synchronized (this) {
            if (!leaving || closed || !allWritten()) return;
            closed = true;
        }
        shut(false);
    }

    /** Nothing is unsaved any more, or the user doesn't want it: deletes the draft. */
    void delete() {
        end(true);
    }

    private void end(boolean delete) {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        WRITER.execute(() -> shut(delete));
    }

    private void shut(boolean delete) {
        try {
            if (log != null) log.close();
            if (base != null) base.close();
        } catch (IOException ignored) {
            // It is deleted or read again from the start anyway.
        }
        if (delete) remove(folder, keys);
        OPEN.remove(folder);
    }

    static void remove(File folder, Keys keys) {
        // Without the key the rest can't be read any more, so it goes first.
        keys.remove(folder.getName());
        for (String n : new String[]{"log", "base"}) new File(folder, n).delete();
        folder.delete();
    }
}
