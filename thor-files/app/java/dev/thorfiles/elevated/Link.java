package dev.thorfiles.elevated;

import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.SystemClock;

import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * One way to a {@link Worker} that may do more than the app: whether the user has turned it on, whether it is there, and
 * the line to it. The worker is started when somebody first needs it, and not before.
 */
abstract class Link implements ElevatedSource.Way, ServiceConnection {
    enum State {
        OFF,
        /** The app that grants the rights isn't on this device. */
        MISSING,
        /** It is too old. */
        OLD,
        /** It doesn't run. */
        STOPPED,
        /** It hasn't allowed this app in. */
        FORBIDDEN,
        READY
    }

    static final String PREFS = "elevated";
    /** How long a worker may take to start, in milliseconds. */
    private static final long START = 20_000;

    /** One try to start the worker. Everybody who needs it meanwhile waits for the same one. */
    private static final class Attempt {
        /** When to give up. {@link #prepare} has no such end: it waits for the user. */
        long end = Long.MAX_VALUE;
        SourceException failed;
    }

    final String id, name;
    final ElevatedSource source;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private BinderLine line;
    private Attempt attempt;

    Link(String id, String name, String device, ElevatedSource.Question question) {
        this.id = id;
        this.name = name;
        source = new ElevatedSource(id, device, name + " doesn't answer any more. Try again.", this, question);
    }

    final boolean on() {
        return Prefs.of(PREFS).is(id, false);
    }

    /** How things stand. From any thread, and quick. */
    abstract State state();

    /** The same in one sentence, with what to do about it. */
    abstract String says(State s);

    /** Whether its rights are enough for this real path. */
    abstract boolean reaches(String path);

    /** Gets ready what {@link #bind} needs. In the background, and it can wait for the user. */
    void prepare() throws IOException {
    }

    /** Starts the worker. {@link #onServiceConnected} gets it. On the main thread, like the other three. */
    abstract void bind();

    abstract void unbind();

    /** Asks to be let in. Done says whether it worked. */
    abstract void ask(Consumer<Boolean> done);

    /** The user has turned it on, or had it on when the app started. */
    void begin() {
    }

    /** Whether {@link #ask} can change a no. */
    abstract boolean canAsk();

    /** Whether the next call tries it again although it was refused before. */
    boolean again() {
        return false;
    }

    /** Whether the other side may still be about to say hello, because the app has only just started. */
    boolean early() {
        return false;
    }

    /** What the setting does. */
    final void set(boolean on) {
        if (on) {
            begin();
        } else {
            unbind();
            synchronized (this) {
                line = null;
                attempt = null;
                notifyAll();
            }
        }
        changed();
    }

    final void onChange(Runnable r) {
        listeners.add(r);
    }

    /** Tells the places, the settings and the panes that show one of the closed folders. */
    final void changed() {
        Work.main(() -> {
            for (Runnable r : listeners) r.run();
        });
        for (String folder : new String[] {"/Android/data", "/Android/obb"}) Events.changed(Volumes.INTERNAL, folder);
    }

    private SourceException problem(State s) {
        // The pane asks right away when a question can help.
        SourceException.Kind kind = s != State.FORBIDDEN ? SourceException.Kind.OFFLINE
                : canAsk() ? SourceException.Kind.SIGN_IN : SourceException.Kind.DENIED;
        return new SourceException(kind, says(s));
    }

    final void solve(FileSource ignored, SourceException why, Consumer<Boolean> done) {
        if (state() == State.FORBIDDEN && canAsk()) ask(done);
        else done.accept(state() == State.READY);
    }

    @Override
    public final Line line(Stop stop) throws IOException {
        Runnable wake = () -> {
            synchronized (this) {
                notifyAll();
            }
        };
        stop.onStop(wake);
        try {
            return await(stop);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            stop.forget(wake);
        }
    }

    private synchronized Line await(Stop stop) throws IOException, InterruptedException {
        while (true) {
            stop.check();
            if (line != null && line.alive()) return line;
            line = null;
            State s = state();
            if (s != State.READY && early()) {
                wait(100);
                continue;
            }
            if (s != State.READY && !(s == State.FORBIDDEN && again())) throw problem(s);
            if (attempt == null) start();
            Attempt mine = attempt;
            wait(Math.max(1, Math.min(60_000, mine.end - SystemClock.elapsedRealtime())));
            if (mine.failed != null) throw mine.failed;
            if (line == null && SystemClock.elapsedRealtime() >= mine.end) {
                if (attempt == mine) attempt = null;
                throw new SourceException(SourceException.Kind.OFFLINE, name + " doesn't answer.");
            }
        }
    }

    private void start() {
        Attempt a = attempt = new Attempt();
        Work.run(() -> {
            try {
                prepare();
                synchronized (this) {
                    a.end = SystemClock.elapsedRealtime() + START;
                    notifyAll();
                }
                Work.main(() -> {
                    try {
                        bind();
                    } catch (RuntimeException e) {
                        fail(a, new SourceException(SourceException.Kind.OFFLINE, name + " doesn't answer.", e));
                    }
                });
            } catch (SourceException e) {
                fail(a, e);
            } catch (IOException | RuntimeException e) {
                fail(a, new SourceException(SourceException.Kind.OFFLINE, name + " doesn't answer.", e));
            }
        });
    }

    private void fail(Attempt a, SourceException e) {
        synchronized (this) {
            a.failed = e;
            if (attempt == a) attempt = null;
            notifyAll();
        }
        changed();
    }

    @Override
    public final void onServiceConnected(ComponentName component, IBinder binder) {
        synchronized (this) {
            attempt = null;
            line = new BinderLine(binder);
            notifyAll();
        }
        if (!on()) set(false);
    }

    @Override
    public final void onServiceDisconnected(ComponentName component) {
        synchronized (this) {
            line = null;
        }
    }
}
