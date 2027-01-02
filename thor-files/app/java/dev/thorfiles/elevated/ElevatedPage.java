package dev.thorfiles.elevated;

import android.content.Intent;
import android.net.Uri;
import android.os.Environment;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Form;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;

/** Where the user turns Shizuku and root on, and sees what is still missing. */
final class ElevatedPage implements SettingsPage {
    static final String ID = "elevated";

    private final ShizukuLink shizuku;
    private final RootLink root;
    private Form form;

    ElevatedPage(ShizukuLink shizuku, RootLink root) {
        this.shizuku = shizuku;
        this.root = root;
        Runnable again = () -> {
            if (form != null && form.shows()) form.again();
        };
        shizuku.onChange(again);
        root.onChange(again);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Shizuku and root";
    }

    @Override
    public String note() {
        return "Android/data, Android/obb and the whole device";
    }

    @Override
    public Icon icon() {
        return Icons.SHIELD;
    }

    @Override
    public void build(Form f) {
        form = f;
        f.text("Android keeps some folders closed for every app: Android/data and Android/obb, where games and apps store their files,"
                + " and everything outside your own storage. There are two ways in, and both are off until you turn them on.");

        f.head("Shizuku");
        f.toggle(Prefs.of(Link.PREFS), shizuku.id, false, "Use Shizuku", "Opens Android/data and Android/obb. It needs the free app Shizuku, and no root.", on -> turn(shizuku, on));
        if (shizuku.on()) state(f, shizuku);
        f.view(f.k.fold("How to start Shizuku", false, f.k.pad(f.k.text(Type.BODY,
                "1. Install the app Shizuku.\n"
                + "2. Turn on Android's developer options: in the settings, under “About phone”, tap the build number seven times.\n"
                + "3. Turn on “Wireless debugging” in the developer options. The device has to be in a Wi-Fi network for that.\n"
                + "4. In Shizuku, choose “Start via Wireless debugging” and follow its steps.\n\n"
                + "After each restart of the device, Shizuku has to be started again."), 14, 8)));

        f.head("Root");
        f.toggle(Prefs.of(Link.PREFS), root.id, false, "Use root", "Opens the whole device. Only for a device that was unlocked for root, with a root manager such as Magisk or KernelSU.", on -> turn(root, on));
        if (root.on()) state(f, root);

        f.head("What can be changed");
        f.text("Your own files and those of apps can be changed like everywhere else. Before anything that belongs to Android itself is changed, you are asked."
                + " Parts of the device that can only be read stay that way.");
    }

    private void turn(Link link, boolean on) {
        link.set(on);
        // So that the other side's question comes now, while the user knows what it is about.
        if (on && (link == root || link.state() == Link.State.FORBIDDEN && link.canAsk())) ask(link);
    }

    private void ask(Link link) {
        link.ask(ok -> {
            if (!ok) Say.it(link.says(link.state()));
        });
    }

    private void state(Form f, Link link) {
        f.status(() -> link.says(link.state()));
        switch (link.state()) {
            case MISSING:
            case OLD:
                f.link(Icons.DOWNLOADS, "Get Shizuku", "Opens shizuku.rikka.app in your browser",
                        () -> Deck.start(new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")), null));
                break;
            case STOPPED:
                f.link(Icons.PLUG, "Open Shizuku", "Start it there, then come back", this::openShizuku);
                break;
            case FORBIDDEN:
                if (link.canAsk() || link == root) f.link(Icons.KEY, "Ask again", "The question comes from " + (link == root ? "the root manager" : "Shizuku"), () -> ask(link));
                else f.link(Icons.PLUG, "Open Shizuku", "Allow this app in its list of apps", this::openShizuku);
                break;
            case READY:
                String folder = link == root ? "/" : Environment.getExternalStorageDirectory() + "/Android/data";
                f.link(Icons.FOLDER, link == root ? "Show the whole device" : "Show Android/data", (String) null, () -> Deck.show(new Spot(link.source, folder)));
                break;
            case OFF:
            default:
                break;
        }
    }

    private void openShizuku() {
        Intent i = Deck.context().getPackageManager().getLaunchIntentForPackage(ShizukuLink.APP);
        if (i == null) Say.it("Shizuku can't be opened from here.");
        else Deck.start(i, null);
    }
}
