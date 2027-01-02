package dev.thorfiles;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

/**
 * Damages a file at random and uses it, again and again. Whatever comes of that, it has to end, and with a message for the user. What
 * takes long is stopped after a while, and has to notice that. To look longer than a test does, run it with -Ddamage.rounds=100000,
 * and with -Ddamage.seed=... -Ddamage.rounds=1 for a single one of them.
 */
public final class Damage {
    public interface Use {
        void on(byte[] file, Random r, Stop stop) throws Exception;
    }

    private static final int LONG = 2000, LATE = 2000, MOST_FAULTS = 12;
    private static final long[] NUMBERS = {0, 1, 2, 3, 4, 7, 8, 12, 16, 127, 128, 255, 256, 511, 512, 32767, 32768, 65535, 65536, 1 << 20, 1 << 24, Integer.MAX_VALUE,
            Integer.MIN_VALUE, 0xFFFFFFFFL, 1L << 32, 1L << 62, Long.MAX_VALUE, Long.MAX_VALUE - 100, Long.MIN_VALUE, -1, -2, -8, -100};
    private static final ScheduledExecutorService CLOCK = Executors.newScheduledThreadPool(1, r -> {
        Thread t = new Thread(r, "clock");
        t.setDaemon(true);
        return t;
    });

    private final String name;
    private final byte[] good;
    private final List<int[]> hot = new ArrayList<>();
    private UnaryOperator<byte[]> seal = b -> b;
    private final Map<String, String> faults = new LinkedHashMap<>();
    private Throwable first;
    private int step = 1;

    public Damage(String name, byte[] good) {
        this.name = name;
        this.good = good;
    }

    /** Most of the damage happens in pieces that are named like this. */
    public Damage hot(int from, int to) {
        if (from < to) hot.add(new int[] {from, to});
        return this;
    }

    /** Makes the checksums right again, as somebody would who does it on purpose. */
    public Damage seal(UnaryOperator<byte[]> seal) {
        this.seal = seal;
        return this;
    }

    /** What is moved or left out consists of blocks of this size. */
    public Damage step(int step) {
        this.step = step;
        return this;
    }

    public void rounds(int rounds, Use use) {
        int n = Integer.getInteger("damage.rounds", rounds);
        long seed = Long.getLong("damage.seed", 1);
        for (long s = seed; s < seed + n && faults.size() < MOST_FAULTS; s++) round(s, use);
        if (!faults.isEmpty()) throw new AssertionError(name + ": " + String.join("\n    ", faults.values()), first);
    }

    private void round(long seed, Use use) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        byte[] b = damaged(r);
        Thread me = Thread.currentThread();
        StopSwitch stop = new StopSwitch();
        boolean[] late = {false};
        List<Future<?>> bells = List.of(CLOCK.schedule(stop::stop, LONG, TimeUnit.MILLISECONDS), CLOCK.schedule(() -> {
            late[0] = true;
            StringBuilder s = new StringBuilder(name + " with seed " + seed + " doesn't notice that it was stopped:");
            for (StackTraceElement e : me.getStackTrace()) s.append("\n        at ").append(e);
            System.out.println(s);
        }, LONG + LATE, TimeUnit.MILLISECONDS));
        try {
            use.on(b, r, stop);
        } catch (StoppedException e) {
            if (!stop.stopped()) fault(seed, e);
        } catch (SourceException e) {
            if (!fine(e)) fault(seed, e);
        } catch (Throwable t) {
            fault(seed, t);
        } finally {
            for (Future<?> f : bells) f.cancel(false);
        }
        if (late[0]) fault(seed, new AssertionError("it took long to notice that it was stopped"));
    }

    /** Whether the user gets to read a message that says what is wrong with the file. */
    public static boolean fine(SourceException e) {
        boolean kind = e.kind == SourceException.Kind.DAMAGED || e.kind == SourceException.Kind.UNSUPPORTED || e.kind == SourceException.Kind.LOCKED || e.kind == SourceException.Kind.NOT_FOUND;
        return kind && e.getMessage() != null && !e.getMessage().isEmpty();
    }

    private void fault(long seed, Throwable t) {
        String place = "";
        for (StackTraceElement e : t.getStackTrace()) {
            if (!e.getClassName().startsWith("dev.thorfiles.") || e.getClassName().startsWith("dev.thorfiles.Damage")) continue;
            place = e.toString();
            break;
        }
        if (first == null) first = t;
        faults.putIfAbsent(t.getClass().getName() + place, "seed " + seed + ": " + t + " at " + place);
    }

    private byte[] damaged(Random r) {
        byte[] b = good.clone();
        for (int n = 1 + r.nextInt(1 + r.nextInt(8)); n > 0; n--) change(b, r);
        return seal.apply(moved(b, r));
    }

    /** Cuts it, or leaves something out, repeats it or puts it somewhere else. */
    private byte[] moved(byte[] b, Random r) {
        int at = place(b, r), to = place(b, r), n = (1 + r.nextInt(1 + r.nextInt(2000 / step))) * step;
        n = Math.min(n, b.length - at);
        switch (r.nextInt(12)) {
            case 0:
                return Arrays.copyOf(b, at);
            case 1:
            case 2:
                return join(Arrays.copyOf(b, at), Arrays.copyOfRange(b, at + n, b.length));
            case 3:
            case 4:
                return join(Arrays.copyOf(b, at + n), Arrays.copyOfRange(b, at, b.length));
            case 5:
            case 6:
                return join(join(Arrays.copyOf(b, to), Arrays.copyOfRange(b, at, at + n)), Arrays.copyOfRange(b, to, b.length));
            case 7:
                byte[] zeros = new byte[n];
                return join(join(Arrays.copyOf(b, at), zeros), Arrays.copyOfRange(b, at, b.length));
            default:
                return b;
        }
    }

    private int place(byte[] b, Random r) {
        int[] h = range(b, r);
        return (h[0] + r.nextInt(h[1] - h[0])) / step * step;
    }

    private int[] range(byte[] b, Random r) {
        return hot.isEmpty() || r.nextInt(5) == 0 ? new int[] {0, b.length} : hot.get(r.nextInt(hot.size()));
    }

    public static byte[] join(byte[] a, byte[] b) {
        byte[] all = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        return all;
    }

    private void change(byte[] b, Random r) {
        int[] h = range(b, r);
        int at = h[0] + r.nextInt(h[1] - h[0]);
        switch (r.nextInt(6)) {
            case 0:
                b[at] = (byte) r.nextInt(256);
                break;
            case 1:
                b[at] ^= 1 << r.nextInt(8);
                break;
            case 2:
                b[at] += r.nextBoolean() ? 1 : -1;
                break;
            case 3:
                int other = r.nextInt(b.length), n = Math.min(1 + r.nextInt(16), b.length - Math.max(at, other));
                System.arraycopy(b, other, b, at, n);
                break;
            default:
                long v = r.nextInt(8) == 0 ? b.length - r.nextInt(64) : NUMBERS[r.nextInt(NUMBERS.length)];
                for (int i = 0, size = 1 << r.nextInt(4); i < size && at + i < b.length; i++) b[at + i] = (byte) (v >> 8 * i);
                break;
        }
    }
}
