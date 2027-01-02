package dev.thorfiles.apk;

import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Registry;
import dev.thorfiles.archive.PageBox;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Toggle;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** An app that comes as a file. Nothing gets installed before the user has seen this page and said yes. */
final class PackagePage extends AppPage {
    /** So long after the user went to Android's switch, they still want what they went there for. */
    private static final long SOON = 10 * 60_000;
    private static final int MANY = 5;

    private StopSwitch checking;
    private double checked = -1;
    private boolean busy, withFiles = true;
    /** When the user went to Android's switch for installing, or 0. */
    private long asked;
    /** What was chosen before Android ended the app, or null. */
    private Set<String> chosen;
    /** What came of the last try to install it. */
    private Installing.Outcome outcome;

    private LinearLayout sign;
    private Row signer;
    private Toggle languages;
    private final Map<Fit.Line, Toggle> toggles = new HashMap<>();

    /** @param saved what {@link #save} gave, or null */
    PackagePage(Spot file, List<FileItem> around, String saved) {
        super(file, stop -> Facts.read(file, around, stop));
        if (saved == null || saved.isEmpty()) return;
        List<String> l = Arrays.asList(saved.split("\n"));
        asked = Long.parseLong(l.get(0));
        withFiles = l.contains("+");
        chosen = new HashSet<>(l.subList(1, l.size()));
    }

    /** Android may end this app when the user lets it install others, and it has to come back to this page. */
    @Override
    protected String save() {
        if (facts == null) return "";
        StringBuilder b = new StringBuilder(Long.toString(asked));
        if (withFiles) b.append("\n+");
        for (Bundle.Part p : facts.fit.chosen()) b.append('\n').append(p.name);
        return b.toString();
    }

    @Override
    void ready() {
        if (chosen != null) {
            for (Fit.Line l : facts.fit.lines) if (l.free()) l.on = chosen.contains(l.part.name);
            chosen = null;
            again();
        }
        boolean goOn = asked != 0 && System.currentTimeMillis() - asked < SOON && Facts.canInstall();
        asked = 0;
        if (goOn) install();
        else if (facts.near()) check();
    }

    @Override
    void different() {
        Work.run(stop -> {
            facts.again();
            return null;
        }, x -> {
            if (isOpen()) again();
        }, Say::failed);
    }

    @Override
    protected void closed() {
        if (checking != null) checking.stop();
        super.closed();
    }

    // The views.

    @Override
    String end(Grants.Grant g) {
        return g.added ? "New" : null;
    }

    @Override
    String more(Grants.Grant g) {
        return !facts.grants.update ? null : g.added ? "The installed version doesn't ask for this." : g.allowed ? "The installed version has it." : "The installed version wants it too, and doesn't have it now.";
    }

    @Override
    View origin() {
        signer = k.row(Icons.SHIELD, "", "").run(this::signers);
        sign = k.column();
        return k.column(k.head("Who made it"), signer, sign);
    }

    @Override
    View parts() {
        LinearLayout l = k.column();
        toggles.clear();
        languages = null;
        List<Fit.Line> lines = facts.fit.lines;
        if (lines.size() == 1) return l;
        l.addView(k.head("Its parts for this device"));
        LinearLayout others = k.column();
        int out = 0, tongues = 0;
        for (Fit.Line i : lines) {
            if (i.fits) {
                l.addView(part(i));
            } else {
                others.addView(part(i));
                out++;
                if (i.kind == Fit.Kind.LANGUAGE) tongues++;
            }
        }
        if (tongues > 0) {
            languages = k.toggle("All languages", Texts.count(tongues, "more language", "more languages") + ", to choose from in the app or in Android's settings", false, b -> {
                facts.fit.languages(b);
                chosen();
            });
            l.addView(languages);
        }
        if (out > 0) l.addView(k.fold(Texts.count(out, "part", "parts") + " for other devices", false, others));
        if (facts.bundle.others() > 0) l.addView(k.row(Icons.INFO, Texts.count(facts.bundle.others(), "more file", "more files") + " for other devices", "They aren't shown here"));
        switches();
        return l;
    }

    private Row part(Fit.Line i) {
        String note = i.why + " · " + Texts.size(i.part.size);
        if (!i.free()) return k.row(i.kind == Fit.Kind.MAIN ? Icons.APP : Icons.WARNING, words(i), note);
        Toggle t = k.toggle(words(i), note, i.on, b -> {
            i.on = b;
            chosen();
        });
        toggles.put(i, t);
        return t;
    }

    private void switches() {
        boolean all = true;
        for (Map.Entry<Fit.Line, Toggle> e : toggles.entrySet()) {
            e.getValue().set(e.getKey().on);
            if (e.getKey().kind == Fit.Kind.LANGUAGE) all &= e.getKey().on;
        }
        if (languages != null) languages.set(all);
    }

    @Override
    View files() {
        LinearLayout l = k.column();
        List<Bundle.Extra> extras = facts.bundle.extras;
        if (extras.isEmpty()) return l;
        long size = 0;
        LinearLayout each = k.column();
        for (Bundle.Extra e : extras) {
            size += e.size;
            each.addView(k.row(Icons.DATABASE, FilePath.name(e.path), Texts.size(e.size) + " · goes to " + FilePath.parent(e.path)));
        }
        l.addView(k.head("Large files that belong to it"));
        l.addView(k.toggle("Put them in their place", Texts.count(extras.size(), "file", "files") + ", " + Texts.size(size) + ". The app won't run without them", withFiles, b -> {
            withFiles = b;
            update();
        }));
        l.addView(k.fold("Show them", false, each));
        return l;
    }

    @Override
    View more() {
        LinearLayout l = k.column(k.head("More about it"));
        made(l);
        return l;
    }

    // What changes while the page shows.

    private void chosen() {
        switches();
        update();
        if (facts.near()) check();
    }

    @Override
    void update() {
        if (facts == null || k == null) return;
        Signature s = facts.signed();
        update(s);
        List<String> wrong = facts.fit.faults();
        boolean other = foreign();
        warnings(wrong);

        String is = facts.installed == null ? null : Facts.version(facts.installed);
        state.setText(facts.state == Facts.State.NEW ? "Not installed" : other ? "Version " + is + " from somebody else is installed" : facts.state == Facts.State.UPDATE ? "Version " + is + " is installed"
                : facts.state == Facts.State.SAME ? "This version is installed" : "A newer version is installed: " + is);
        state.setTextColor(other ? k.look.bad : facts.state == Facts.State.OLDER ? k.look.warn : facts.state == Facts.State.NEW ? k.look.dim : k.look.good);

        boolean replace = facts.state == Facts.State.OLDER || other, open = start() != null;
        boolean off = !wrong.isEmpty() || s.fault != null || replace && facts.system();
        main.label(busy ? "Installing…" : open ? "Open" : off ? "Can't be installed" : replace ? "Replace…" : facts.state == Facts.State.UPDATE ? "Update" : facts.state == Facts.State.SAME ? "Install again" : "Install");
        main.icon(open ? Icons.OPEN_WITH : Icons.APP).enabled(!busy && (open || !off));
        second.label(open ? "Install again" : "Look inside").icon(open ? Icons.APP : Icons.ARCHIVE).enabled(!busy || !open);
        second.setVisibility(open ? off ? View.GONE : View.VISIBLE : folder() == null ? View.GONE : View.VISIBLE);
        sum.setText(facts.fit.sum() + (withFiles && !facts.bundle.extras.isEmpty() ? " and " + Texts.count(facts.bundle.extras.size(), "large file", "large files") : ""));
        changed();
    }

    private void warnings(List<String> wrong) {
        warnings.removeAllViews();
        if (outcome != null && outcome.why != null) {
            warnings.addView(k.row(Icons.WARNING, outcome.installed ? "Something is missing" : "Android didn't install it", outcome.why).noteInk(k.look.bad).icon(Icons.WARNING, k.look.bad));
            if (outcome.words != null) warnings.addView(k.pad(k.text(Type.MONO, outcome.words, k.look.dim), 66, 2));
            if (outcome.filesMissing) warnings.addView(k.pad(k.line(k.button(Icons.FOLDER, "Save them to a folder", this::saveFiles)), 66, 6));
        }
        if (facts.grants.system) {
            warn("It has the same signature as this device's Android. So it can do everything that Android can, and nobody asks you first. Only install it if it comes from the maker of this device.", k.look.bad);
        }
        for (String s : wrong.subList(0, Math.min(wrong.size(), MANY))) warn(s, k.look.bad);
        for (String s : facts.bundle.notes) warn(s, k.look.warn);
        for (String s : facts.lacks.subList(0, Math.min(facts.lacks.size(), MANY))) warn("This device doesn't have “" + s + "”, and the app says that it needs that.", k.look.warn);
        int more = Math.max(0, wrong.size() - MANY) + Math.max(0, facts.lacks.size() - MANY), added = facts.grants.added();
        if (more > 0) warn(Texts.count(more, "more thing", "more things") + " of this kind.", k.look.warn);
        if (facts.grants.old && !facts.grants.asks.isEmpty()) {
            warn("It was made for " + Device.android(facts.apk.target) + ". Apps from that time get what they want as soon as they are installed.", k.look.warn);
        }
        if (added > 0) warn("This version wants more than the installed one: " + Texts.count(added, "permission", "permissions") + " more.", k.look.warn);
    }

    private void update(Signature s) {
        boolean runs = checking != null;
        signer.title(s.signers.isEmpty() ? s.fault == null ? "Nobody signed it" : "No valid signature" : who(s));
        signer.note(s.fault != null ? s.fault : s.checked ? "Checked: nobody changed it since they signed it" : runs ? "Checking whether anybody changed it since…" : "Not checked yet. Android checks it before it installs it");
        signer.noteInk(s.fault != null ? k.look.bad : s.checked ? k.look.good : 0);
        signer.icon(s.fault != null ? Icons.WARNING : Icons.SHIELD, s.fault != null ? k.look.bad : s.checked ? k.look.good : k.look.text);
        signer.part(runs && checked >= 0 ? checked : -1);
        sign.removeAllViews();
        if (s.fault == null && !s.checked && !runs) sign.addView(k.pad(k.line(k.button(Icons.SHIELD, "Check it now", this::check)), 66, 4));
        if (facts.installed != null && s.fault == null) {
            if (s.follows(facts.owners)) sign.addView(k.row(Icons.CHECK, "The same signature as the installed app", null).icon(Icons.CHECK, k.look.good));
            else if (s.checked) sign.addView(k.row(Icons.WARNING, "The installed app was signed by somebody else", "Android won't put this one over it. One of them may be a fake").icon(Icons.WARNING, k.look.bad));
        }
        if (!s.signers.isEmpty() && Signature.debug(s.signers.get(0))) {
            sign.addView(k.row(Icons.WARNING, "Signed with a key for trying things out", "Everybody can have such a key. It says nothing about who made the app").icon(Icons.WARNING, k.look.warn));
        }
    }

    private void check() {
        if (checking != null || facts.signed().checked || facts.signed().fault != null) return;
        checked = 0;
        long[] told = {0};
        checking = Work.run(stop -> {
            facts.check(part -> {
                long now = System.nanoTime();
                if (now - told[0] < 60_000_000) return;
                told[0] = now;
                Work.main(() -> {
                    checked = part;
                    if (signer != null && checking != null) signer.part(part);
                });
            }, stop);
            return null;
        }, x -> {
            checking = null;
            if (facts.stale()) different();
            update();
            // More may have been chosen in the meantime.
            check();
        }, e -> {
            checking = null;
            update();
            Say.failed(e);
        });
        if (signer != null) update(facts.signed());
    }

    // What the buttons do.

    @Override
    String stopper() {
        if (busy) return "It is being installed.";
        List<String> wrong = facts.fit.faults();
        if (!wrong.isEmpty()) return wrong.get(0);
        String s = facts.signed().fault;
        return s != null ? s : "The installed app came with this device. It can't be replaced by this one.";
    }

    /** What opens it, if this very version is installed already. */
    private Intent start() {
        return facts.state == Facts.State.SAME && facts.signed().fault == null && !foreign() ? Phone.start(facts.apk.id) : null;
    }

    /** Whether the installed app has the same name and comes from somebody else. */
    private boolean foreign() {
        Signature s = facts.signed();
        return facts.installed != null && s.checked && s.fault == null && !facts.related();
    }

    @Override
    void main() {
        Intent open = start();
        if (open != null) Deck.start(open, null);
        else if (facts.state == Facts.State.OLDER || foreign()) replace();
        else install();
    }

    @Override
    void second() {
        if (start() != null) install();
        else lookInside();
    }

    private void install() {
        if (busy) return;
        if (!Facts.canInstall()) {
            new Ask("Android wants to hear it from you").icon(Icons.SHIELD)
                    .text("Android only lets " + Phone.us() + " install apps if you allow it. It shows a switch for that next.\n\nAndroid may close " + Phone.us() + " when you turn it on. Then it comes back to this page.")
                    .main("Show me the switch", () -> {
                        asked = System.currentTimeMillis();
                        Deck.start(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + Deck.context().getPackageName())), (code, data) -> {
                            asked = 0;
                            if (isOpen() && Facts.canInstall()) install();
                        });
                    }).cancel("Not now").show();
            return;
        }
        busy = true;
        outcome = null;
        update();
        Installing.start(facts, withFiles ? facts.bundle.extras : new ArrayList<>(), o -> {
            busy = false;
            outcome = o;
            if (isOpen()) different();
        });
    }

    private void replace() {
        String s = facts.state == Facts.State.OLDER ? "Android doesn't go back to an older version." : "Android doesn't put an app over one that somebody else signed.";
        new Ask("Replace “" + PageBox.brief(facts.label) + "”?").icon(Icons.WARNING)
                .text(s + " The installed app has to go first, and everything that it has saved goes with it: settings, accounts, saved games.\n\nAfter that you can install this one.")
                .danger("Uninstall the old one", () -> Removing.start(facts.apk.id, facts.label)).cancel("Keep it").show();
    }

    private void saveFiles() {
        Deck.chooseFolder("Save the large files to", file.up(), to -> {
            List<String> paths = new ArrayList<>();
            for (Bundle.Extra e : facts.bundle.extras) paths.add(e.spot.path);
            FileSource from = facts.bundle.extras.get(0).spot.source;
            Registry.get().jobs().copy(from, paths, to.source, to.path);
        });
    }

    @Override
    void fill(Menu m) {
        String id = facts.apk.id;
        if (main.isEnabled()) m.add(Icons.APP, main.getContentDescription().toString(), this::main);
        if (!busy && !main.isEnabled()) m.add(Icons.APP, "Try to install it anyway", this::install);
        if (facts.installed != null) {
            if (Phone.start(id) != null && facts.state != Facts.State.SAME) m.add(Icons.OPEN_WITH, "Open the installed version", () -> Deck.start(Phone.start(id), null));
            m.add(Icons.SETTINGS, "Android's settings for the app", () -> Deck.start(Phone.page(id), null));
            if (!busy) m.danger(Icons.TRASH, "Uninstall…", null, () -> Removing.start(id, facts.label));
        }
        if (folder() != null) m.add(Icons.ARCHIVE, "Look inside", this::lookInside);
    }
}
