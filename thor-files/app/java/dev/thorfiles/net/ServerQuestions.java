package dev.thorfiles.net;

import dev.thorfiles.app.Solver;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;
import java.util.function.Consumer;

/**
 * Puts the questions of a server to the user. Nothing was sent that the question is about, and the connection is closed
 * until the answer is there. Where trust is at stake, the focus is on the answer that doesn't connect.
 */
final class ServerQuestions implements Solver {
    @Override
    public void solve(FileSource source, SourceException why, Consumer<Boolean> done) {
        Server s = ServerStore.find(source.id());
        if (s == null) {
            Say.failed(why);
            done.accept(false);
            return;
        }
        if (!(why instanceof Question)) {
            settings(s, why.getMessage(), done);
            return;
        }
        Question q = (Question) why;
        switch (q.ask) {
            case PASSWORD: password(s, q, "Password for “" + s.label() + "”", s.passwordName(), done); break;
            case KEY_PASSWORD: password(s, q, "Password of the SSH key", s.keyPasswordName(), done); break;
            case UNPROTECTED: unprotected(s, q, done); break;
            case NEW_KEY: newKey(s, q, done); break;
            case CHANGED_KEY: changedKey(s, q, done); break;
            case CERTIFICATE: certificate(s, q, done); break;
            case SETTINGS: settings(s, q.getMessage(), done); break;
            default: throw new AssertionError(q.ask);
        }
    }

    private static void password(Server s, Question q, String title, String name, Consumer<Boolean> done) {
        Password[] field = new Password[1];
        boolean[] keep = {StoredLogins.keeps(name)};
        new Ask(title).icon(Icons.KEY).text(q.getMessage() + (q.ask == Question.Ask.PASSWORD ? "\nUser name: " + s.user : ""))
            .view(k -> field[0] = k.password("Password"))
            .toggle("Keep it in the app, encrypted", keep[0], b -> keep[0] = b)
            .mainIf("Sign in", () -> {
                if (field[0].isEmpty()) {
                    field[0].error("Enter the password.");
                    return false;
                }
                char[] typed = field[0].chars();
                field[0].wipe();
                Work.run(stop -> {
                    StoredLogins.put(name, typed, keep[0]);
                    return null;
                }, x -> done.accept(true), e -> {
                    Say.failed(e);
                    done.accept(false);
                });
                return true;
            })
            .button("Edit the server", () -> ServerScreen.edit(s, done))
            .cancel("Cancel").onCancel(() -> done.accept(false)).show();
    }

    private static void unprotected(Server s, Question q, Consumer<Boolean> done) {
        new Ask("Send the password without protection?").icon(Icons.WARNING)
            .text(q.getMessage() + " The same is true for the files.")
            .danger("Send it anyway", () -> accept(s, q, done))
            .button("Edit the server", () -> ServerScreen.edit(s, done))
            .cancel("Don't connect").onCancel(() -> done.accept(false)).show();
    }

    private static void newKey(Server s, Question q, Consumer<Boolean> done) {
        new Ask("Is this your server?").icon(Icons.KEY)
            .text("This is the first contact with " + s.host + ". It shows this key. Compare it with the one that the server itself "
                + "names, for example with “ssh-keygen -lf” and the file of its key. If it is the same, nobody is in between.")
            .mono(q.detail + "\n" + q.fingerprint)
            .main("Yes, connect", () -> accept(s, q, done))
            .cancel("Don't connect").preferred().onCancel(() -> done.accept(false)).show();
    }

    private static void changedKey(Server s, Question q, Consumer<Boolean> done) {
        new Ask("The server shows another key than before").icon(Icons.WARNING)
            .text("It may be another computer that poses as " + s.host + " to get your password. Nothing was sent to it. "
                + "Only if you know that the server was set up anew, the new key can be right.")
            .mono("Before: " + q.before + "\n\nNow: " + q.detail + "\n" + q.fingerprint)
            .danger("Trust the new key", () -> accept(s, q, done))
            .cancel("Don't connect").onCancel(() -> done.accept(false)).show();
    }

    private static void certificate(Server s, Question q, Consumer<Boolean> done) {
        new Ask("Trust this certificate?").icon(Icons.WARNING)
            .text(q.getMessage() + " " + q.detail + " If this is your own server, compare the fingerprint (SHA-256) with the one "
                + "that it shows in its settings. Nothing was sent to it yet.")
            .mono(q.before.isEmpty() ? q.fingerprint : "Before: " + q.before + "\n\nNow: " + q.fingerprint)
            .danger("Trust it", () -> accept(s, q, done))
            .cancel("Don't connect").onCancel(() -> done.accept(false)).show();
    }

    private static void settings(Server s, String why, Consumer<Boolean> done) {
        if (ServerScreen.asks(s)) {
            // The form is open and shows the reason.
            done.accept(false);
            return;
        }
        new Ask(s.label()).icon(Icons.SERVER).text(why)
            .main("Edit the server", () -> ServerScreen.edit(s, done))
            .cancel("Cancel").onCancel(() -> done.accept(false)).show();
    }

    private static void accept(Server s, Question q, Consumer<Boolean> done) {
        q.accept(s);
        ServerStore.save(s);
        done.accept(true);
    }
}
