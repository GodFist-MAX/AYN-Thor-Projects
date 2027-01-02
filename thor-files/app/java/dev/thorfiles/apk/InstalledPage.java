package dev.thorfiles.apk;

import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;

import java.io.File;
import java.util.Collections;

/** An app that is on this device. */
final class InstalledPage extends AppPage {
    private final AppsSource apps;
    /** Its file changes its name with each version, so the app is found by the package's name after the first time. */
    private final String[] id;

    InstalledPage(Spot file) {
        this(file, (AppsSource) file.source, new String[1]);
    }

    private InstalledPage(Spot file, AppsSource apps, String[] id) {
        super(file, stop -> {
            if (id[0] == null) id[0] = apps.need(file.path, stop).id;
            return apps.facts(id[0], stop);
        });
        this.apps = apps;
        this.id = id;
    }

    @Override
    protected String save() {
        return "";
    }

    @Override
    void ready() {
    }

    @Override
    void different() {
        if (Phone.installed(id[0]) == null) close();
        else read();
    }

    // The views.

    @Override
    String end(Grants.Grant g) {
        return g.known ? g.allowed ? "Allowed" : "Not allowed" : null;
    }

    @Override
    String more(Grants.Grant g) {
        return g.known ? g.allowed ? "It may do this now." : "It may not do this now." : null;
    }

    @Override
    View origin() {
        Signature s = facts.signature;
        LinearLayout l = k.column(k.head("Who made it"));
        l.addView(k.row(Icons.SHIELD, s.signers.isEmpty() ? "Not known" : who(s), "Android has checked the signature").icon(Icons.SHIELD, k.look.good).run(this::signers));
        if (!s.signers.isEmpty() && Signature.debug(s.signers.get(0))) {
            l.addView(k.row(Icons.WARNING, "Signed with a key for trying things out", "Everybody can have such a key. It says nothing about who made the app").icon(Icons.WARNING, k.look.warn));
        }
        String by = Phone.installer(id[0]);
        if (by != null) l.addView(k.row(Icons.DOWNLOADS, "Installed by " + by, null));
        return l;
    }

    @Override
    View parts() {
        LinearLayout l = k.column();
        if (facts.fit.lines.size() == 1) return l;
        l.addView(k.head("Its parts"));
        for (Fit.Line i : facts.fit.lines) {
            l.addView(k.row(i.kind == Fit.Kind.MAIN ? Icons.APP : Icons.ARCHIVE, words(i), Texts.size(i.part.size)));
        }
        return l;
    }

    @Override
    View files() {
        LinearLayout l = k.column(k.head("Backup"));
        AppFile a = app();
        long size = 0;
        if (a != null) for (File f : a.large) size += f.length();
        String what = a == null || a.parts.size() == 1 ? "The app" : "The app with all of its parts";
        Row r = k.row(Icons.PACK, a == null || a.large.isEmpty() ? what : what + " and " + Texts.count(a.large.size(), "large file", "large files") + " (" + Texts.size(size) + ")",
                "What you have saved in it isn't included: Android shows that to no other app");
        l.addView(r);
        if (a != null && a.large.isEmpty() && !AppsSource.seesLarge()) {
            l.addView(k.row(Icons.INFO, "Large files may be missing", "Some games have files in Android/obb. " + Phone.us() + " only sees them once you have allowed it to install apps, and after a new start"));
        }
        return l;
    }

    @Override
    View more() {
        LinearLayout l = k.column(k.head("More about it"));
        long first = facts.installed.firstInstallTime, last = facts.installed.lastUpdateTime;
        if (!facts.system()) l.addView(k.row(Icons.CLOCK, "Installed " + Texts.exactly(first), last > first ? "Updated " + Texts.exactly(last) : null));
        made(l);
        return l;
    }

    private AppFile app() {
        String path = apps.path(id[0]);
        return path == null ? null : apps.quick(path);
    }

    @Override
    void update() {
        boolean system = facts.system(), off = !facts.installed.applicationInfo.enabled;
        state.setText(off ? "Switched off in Android's settings" : system ? Phone.isUpdated(facts.installed.applicationInfo) ? "Came with this device, and was updated since" : "Came with this device" : "Installed");
        state.setTextColor(off ? k.look.warn : k.look.good);
        int n = facts.fit.lines.size();
        sum.setText((n == 1 ? "" : n + " parts, ") + Texts.size(facts.fit.size()));
        boolean open = start() != null;
        main.label(open ? "Open" : "Back up…").icon(open ? Icons.OPEN_WITH : Icons.PACK);
        second.label("Back up…").icon(Icons.PACK);
        second.setVisibility(open ? View.VISIBLE : View.GONE);
        changed();
    }

    // What the buttons do.

    private Intent start() {
        return Phone.start(id[0]);
    }

    @Override
    String stopper() {
        return "";
    }

    @Override
    void main() {
        Intent open = start();
        if (open != null) Deck.start(open, null);
        else backUp();
    }

    @Override
    void second() {
        backUp();
    }

    private void backUp() {
        String path = apps.path(id[0]);
        if (path != null) Apps.backUp(Collections.singletonList(path));
        else Say.it("This app isn't installed any more.");
    }

    @Override
    void fill(Menu m) {
        if (start() != null) m.add(Icons.OPEN_WITH, "Open", () -> Deck.start(start(), null));
        m.add(Icons.PACK, "Back up…", this::backUp);
        if (folder() != null) m.add(Icons.ARCHIVE, "Look inside", this::lookInside);
        m.add(Icons.SETTINGS, "Android's settings for the app", () -> Deck.start(Phone.page(id[0]), null));
        if (Apps.canGo(facts.installed.applicationInfo)) m.danger(Icons.TRASH, facts.system() ? "Uninstall its updates…" : "Uninstall…", null, () -> Removing.start(id[0], facts.label));
        else m.off(Icons.TRASH, "Uninstall…", "It came with this device");
    }
}
