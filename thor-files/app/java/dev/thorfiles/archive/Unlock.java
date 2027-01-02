package dev.thorfiles.archive;

import android.view.View;

import dev.thorfiles.app.Solver;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.util.Arrays;
import java.util.function.Consumer;

/** Asks for an archive's password, until one fits or the user gives up. */
final class Unlock implements Solver {
    @Override
    public void solve(FileSource source, SourceException why, Consumer<Boolean> done) {
        new Question((ArchiveSource) source, why, done).ask.show();
    }

    private static final class Question {
        private final ArchiveSource archive;
        private final Consumer<Boolean> done;
        final Ask ask;
        private Password field;
        private Bar bar;
        private StopSwitch trying;

        Question(ArchiveSource archive, SourceException why, Consumer<Boolean> done) {
            this.archive = archive;
            this.done = done;
            // The keyboard leaves little room, so the title is short, and what the password is for stands right above the field.
            ask = new Ask("Locked").icon(Icons.LOCK).text(why.getMessage()).view(k -> {
                field = k.password("Password for “" + PageBox.brief(archive.name()) + "”");
                field.onDone(this::tried);
                return field;
            }).view(k -> {
                bar = k.bar(-1);
                bar.setVisibility(trying == null ? View.GONE : View.VISIBLE);
                return bar;
            }).mainIf("Open", this::tried).cancel("Cancel").onCancel(this::left);
        }

        /** Finding out takes up to a second or two, so the question stays until it is clear. */
        private boolean tried() {
            if (trying != null) return false;
            char[] password = field.chars();
            if (password.length == 0) {
                field.error("Type the password.");
                return false;
            }
            bar.setVisibility(View.VISIBLE);
            trying = Work.run(stop -> {
                try {
                    return archive.unlock(password, stop);
                } finally {
                    Arrays.fill(password, '\0');
                }
            }, fits -> {
                over();
                if (!fits) {
                    field.error("This password doesn't fit.");
                    // The next letter starts a new one.
                    field.selectAll();
                    field.type();
                    return;
                }
                field.wipe();
                ask.close();
                done.accept(true);
            }, e -> {
                over();
                field.error(Say.why(e));
            });
            return false;
        }

        private void over() {
            trying = null;
            bar.setVisibility(View.GONE);
        }

        private void left() {
            if (trying != null) trying.stop();
            field.wipe();
            done.accept(false);
        }
    }
}
