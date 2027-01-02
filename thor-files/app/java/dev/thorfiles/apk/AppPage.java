package dev.thorfiles.apk;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.FolderFile;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What an app is, who made it, what it may do and what it consists of. */
abstract class AppPage extends Screen {
    interface From {
        Facts read(Stop stop) throws IOException;
    }

    final Spot file;
    private final From from;
    private final Closeable watching;
    private StopSwitch reading;
    private Exception fault;
    /** Null until it is read. */
    Facts facts;

    Kit k;
    TextView state, sum;
    LinearLayout warnings;
    Btn main, second;

    AppPage(Spot file, From from) {
        this.file = file;
        this.from = from;
        watching = Phone.onChange(id -> {
            if (facts != null && id.equals(facts.apk.id)) different();
        });
        read();
    }

    final void read() {
        if (reading != null) reading.stop();
        reading = Work.run(stop -> {
            Facts f = Deck.ask(file.source, () -> from.read(stop), stop);
            Work.main(() -> got(f, stop));
            return null;
        }, x -> { }, e -> {
            fault = e;
            again();
        });
    }

    private void got(Facts f, Stop stop) {
        if (!isOpen() || stop.stopped()) {
            letGo(f);
            return;
        }
        if (facts != null) letGo(facts);
        facts = f;
        fault = null;
        again();
        ready();
    }

    private static void letGo(Facts f) {
        Work.run(() -> {
            try {
                f.close();
            } catch (IOException e) {
                // Nothing was written, so nothing can be lost.
            }
        });
    }

    /** Runs once the facts are there. */
    abstract void ready();

    /** Runs when Android says that something about this app is different. */
    abstract void different();

    abstract View origin();

    abstract View parts();

    abstract View files();

    abstract View more();

    /** Says again what may have changed. */
    abstract void update();

    abstract void main();

    abstract void second();

    /** Why the main button is off, in one sentence. */
    abstract String stopper();

    abstract void fill(Menu m);

    @Override
    protected boolean both() {
        return false;
    }

    @Override
    protected String title() {
        return facts == null ? file.name() : facts.label;
    }

    @Override
    protected Spot spot() {
        return file;
    }

    @Override
    protected void closed() {
        reading.stop();
        if (facts != null) letGo(facts);
        try {
            watching.close();
        } catch (IOException e) {
            Say.failed(e);
        }
    }

    @Override
    protected List<Hints.Hint> hints(boolean shifted) {
        return facts == null || main == null ? Hints.of("B", "Back") : Hints.of("X", main.getContentDescription().toString(), "Y", "Menu", "B", "Back");
    }

    @Override
    protected boolean press(Press p) {
        if (facts == null) return false;
        if (p.is(Press.Key.X)) {
            if (main.isEnabled()) main();
            else Say.it(stopper());
            return true;
        }
        if (p.is(Press.Key.Y)) {
            Menu m = new Menu(facts.label).note("Version " + facts.version);
            if (facts.icon != null) m.picture(facts.icon);
            else m.icon(Icons.APP, 0);
            fill(m);
            m.show();
            return true;
        }
        return false;
    }

    @Override
    protected View first(boolean shifted) {
        return main != null && main.isEnabled() ? main : null;
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        k = Kit.of(top);
        top.setBackgroundColor(k.look.ground);
        if (facts == null) {
            Kit.fill(top, fault == null ? k.empty(Icons.APP, "Looking into it", file.name(), null)
                    : k.empty(Icons.WARNING, "This app can't be read", Say.why(fault), folder() == null ? null : k.button(Icons.ARCHIVE, "Look inside", this::lookInside)));
            return;
        }
        boolean wide = k.context.getResources().getConfiguration().screenWidthDp >= 720;
        warnings = k.column();
        View wants = wants(), origin = origin(), parts = parts(), files = files(), more = more();
        LinearLayout body;
        if (wide) {
            LinearLayout l = k.line(k.grow(k.column(wants)), k.gap(20), k.grow(k.column(origin, parts, files, more)));
            l.setGravity(Gravity.TOP);
            body = k.column(warnings, l);
        } else {
            body = k.column(warnings, origin, wants, parts, files, more);
        }
        sum = k.text(Type.NOTE, "", k.look.dim);
        second = k.button("", this::second);
        main = k.mainButton(Icons.APP, "", this::main);
        LinearLayout end = k.line(k.grow(sum), k.gap(12), second, k.gap(8), main);
        end.setBackgroundColor(k.look.bar);
        Kit.fill(top, k.column(k.pad(head(), 16, 10), k.growDown(k.scroll(k.pad(body, 16, 4))), k.pad(end, 16, 8)));
        update();
    }

    private View head() {
        state = k.text(Type.NOTE, "");
        TextView name = k.text(Type.TITLE, facts.label);
        name.setAccessibilityHeading(true);
        LinearLayout texts = k.column(name, k.text(Type.NOTE, "Version " + facts.version + " · " + facts.apk.id, k.look.dim), state);
        if (facts.icon == null) return k.line(k.grow(texts));
        ImageView v = new ImageView(k.context);
        v.setImageBitmap(facts.icon);
        v.setLayoutParams(new LinearLayout.LayoutParams(k.dp(56), k.dp(56)));
        return k.line(v, k.gap(14), k.grow(texts));
    }

    private View wants() {
        Grants g = facts.grants;
        LinearLayout l = k.column(k.head("What it may do"));
        if (!facts.apk.shared.isEmpty()) {
            l.addView(k.row(Icons.COPY, "It shares what it may do", g.partners.isEmpty() ? "With every app of the same maker that calls itself “" + Looks.plain(String.join(", ", facts.apk.shared)) + "”. None is installed"
                    : "What " + some(g.partners) + " may do, this app may do too, and the other way round"));
        }
        if (g.powers.isEmpty() && g.given.isEmpty() && g.asks.isEmpty()) {
            boolean none = g.gets.isEmpty() && g.closed.isEmpty() && g.others.isEmpty();
            l.addView(k.row(Icons.CHECK, "Nothing special", none ? "It asks for no permissions at all" : "It asks for no permission that could do much harm"));
        }
        group(l, "Only if you turn it on in Android's settings", g.powers);
        group(l, "As soon as it is installed, without a question", g.given);
        group(l, g.old ? "As soon as it is installed. Android shows you the switches when it first starts" : "It asks you before it does this", g.asks);
        fold(l, "Without asking", g.gets);
        fold(l, "Only for certain apps", g.closed);
        fold(l, "Not known here", g.others);
        return l;
    }

    /** “Clock”, “Notes”, “Mail” and 3 more. */
    private static String some(List<String> names) {
        int n = names.size(), shown = n <= 4 ? n : 3;
        return "“" + String.join("”, “", names.subList(0, shown)) + "”" + (shown < n ? " and " + (n - shown) + " more" : "");
    }

    private void group(LinearLayout l, String title, List<Grants.Grant> some) {
        if (some.isEmpty()) return;
        TextView t = k.text(Type.NOTE, title, k.look.dim);
        k.pad(t, 14, 6);
        l.addView(t);
        for (Grants.Grant g : some) l.addView(grant(g));
    }

    private void fold(LinearLayout l, String title, List<Grants.Grant> some) {
        if (some.isEmpty()) return;
        LinearLayout in = k.column();
        for (Grants.Grant g : some) in.addView(grant(g));
        l.addView(k.fold(title + " (" + some.size() + ")", false, in));
    }

    private Row grant(Grants.Grant g) {
        Row r = k.row(g.icon, g.title, g.note).end(end(g));
        r.run(() -> {
            Ask a = new Ask(g.title).icon(g.icon);
            if (g.note != null) a.text(g.note);
            a.mono(g.name);
            if (g.from != null) a.text(g.from);
            if (g.only != null) a.text(g.only);
            String more = more(g);
            if (more != null) a.text(more);
            a.main("OK", null).show();
        });
        return r;
    }

    /** One word about a permission, or null. */
    abstract String end(Grants.Grant g);

    /** A sentence more about it, or null. */
    abstract String more(Grants.Grant g);

    final void signers() {
        Signature s = facts.signed();
        Ask a = new Ask("Who signed it").icon(Icons.SHIELD);
        if (s.fault != null) a.text(s.fault);
        if (s.detail != null) a.mono(s.detail);
        for (X509Certificate c : s.signers) {
            a.text(Signature.owner(c) + "\nSince " + Texts.exactly(c.getNotBefore().getTime()));
            a.mono(Signature.sum(c));
        }
        a.text("Nobody checks the name in a signature. What counts is the long number: an update has to have the same one.");
        if (!s.signers.isEmpty()) {
            a.button("Copy the number", () -> Deck.context().getSystemService(ClipboardManager.class)
                    .setPrimaryClip(ClipData.newPlainText("SHA-256", Signature.sum(s.signers.get(0)))));
        }
        a.main("OK", null).show();
    }

    static String who(Signature s) {
        return Signature.owner(s.signers.get(0)) + (s.signers.size() > 1 ? " and " + (s.signers.size() - 1) + " more" : "");
    }

    static String words(Fit.Line i) {
        String s;
        switch (i.kind) {
            case MAIN: return "The app itself";
            case FEATURE: return "Extra “" + i.what + "”";
            case ASSETS: return "Files “" + i.what + "”";
            case PROCESSOR: s = "Code for " + i.what; break;
            case DENSITY: s = "Pictures in " + i.what; break;
            case TEXTURES: s = "Textures in " + i.what.toUpperCase(Locale.ROOT); break;
            case LANGUAGE: s = Languages.name(i.what, Locale.getDefault()); break;
            case OTHER: s = "“" + i.what + "”"; break;
            case UNUSABLE: return i.part.name;
            default: throw new IllegalStateException();
        }
        return i.of.isEmpty() ? s : s + ", for “" + i.of + "”";
    }

    /** What it was made for, and everything that it tells Android. */
    final void made(LinearLayout l) {
        Apk a = facts.apk;
        l.addView(k.row(Icons.INFO, "For " + Device.android(a.min) + " and newer", a.target == a.min ? null : "Made for " + Device.android(a.target)));
        List<String> cpus = new ArrayList<>();
        for (Fit.Line i : facts.fit.lines) {
            if (i.kind == Fit.Kind.PROCESSOR && !cpus.contains(i.what)) cpus.add(i.what);
            if (i.part.apk != null) for (String s : i.part.apk.processors) if (!cpus.contains(s)) cpus.add(s);
        }
        l.addView(k.row(Icons.INFO, cpus.isEmpty() ? "For every processor" : (cpus.size() == 1 ? "For the processor " : "For the processors ") + String.join(", ", cpus), "This device has " + String.join(", ", facts.device.processors)));
        if (a.debuggable) l.addView(k.row(Icons.WARNING, "Made for finding faults", "A computer with this device can look into it while it runs"));
        l.addView(k.link(Icons.CODE, "Its manifest", "All that it tells Android about itself · version code " + a.code, this::manifest));
    }

    private void manifest() {
        Deck.open(new XmlPage(facts.label, file, stop -> {
            try (ApkFile f = facts.bundle.base().open(stop)) {
                return XmlPage.text(f.file(Apk.MANIFEST, Apk.LARGEST_MANIFEST), f.file(Looks.TABLE, Looks.LARGEST_TABLE));
            }
        }));
    }

    final void warn(String s, int color) {
        warnings.addView(k.row(Icons.WARNING, s, null).icon(Icons.WARNING, color));
    }

    // Looking into it as a folder.

    final FolderFile folder() {
        return Registry.get().folderFile(file.source, FileItem.file(file.path, -1, -1));
    }

    final void lookInside() {
        FolderFile f = folder();
        if (f != null) Deck.lookInside(f, file);
    }
}
