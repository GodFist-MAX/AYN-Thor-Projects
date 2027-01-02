package dev.thorfiles.cloud;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Dress;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

import java.util.function.Consumer;

/** Google Drive, Dropbox, OneDrive and pCloud as one tree, where each account is a folder. */
public final class CloudPart implements Part {
    @Override
    public void register(Registry r) {
        r.sources(CloudSource.ID, id -> Cloud.SOURCE);
        r.places(new CloudPlaces());
        r.settings(new CloudPage());
        r.solver(CloudSource.ID, CloudPart::solve);
        r.life(new Life() {
            @Override
            public void front() {
                SignInScreen.front();
            }
        });
        r.dress(CloudSource.ID, new Dress() {
            @Override
            public Icon icon(FileItem item) {
                return item.path.lastIndexOf('/') == 0 ? Icons.CLOUD : Cloud.SOURCE.sealed(item.path) ? Icons.LOCK : null;
            }

            @Override
            public String note(FileItem item) {
                boolean top = item.path.lastIndexOf('/') == 0;
                Account a = top || Cloud.SOURCE.sealed(item.path) ? Cloud.SOURCE.of(item.path) : null;
                return a == null ? null : !top ? "Only " + a.service.name + "'s own app can open this" : a.signedIn() ? Cloud.note(a) : "Sign in again";
            }
        });
        r.action(Action.onItems("cloud.web", "Show on the web", Icons.OPEN_WITH).brief("On the web").group(Action.Group.SHARE)
                .when(p -> p.source == Cloud.SOURCE && p.one() != null).run(p -> Cloud.web(p.one().path)));
    }

    private static void solve(FileSource source, SourceException why, Consumer<Boolean> done) {
        Account a = why instanceof SignInException ? ((SignInException) why).account : null;
        if (a == null) {
            Deck.settings(CloudSource.ID);
            done.accept(false);
            return;
        }
        Account now = Cloud.ACCOUNTS.of(a.id);
        if (now != null && now != a && now.signedIn()) {
            done.accept(true);
            return;
        }
        boolean[] yes = {false};
        new Ask("Sign in to “" + a.name + "” again?").icon(Icons.CLOUD)
                .text(a.service.name + " doesn't let this app in any more. That happens after a long time without use, or when somebody has taken the permission back.")
                .main("Sign in", () -> {
                    yes[0] = true;
                    SignInScreen.begin(a.service, a, done);
                }).cancel("Not now").onClose(() -> {
                    if (!yes[0]) done.accept(false);
                }).show();
    }
}
