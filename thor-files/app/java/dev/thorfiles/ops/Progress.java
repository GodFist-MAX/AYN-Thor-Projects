package dev.thorfiles.ops;

/** How far a job is. Written by its threads and read by the screen as often as it likes. */
public final class Progress {
    public enum Phase {
        COUNTING, WORKING,
        /** The copy of the current file is compared with its original. */
        CHECKING,
        ENDING
    }

    /** All numbers of one moment. */
    public static final class Now {
        public Phase phase;
        /** Items and bytes. While counting, the totals grow and nothing is done yet. */
        public int items, allItems;
        public long bytes, allBytes;
        /** The path that is worked on. */
        public String current;
        public long currentBytes, currentSize;
        /** Over the last seconds; 0 if not known yet. */
        public double bytesPerSecond;
        /** -1 if not known yet. */
        public long secondsLeft = -1;
        /** 0 to 1, or -1 if not known. */
        public float part = -1;
    }

    /** Opening and closing a small file takes about as long as moving this many bytes. */
    private static final long ITEM_COST = 128 << 10;
    private static final int SAMPLES = 24;
    private static final long EVERY = 400_000_000L;

    private Phase phase = Phase.COUNTING;
    private int items, allItems;
    private long bytes, allBytes, checks, allChecks;
    private String current;
    private long currentBytes, currentSize;
    private final long[] times = new long[SAMPLES], units = new long[SAMPLES], sizes = new long[SAMPLES];
    private int samples;

    synchronized void phase(Phase p) {
        phase = p;
    }

    synchronized void checking(boolean on) {
        phase = on ? Phase.CHECKING : Phase.WORKING;
    }

    synchronized void total(int items, long bytes, long checks) {
        allItems = items;
        allBytes = bytes;
        allChecks = checks;
    }

    synchronized void counted(int items, long bytes, long checks) {
        allItems += items;
        allBytes += bytes;
        allChecks += checks;
    }

    synchronized void begin(String path, long size) {
        if (phase == Phase.CHECKING) phase = Phase.WORKING;
        current = path;
        currentBytes = 0;
        currentSize = size;
        sample();
    }

    synchronized void add(long n) {
        bytes += n;
        currentBytes += n;
        sample();
    }

    synchronized void check(long n) {
        checks += n;
        sample();
    }

    /** Takes back what a failed attempt had counted. */
    synchronized void take(long bytes, long checks) {
        if (bytes == 0 && checks == 0) return;
        this.bytes -= bytes;
        this.checks -= checks;
        currentBytes = Math.max(0, currentBytes - bytes);
        samples = 0;
    }

    /** These items are done. Bytes that were counted on their way are not in "bytes" and "checks". */
    synchronized void done(int items, long bytes, long checks) {
        this.items += items;
        this.bytes += bytes;
        this.checks += checks;
        if (phase == Phase.CHECKING) phase = Phase.WORKING;
        sample();
    }

    /** Begins at the start again, with the same totals. */
    synchronized void reset() {
        items = samples = 0;
        bytes = checks = 0;
    }

    /** The clock starts anew, for example after a pause. */
    synchronized void restart() {
        samples = 0;
    }

    /** Comparing only reads, which is about twice as fast as copying. */
    private long units() {
        return bytes + checks / 2 + items * ITEM_COST;
    }

    private void sample() {
        long now = System.nanoTime();
        if (samples > 0 && now - times[(samples - 1) % SAMPLES] < EVERY) return;
        int i = samples++ % SAMPLES;
        times[i] = now;
        units[i] = units();
        sizes[i] = bytes;
    }

    public synchronized Now now() {
        Now n = new Now();
        n.phase = phase;
        n.items = items;
        n.allItems = allItems;
        n.bytes = bytes;
        n.allBytes = allBytes;
        n.current = current;
        n.currentBytes = currentBytes;
        n.currentSize = currentSize;
        if (phase == Phase.COUNTING) return n;
        long all = allBytes + allChecks / 2 + allItems * ITEM_COST, done = units();
        if (all > 0) n.part = Math.max(0, Math.min(1, (float) done / all));
        if (samples > 1) {
            int newest = (samples - 1) % SAMPLES, oldest = samples > SAMPLES ? samples % SAMPLES : 0;
            double seconds = (System.nanoTime() - times[oldest]) / 1e9;
            if (seconds > 0.8) {
                n.bytesPerSecond = Math.max(0, (bytes - sizes[oldest]) / seconds);
                double speed = (done - units[oldest]) / seconds;
                if (speed > 0 && times[newest] - times[oldest] > 1_500_000_000L) n.secondsLeft = (long) Math.ceil((all - done) / speed);
            }
        }
        return n;
    }
}
