package dev.thorfiles.cloud;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Form;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Work;

/** The settings for the cloud: who is signed in, and what each service needs. */
final class CloudPage implements SettingsPage {
    private Form form;
    private String shown = "";

    CloudPage() {
        Cloud.ACCOUNTS.watch(() -> Work.main(this::news));
    }

    @Override
    public String id() {
        return CloudSource.ID;
    }

    @Override
    public String name() {
        return "Cloud storage";
    }

    @Override
    public String note() {
        return "Google Drive, Dropbox, OneDrive and pCloud";
    }

    @Override
    public Icon icon() {
        return Icons.CLOUD;
    }

    private void news() {
        if (form == null || !form.shows()) return;
        Form f = form;
        Cloud.look(() -> {
            if (!f.shows()) return;
            // The page keeps the focus where it is, unless an account has come or gone.
            if (shown.equals(accounts())) f.update();
            else f.again();
        });
    }

    private static String accounts() {
        StringBuilder b = new StringBuilder();
        for (Account a : Cloud.all()) b.append(a.id).append(a.signedIn()).append(a.name).append('\n');
        return b.toString();
    }

    @Override
    public void build(Form f) {
        form = f;
        shown = accounts();
        f.text("Each account is a folder under “Cloud storage”. You can copy and move files between all of them and this device.");
        if (!Cloud.all().isEmpty()) f.head("Accounts");
        for (Account a : Cloud.all()) f.view(row(f, a));
        f.head("Services");
        for (Service s : Service.all()) f.link(Icons.KEY, s.name, () -> Cloud.state(s), () -> Deck.open(new ServiceScreen(s)));
        f.head("What goes over the internet");
        f.text("Only what you do with your files, and only between this device and the service. The app has no server of its own. "
                + "Your password stays with the service, because you sign in in the browser. What this device keeps is encrypted and in no backup.");
        Cloud.look(() -> {
            if (!f.shows()) return;
            if (shown.equals(accounts())) f.update();
            else f.again();
        });
    }

    static Row row(Form f, Account a) {
        return line(f.k.row(Icons.CLOUD, a.name, null), f.k.look.warn, a);
    }

    static Row line(Row r, int warn, Account a) {
        r.note(a.signedIn() ? Cloud.who(a) : "Sign in again").noteInk(a.signedIn() ? 0 : warn).endIcon(Icons.MORE);
        return r.run(() -> Cloud.menu(a));
    }
}
