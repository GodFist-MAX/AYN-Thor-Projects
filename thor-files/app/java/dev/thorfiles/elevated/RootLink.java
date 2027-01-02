package dev.thorfiles.elevated;

import android.content.Intent;
import android.os.SystemClock;

import com.topjohnwu.superuser.NoShellException;
import com.topjohnwu.superuser.Shell;
import com.topjohnwu.superuser.ipc.RootService;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.function.Consumer;

/** The way through root, on a device that was unlocked for it. Its root manager asks the user whether this app may. */
final class RootLink extends Link {
    static final String ID = "root";
    /** How long the user can think about the root manager's question, in seconds. */
    private static final int ANSWER = 60;

    private volatile boolean refused;
    private volatile long when;

    RootLink(ElevatedSource.Question question) {
        super(ID, "Root", "Device (root)", (ANSWER + 30) * 1000, question);
    }

    @Override
    State state() {
        return !on() ? State.OFF : refused ? State.FORBIDDEN : State.READY;
    }

    @Override
    String says(State s) {
        switch (s) {
            case OFF:
                return "Root is turned off in the settings.";
            case FORBIDDEN:
                return "This app isn't root. Either the device isn't unlocked for it, or its root manager said no.";
            case READY:
                return "Root is ready.";
            case MISSING:
            case OLD:
            case STOPPED:
            default:
                throw new AssertionError(s);
        }
    }

    @Override
    boolean reaches(String path) {
        return true;
    }

    /** Each try asks by itself. */
    @Override
    boolean canAsk() {
        return false;
    }

    /** Only the next try tells whether the user has changed the root manager's mind. */
    @Override
    boolean again() {
        return SystemClock.elapsedRealtime() - when > 3_000;
    }

    @Override
    void begin() {
        refused = false;
        // So that no shell of the library's own runs before the setting is on.
        if (Shell.getCachedShell() == null) Shell.setDefaultBuilder(Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER).setTimeout(ANSWER));
    }

    @Override
    void prepare() throws IOException {
        boolean root;
        try {
            Shell shell = Shell.getShell();
            root = shell.isRoot();
            // The library keeps the first one, also when it isn't root. The next try needs a new one.
            if (!root) shell.close();
        } catch (NoShellException e) {
            root = false;
        }
        refused = !root;
        when = SystemClock.elapsedRealtime();
        if (!root) throw new SourceException(SourceException.Kind.DENIED, says(State.FORBIDDEN));
    }

    @Override
    void bind() {
        RootService.bind(new Intent(Deck.context(), RootWorker.class), this);
    }

    @Override
    void unbind() {
        RootService.unbind(this);
        Work.run(() -> {
            Shell shell = Shell.getCachedShell();
            try {
                if (shell != null) shell.close();
            } catch (IOException ignored) {
                // It ends with the app at the latest.
            }
        });
    }

    /** The root manager's question comes up by itself. */
    @Override
    void ask(Consumer<Boolean> done) {
        Work.run(stop -> {
            prepare();
            return true;
        }, ok -> {
            changed();
            done.accept(true);
        }, e -> {
            changed();
            done.accept(false);
        });
    }
}
