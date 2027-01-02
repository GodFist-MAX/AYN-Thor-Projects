package dev.thorfiles.vault;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * A storage in memory that can die at any of its steps. Afterwards it shows what a new start of the app finds, or what
 * is left after the battery fell out: of everything that nobody waited for, any part may be missing or half done.
 * It is one of two kinds. The device's own storage gives a file a new name in one step. A card writes the new name
 * first and takes the old one away later, and each has to be waited for in its own folder.
 */
final class FakeDisk implements Disk {
    /** The app is dead. Not an IOException, so nothing in the app can go on after it. */
    static final class Dead extends RuntimeException {
    }

    private static final int SECTOR = 512, BLOCK = 4096;

    private static final class Node {
        final boolean folder;
        byte[] now = new byte[0], safe = new byte[0];
        final List<long[]> unsafe = new ArrayList<>();
        /** From where to where the storage can't read it. */
        long spotFrom, spotTo;

        Node(boolean folder) {
            this.folder = folder;
        }

        Node copy(byte[] bytes) {
            Node n = new Node(folder);
            n.now = bytes;
            n.safe = bytes;
            n.spotFrom = spotFrom;
            n.spotTo = spotTo;
            return n;
        }
    }

    /** A change of names. Both are null where there is none. */
    private static final class Step {
        final String from, to;
        final Node node;
        /** What has to be there before this can be. */
        final Step first;

        Step(String from, String to, Node node, Step first) {
            this.from = from;
            this.to = to;
            this.node = node;
            this.first = first;
        }

        boolean touches(Set<String> names) {
            return from != null && names.contains(from) || to != null && names.contains(to);
        }

        boolean isIn(String folder) {
            return from != null && parent(from).equals(folder) || to != null && parent(to).equals(folder);
        }

        void apply(Map<String, Node> names) {
            if (from != null) names.remove(from);
            if (to != null) names.put(to, node);
        }
    }

    private final boolean card;
    private final Map<String, Node> now = new TreeMap<>(), safe = new TreeMap<>();
    private final List<Step> unsafe = new ArrayList<>();
    private final Random random = new Random(1);
    private int steps, dieAt = Integer.MAX_VALUE, outAt = Integer.MAX_VALUE;
    /** Every access fails with this while it is set. */
    SourceException trouble;
    boolean readOnly;
    /** Runs once, in the middle of the next read. */
    Runnable duringRead;
    long free = Long.MAX_VALUE / 4, biggestFile = -1;
    /** So many names fit into a folder. After that it says that it is full, as FAT32 does. */
    int most = Integer.MAX_VALUE;

    FakeDisk() {
        this(false);
    }

    FakeDisk(boolean card) {
        this.card = card;
    }

    /** It dies when it has done this many more steps. */
    void dieAfter(int more) {
        dieAt = steps + more;
    }

    /** The card is pulled out after this many more steps. The app lives on, but nothing works any more. */
    void outAfter(int more) {
        outAt = steps + more;
    }

    boolean isOut() {
        return steps >= outAt;
    }

    int steps() {
        return steps;
    }

    /** What the app finds when it was only ended. */
    FakeDisk afterKill() {
        return afterKill(card);
    }

    FakeDisk afterKill(boolean card) {
        FakeDisk d = new FakeDisk(card);
        now.forEach((name, n) -> d.now.put(name, n.copy(n.now.clone())));
        d.safe.putAll(d.now);
        return d;
    }

    /** What the app may find when the battery fell out. Each random gives another possible outcome. */
    FakeDisk afterPowerCut(Random r) {
        Map<String, Node> names = new TreeMap<>(safe);
        Set<Step> lost = new HashSet<>();
        double kept = r.nextInt(5) / 4.0;
        for (Step s : unsafe) {
            if (s.from != null && names.get(s.from) != s.node || lost.contains(s.first) || r.nextDouble() >= kept) lost.add(s);
            else s.apply(names);
        }
        FakeDisk d = new FakeDisk(card);
        names.forEach((name, n) -> {
            for (String p = parent(name); !p.isEmpty(); p = parent(p)) {
                if (!names.containsKey(p)) return;
            }
            d.now.put(name, n.copy(left(n, r)));
        });
        d.safe.putAll(d.now);
        return d;
    }

    private static byte[] left(Node n, Random r) {
        if (n.unsafe.isEmpty()) return n.safe.clone();
        int from = Math.min(n.safe.length, n.now.length), to = Math.max(n.safe.length, n.now.length);
        int size = r.nextInt(3) == 0 ? from : r.nextInt(2) == 0 ? to : from + r.nextInt(to - from + 1);
        byte[] b = Arrays.copyOf(n.safe, size);
        double kept = r.nextInt(5) / 4.0;
        for (long[] w : n.unsafe) {
            for (long at = w[0]; at < w[1]; at = (at / SECTOR + 1) * SECTOR) {
                int end = (int) Math.min(Math.min(w[1], (at / SECTOR + 1) * SECTOR), size);
                if (r.nextDouble() < kept && at < end) System.arraycopy(n.now, (int) at, b, (int) at, end - (int) at);
            }
        }
        // What was being written in that moment can be gone for good, and everything else in the same block with it.
        long[] w = n.unsafe.get(r.nextInt(n.unsafe.size()));
        if (r.nextInt(3) == 0 && w[0] < w[1]) {
            int at = (int) (w[0] + (long) (r.nextDouble() * (w[1] - w[0]))) / BLOCK * BLOCK;
            if (at < size) Arrays.fill(b, at, Math.min(size, at + BLOCK), (byte) 0xff);
        }
        return b;
    }

    // For tests that change things behind the vault's back

    Set<String> files() {
        return names(false);
    }

    Set<String> folders() {
        return names(true);
    }

    private Set<String> names(boolean folders) {
        Set<String> all = new TreeSet<>();
        now.forEach((name, n) -> {
            if (n.folder == folders) all.add(name);
        });
        return all;
    }

    byte[] get(String name) {
        return now.get(name).now.clone();
    }

    void set(String name, byte[] bytes) {
        Node n = new Node(false);
        n.now = bytes.clone();
        n.safe = n.now;
        now.put(name, n);
        safe.put(name, n);
    }

    /** From now on, reading this part fails, like on a card that is wearing out. */
    void spoil(String name, long from, long to) {
        Node n = now.get(name);
        n.spotFrom = from;
        n.spotTo = to;
    }

    void remove(String name) {
        now.keySet().removeIf(n -> n.equals(name) || n.startsWith(name + "/"));
        safe.keySet().removeIf(n -> n.equals(name) || n.startsWith(name + "/"));
    }

    // Disk

    private boolean dying() throws SourceException {
        if (steps >= dieAt) throw new Dead();
        if (isOut()) throw new SourceException(Kind.OFFLINE, "the card is out");
        return ++steps == dieAt;
    }

    private void step() throws SourceException {
        if (dying()) throw new Dead();
        if (trouble != null) throw trouble;
    }

    private void writing() throws SourceException {
        if (readOnly) throw new SourceException(Kind.DENIED, "only for reading");
    }

    private Node node(String name) throws SourceException {
        Node n = now.get(name);
        if (n == null) throw new SourceException(Kind.NOT_FOUND, "not there: " + name);
        return n;
    }

    private void change(String from, String to, Node n) throws SourceException {
        writing();
        if (to != null && !parent(to).isEmpty() && !now.containsKey(parent(to))) {
            throw new SourceException(Kind.NOT_FOUND, "no folder for " + to);
        }
        if (to != null && most < Integer.MAX_VALUE && !now.containsKey(to)) {
            long there = now.keySet().stream().filter(o -> parent(o).equals(parent(to))).count();
            if (there >= most) throw new SourceException(Kind.NO_SPACE, "no room for the name " + to);
        }
        if (card && from != null && to != null) {
            Step there = new Step(null, to, n, null);
            unsafe.add(there);
            unsafe.add(new Step(from, null, n, there));
        } else {
            unsafe.add(new Step(from, to, n, null));
        }
        if (from != null) now.remove(from);
        if (to != null) now.put(to, n);
    }

    static String parent(String name) {
        int i = name.lastIndexOf('/');
        return i < 0 ? "" : name.substring(0, i);
    }

    @Override
    public synchronized Handle open(String name, Mode mode) throws IOException {
        step();
        if (mode == Mode.NEW) {
            if (now.containsKey(name)) throw new SourceException(Kind.EXISTS, "there already: " + name);
            change(null, name, new Node(false));
        }
        if (mode != Mode.READ) writing();
        Node n = node(name);
        if (n.folder) throw new SourceException(Kind.UNSUPPORTED, "a folder: " + name);
        return new Open(n, mode != Mode.READ);
    }

    @Override
    public synchronized void move(String from, String to) throws IOException {
        step();
        Node n = node(from), there = now.get(to);
        if (there != null && there.folder) throw new SourceException(Kind.EXISTS, "a folder: " + to);
        change(from, to, n);
    }

    @Override
    public synchronized void delete(String name) throws IOException {
        step();
        Node n = node(name);
        for (String other : now.keySet()) {
            if (other.startsWith(name + "/")) throw new SourceException(Kind.EXISTS, "not empty: " + name);
        }
        change(name, null, n);
    }

    @Override
    public synchronized void makeFolder(String name) throws IOException {
        step();
        if (now.containsKey(name)) throw new SourceException(Kind.EXISTS, "there already: " + name);
        change(null, name, new Node(true));
    }

    @Override
    public synchronized void list(String folder, Consumer<String> names) throws IOException {
        step();
        if (!folder.isEmpty()) node(folder);
        List<String> all = new ArrayList<>();
        for (String name : now.keySet()) {
            if (parent(name).equals(folder)) all.add(name.substring(folder.isEmpty() ? 0 : folder.length() + 1));
        }
        all.forEach(names);
    }

    @Override
    public synchronized boolean has(String name) throws IOException {
        step();
        return name.isEmpty() || now.containsKey(name);
    }

    @Override
    public synchronized long size(String name) throws IOException {
        step();
        Node n = now.get(name);
        return n == null || n.folder ? -1 : n.now.length;
    }

    @Override
    public synchronized Object mark(String name) throws IOException {
        step();
        Node n = now.get(name);
        return n == null ? null : Arrays.asList(n, n.now);
    }

    /** What is in the folder is safe now, with everything that it came from. */
    @Override
    public synchronized void sync(String folder) throws IOException {
        step();
        Set<String> names = new HashSet<>();
        List<Step> done = new ArrayList<>();
        for (int i = unsafe.size() - 1; i >= 0; i--) {
            Step s = unsafe.get(i);
            if (!s.isIn(folder) && !s.touches(names)) continue;
            if (s.from != null) names.add(s.from);
            if (s.to != null) names.add(s.to);
            done.add(0, s);
        }
        for (Step s : done) s.apply(safe);
        unsafe.removeAll(done);
    }

    @Override
    public synchronized Space space() {
        return new Space(Long.MAX_VALUE / 2, free, biggestFile);
    }

    private final class Open implements Handle {
        private final Node node;
        private final boolean writing;
        private boolean closed;

        Open(Node node, boolean writing) {
            this.node = node;
            this.writing = writing;
        }

        private void use() throws IOException {
            if (closed) throw new ClosedChannelException();
        }

        @Override
        public int read(ByteBuffer to, long at) throws IOException {
            Runnable r = duringRead;
            duringRead = null;
            if (r != null) r.run();
            synchronized (FakeDisk.this) {
                use();
                step();
                if (at >= node.now.length) return -1;
                int n = (int) Math.min(to.remaining(), node.now.length - at);
                if (at < node.spotTo && at + n > node.spotFrom) throw new SourceException(Kind.DAMAGED, "input/output error");
                to.put(node.now, (int) at, n);
                return n;
            }
        }

        @Override
        public void write(ByteBuffer from, long at) throws IOException {
            synchronized (FakeDisk.this) {
                use();
                if (!writing) throw new IOException("only for reading");
                boolean last = dying();
                if (trouble != null) throw trouble;
                // The last thing that a dying app does can be half a write.
                int n = last ? random.nextInt(from.remaining() + 1) : from.remaining();
                free -= Math.max(0, at + n - node.now.length);
                if (free < 0) throw new SourceException(Kind.NO_SPACE, "full");
                if (at + n > node.now.length) node.now = Arrays.copyOf(node.now, (int) at + n);
                else node.now = node.now.clone();
                from.get(node.now, (int) at, n);
                node.unsafe.add(new long[] {at, at + n});
                if (last) throw new Dead();
            }
        }

        @Override
        public long size() throws IOException {
            synchronized (FakeDisk.this) {
                use();
                return node.now.length;
            }
        }

        @Override
        public void sync() throws IOException {
            synchronized (FakeDisk.this) {
                use();
                step();
                node.safe = node.now;
                node.unsafe.clear();
            }
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
