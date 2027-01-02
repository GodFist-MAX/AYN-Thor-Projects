package dev.thorfiles.share;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.drawable.StateListDrawable;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.net.Emblem;
import dev.thorfiles.net.Fact;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Shares a folder over Wi-Fi. At first it is a form, and the other display says what the choices mean. While a folder is
 * shared, one display shows the guests the way in, and the other one who is there and what they take.
 */
final class ShareScreen extends Screen {
    private static final String[] RIGHTS = {"Look and download", "Also add files", "Also change and delete"};
    private static final int[] MINUTES = {5, 15, 30, 60, 180};
    /** In dp: the room at the sides of a column, the same where there is much of it, and from the number of a step to its text. */
    private static final int SIDE = 14, EDGE = 24, TEXT = 40;

    private boolean more;
    /** The networks that the device is in, or null before the first look. */
    private List<Local> networks;
    /** Which of the device's addresses the picture shows. */
    private int at;
    private long began;
    /** Whether the user gets to see the notification, as far as this screen says. */
    private boolean seen;
    /** Everything in one column. */
    private boolean narrow;

    /** The form or the lists, what stays below it, and what stands on the other display. */
    private FrameLayout main, foot, about;
    /** What is below "More" in the form. */
    private LinearLayout rest;
    private TextView state;
    /** What the right stick moves: the steps beside the picture, or else the form or the lists. */
    private ScrollView beside, around;
    private Rows<Guest> guests;
    private Rows<Transfer> running, over;
    private final Runnable look = this::look;

    @Override
    protected String title() {
        return "Wi-Fi sharing";
    }

    // Building.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(bottom == null ? top : bottom);
        boolean runs = Shares.now() != null;
        narrow = bottom == null && top.getResources().getConfiguration().screenWidthDp < 720;
        main = new FrameLayout(k.context);
        foot = new FrameLayout(k.context);
        about = new FrameLayout(top.getContext());
        LinearLayout inner = k.column(main);
        if (narrow) inner.addView(about, runs ? 0 : 1);
        around = k.scroll(inner);
        LinearLayout left = k.column(k.growDown(around), foot);
        left.setBackgroundColor(k.look.ground);
        about.setBackgroundColor(narrow ? k.look.ground : k.look.bar);
        if (bottom != null) {
            Kit.fill(top, about);
            Kit.fill(bottom, left);
        } else if (narrow) {
            Kit.fill(top, left);
        } else {
            LinearLayout both = new LinearLayout(k.context);
            both.addView(runs ? about : left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 3));
            both.addView(runs ? left : about, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2));
            Kit.fill(top, both);
        }
        fill();
        Stage s = Stage.of(left);
        if (s != null) s.messagesAbove(foot);
        Shares.watch(this::turned);
        look();
    }

    @Override
    protected void detach() {
        Work.never(look);
        Shares.watch(null);
        main = foot = about = null;
        beside = around = null;
        state = null;
        guests = null;
        running = over = null;
    }

    private void fill() {
        if (Shares.now() == null) {
            fillForm();
            fillMeaning();
        } else {
            fillGuests();
            fillWays();
        }
        fillFoot();
    }

    /** A sharing has begun or ended, or is about to. */
    private boolean turned() {
        if (main == null) return false;
        if ((Shares.now() != null) == (guests != null)) {
            keep(foot, this::fillFoot);
            return isFront();
        }
        began = SystemClock.uptimeMillis();
        at = 0;
        again();
        changed();
        return isFront();
    }

    /** What changes by itself is looked at again and again while somebody can see it. */
    private void look() {
        if (main == null) return;
        Work.never(look);
        Sharing s = Shares.now();
        if (Deck.shows()) {
            if (s != null) follow(s);
            else Work.run(stop -> LocalNetworks.now(), this::found, e -> { });
            if (s == null && seen != ShareService.shows(about.getContext())) keep(about, this::fillMeaning);
        }
        Work.later(s != null ? 500 : 3000, look);
    }

    private void found(List<Local> now) {
        if (now.equals(networks)) return;
        networks = now;
        if (about == null || Shares.now() != null) return;
        keep(about, this::fillMeaning);
        keep(foot, this::fillFoot);
    }

    // Before it starts.

    private void fillForm() {
        Kit k = Kit.of(main);
        LinearLayout l = k.column();
        k.pad(l, SIDE, 10);
        TextView head = k.text(Type.TITLE, title());
        head.setPadding(k.dp(4), k.dp(4), k.dp(4), k.dp(12));
        head.setAccessibilityHeading(true);
        l.addView(head);

        Spot folder = Shares.folder();
        l.addView(k.card(k.link(Icons.FOLDER, folder == null ? "Choose a folder" : folder.name(),
            folder == null ? "Guests see this one and nothing else" : folder.source.name() + folder.path, () -> choose(() -> { }))));
        l.addView(k.gap(8));
        l.addView(k.choice("Guests can", null, RIGHTS, Shares.rights().ordinal(), i -> change(() -> Shares.PREFS.put("rights", i))));
        l.addView(k.toggle("Web page", "For the browser of any phone or computer", Shares.web(), b -> change(() -> Shares.PREFS.put("web", b))));
        l.addView(k.toggle("FTP", "For file managers and FTP programs", Shares.ftp(), b -> change(() -> Shares.PREFS.put("ftp", b))));
        l.addView(k.toggle("Encryption", Shares.encrypted() ? "Browsers warn once about the certificate" : "Without it, others in the network can read along",
            Shares.encrypted(), b -> change(() -> Shares.PREFS.put("encrypted", b))));

        l.addView(k.gap(4));
        rest = k.column();
        l.addView(k.line(k.flatButton(more ? Icons.CHEVRON_UP : Icons.CHEVRON_DOWN, "More", () -> {
            change(() -> more = !more);
            if (more) rest.post(() -> rest.requestRectangleOnScreen(new Rect(0, 0, rest.getWidth(), rest.getHeight() + k.dp(8))));
        })));
        if (more) {
            String[] times = new String[MINUTES.length];
            int chosen = 1;
            for (int i = 0; i < times.length; i++) {
                times[i] = Texts.about(MINUTES[i] * 60_000L);
                if (MINUTES[i] == Shares.minutes()) chosen = i;
            }
            rest.addView(k.choice("Ends without use after", null, times, chosen, i -> change(() -> Shares.PREFS.put("minutes", MINUTES[i]))));
            rest.addView(k.toggle("Hidden files", "Those with a dot before the name", Shares.hidden(), b -> change(() -> Shares.PREFS.put("hidden", b))));
            rest.addView(k.toggle("The same code each time", "For devices that remember it", Shares.sameCode(), b -> change(() -> Shares.sameCode(b))));
        }
        l.addView(rest);
        Kit.fill(main, l);
    }

    /** What the choices mean, in whole sentences. */
    private void fillMeaning() {
        Kit k = Kit.of(about);
        LinearLayout facts = k.card();
        k.pad(facts, 14, 10);
        switch (Shares.rights()) {
            case READ:
                facts.addView(new Fact(k, Icons.EYE, k.look.good, "Guests can look at everything in this folder and download it. They can't change anything."));
                break;
            case ADD:
                facts.addView(new Fact(k, Icons.UPLOAD, k.look.good, "Guests can download everything and add files and folders. What is there already stays as it is."));
                break;
            case ALL:
                facts.addView(new Fact(k, Icons.WARNING, k.look.warn, "Guests can also rename, replace and delete what is in this folder. Nothing of it goes to the trash."));
                break;
            default: throw new AssertionError(Shares.rights());
        }
        facts.addView(new Fact(k, Icons.KEY, k.look.dim, "Only devices in the same network get in, and only with the code that appears here."));
        if (Shares.encrypted()) {
            facts.addView(new Fact(k, Icons.LOCK, k.look.good, "Everything is encrypted. This device makes the certificate for it itself, so browsers warn at the first visit."));
        } else {
            facts.addView(new Fact(k, Icons.UNLOCK, k.look.warn, "Nothing is encrypted. Others in the network could read the code and the files. At home that is mostly fine, in a hotel it isn't."));
        }
        seen = ShareService.shows(k.context);
        facts.addView(new Fact(k, Icons.CLOCK, k.look.dim, "It ends when you stop it, or by itself after " + Texts.about(Shares.minutes() * 60_000L) + " without use."
            + (seen ? " It goes on while you use other apps." : "")));
        if (!seen && Shares.PREFS.is("asked", false)) {
            facts.addView(new Fact(k, Icons.WARNING, k.look.warn, "It also ends when you leave this app, because its notifications are off."));
            facts.addView(k.line(k.gap(38), k.button("Turn them on", () -> Deck.start(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, k.context.getPackageName()), null))));
        }

        Spot folder = Shares.folder();
        LinearLayout titles = k.column(k.text(Type.TITLE, folder == null ? "A folder for devices near by" : "“" + folder.name() + "” for devices near by"));
        TextView where = k.text(Type.BODY, networks == null ? "" : networks.isEmpty() ? "This device is in no local network now." : "This device is " + addresses(networks) + " in the network.",
            networks != null && networks.isEmpty() ? k.look.warn : k.look.dim);
        where.setPadding(0, k.dp(5), 0, 0);
        titles.addView(where);
        LinearLayout l = k.column(k.line(new Emblem(k, Icons.WIFI, k.accent), k.gap(14), k.grow(titles)), k.gap(16), facts);
        k.pad(l, 22, 20);
        show(k, l);
    }

    private static String addresses(List<Local> all) {
        List<String> s = new ArrayList<>();
        for (Local l : all) s.add(l.host());
        return String.join(" and ", s);
    }

    private void show(Kit k, View v) {
        Kit.fill(about, narrow ? v : k.scroll(v));
    }

    private void change(Runnable change) {
        change.run();
        if (main == null) return;
        keep(main, this::fillForm);
        keep(about, this::fillMeaning);
        keep(foot, this::fillFoot);
    }

    /** Builds views again, and the focus stays where it was. */
    private static void keep(ViewGroup in, Runnable build) {
        Stage s = Stage.of(in);
        int[] focus = s == null ? null : s.focusIn(in);
        build.run();
        if (s != null) s.focusAt(in, focus);
    }

    private void choose(Runnable then) {
        Deck.chooseFolder("Folder to share", Shares.folder(), spot -> {
            if (!Shares.fits(spot.source)) {
                new Ask("Only folders of this device").icon(Icons.FOLDER)
                    .text("Folders on servers, in archives and in private places can't be shared. Copy the files to a folder of this device first.")
                    .main("Choose another folder", () -> choose(then)).cancel("Cancel").show();
                return;
            }
            change(() -> Shares.folder(spot));
            then.run();
        });
    }

    private void start() {
        Spot folder = Shares.folder();
        if (folder == null) {
            choose(this::start);
            return;
        }
        if (!Shares.web() && !Shares.ftp()) {
            new Ask("Guests have no way in").icon(Icons.WIFI).text("Turn on the web page or FTP. The web page works with every device.")
                .main("Turn on the web page", () -> {
                    change(() -> Shares.PREFS.put("web", true));
                    start();
                }).cancel("Cancel").show();
            return;
        }
        if (ShareService.shows(Deck.context()) || Shares.PREFS.is("asked", false)) {
            Shares.start(folder);
            return;
        }
        new Ask("Show it in the notifications?").icon(Icons.INFO)
            .text("While the folder is shared, a notification says so and has a button that stops it. Without the notification, the sharing ends as soon as you leave the app.")
            .main("Allow notifications", () -> {
                Shares.PREFS.put("asked", true);
                Deck.permission(Manifest.permission.POST_NOTIFICATIONS, yes -> Shares.start(folder));
            }).button("Without them", () -> {
                Shares.PREFS.put("asked", true);
                Shares.start(folder);
            }).cancel("Cancel").show();
    }

    // While it runs.

    /** The way in, large enough to be read from the other side of a table. */
    private void fillWays() {
        Kit k = Kit.of(about);
        Sharing s = Shares.now();
        List<String> web = s.webAddresses(), ftp = s.ftpAddresses();

        LinearLayout steps = k.column();
        List<String> all = web.isEmpty() ? ftp : web;
        if (all.size() > 1) {
            Chips c = k.chips(false, on -> {
                at = Integer.parseInt(on.iterator().next());
                keep(about, this::fillWays);
            });
            for (int i = 0; i < all.size(); i++) c.add(Integer.toString(i), all.get(i).replaceAll(".*//|:\\d+$", ""), null, i == at);
            steps.addView(step(k, 1, "Bring the other device into the same network. This one is in " + all.size() + ", so choose which:", c));
        } else {
            steps.addView(step(k, 1, "Bring the other device into the same network.", null));
        }
        String code = s.code().substring(0, 3) + " " + s.code().substring(3);
        OwnCertificate own = s.plan.certificate;
        String tls = own == null ? "" : " Choose explicit TLS as the encryption.";
        double width = about.getResources().getConfiguration().screenWidthDp * (narrow || Deck.onBoth() ? 1 : 0.6);
        // The picture stands beside the steps if that leaves enough room for them, and then takes three parts of eight.
        boolean aside = !web.isEmpty() && width >= 560;
        int edge = narrow ? SIDE : EDGE, room = k.dp((aside ? (width - edge) * 5 / 8 : width) - 2 * edge - TEXT);
        if (!web.isEmpty()) {
            steps.addView(step(k, 2, "Scan the picture with its camera, or type this into its browser:", address(k, web.get(at), 1.55, room)));
            steps.addView(step(k, 3, "When the page asks for it, enter this code:", k.text(Type.MONO_HUGE, code, k.accent)));
        } else {
            steps.addView(step(k, 2, "Enter this address in its FTP program:", address(k, ftp.get(at), 1.55, room)));
            steps.addView(step(k, 3, "Take any user name, and this code as the password." + tls, k.text(Type.MONO_HUGE, code, k.accent)));
        }
        if (!web.isEmpty() && !ftp.isEmpty()) {
            steps.addView(new Fact(k, Icons.PLUG, k.look.dim, "For FTP programs, with any user name and the code as the password." + tls));
            steps.addView(under(k, address(k, ftp.get(at), 1.1, room)));
        }
        if (own != null) {
            steps.addView(new Fact(k, Icons.SHIELD, k.look.dim, "The other device warns at the first visit, because this device has made its certificate itself. "
                + "It is the right one if this is its SHA-256 fingerprint:"));
            // A line may end after each pair.
            steps.addView(under(k, k.text(Type.MONO, own.fingerprint().replace(":", ":\u200b"))));
        }

        LinearLayout l = k.column();
        if (!aside) {
            if (!web.isEmpty()) {
                l.setGravity(Gravity.CENTER_HORIZONTAL);
                l.addView(new QrView(k, s.link(web.get(at))), new LinearLayout.LayoutParams(k.dp(210), k.dp(210)));
                l.addView(k.gap(16));
            }
            l.addView(steps);
            if (!narrow) l.setGravity(Gravity.CENTER_VERTICAL);
            k.pad(l, narrow ? edge : 2 * edge, edge);
            show(k, l);
            return;
        }
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setPadding(k.dp(edge), 0, 0, 0);
        l.setGravity(narrow ? Gravity.TOP : Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams picture = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3);
        picture.topMargin = narrow ? k.dp(18) : 0;
        l.addView(new QrView(k, s.link(web.get(at))), picture);
        k.pad(steps, edge, 18);
        steps.setGravity(Gravity.CENTER_VERTICAL);
        beside = narrow ? null : k.scroll(steps);
        l.addView(narrow ? steps : beside, new LinearLayout.LayoutParams(0, narrow ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT, 5));
        Kit.fill(about, l);
    }

    /** In one line, this many times as large as other text, and smaller if there is no room for that. A press copies it. */
    private static View address(Kit k, String s, double times, int room) {
        TextView t = k.text(Type.MONO, s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, t.getTextSize() * (float) times);
        float need = t.getPaint().measureText(s);
        // Letters don't get smaller in quite the same way as their size.
        if (need > room) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, t.getTextSize() * room / need * 0.97f);
        StateListDrawable back = new StateListDrawable();
        back.addState(new int[] {android.R.attr.state_pressed}, k.box(k.look.tint(k.accent), 8));
        t.setBackground(back);
        t.setContentDescription("Copy " + s);
        t.setOnClickListener(v -> {
            Deck.context().getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Address", s));
            Say.it("The address is copied. The code is not in it.");
        });
        // The ring around it has room, and the text stands in line with the others all the same.
        t.setPadding(k.dp(8), k.dp(5), k.dp(8), k.dp(5));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(-k.dp(8), 0, -k.dp(8), 0);
        t.setLayoutParams(p);
        return t;
    }

    /** Where the text of a {@link Fact} stands. */
    private static View under(Kit k, View v) {
        LinearLayout l = k.column(v);
        l.setPadding(k.dp(38), 0, 0, k.dp(4));
        return l;
    }

    private static View step(Kit k, int n, String what, View value) {
        TextView number = k.text(Type.HEAD, Integer.toString(n), k.look.onTint(k.accent));
        number.setBackground(k.box(k.look.tint(k.accent), 14));
        number.setGravity(Gravity.CENTER);
        number.setLayoutParams(new LinearLayout.LayoutParams(k.dp(28), k.dp(28)));
        LinearLayout text = k.column(k.text(Type.BODY, what));
        text.setPadding(0, k.dp(5), 0, 0);
        if (value != null) {
            text.addView(k.gap(value.isClickable() ? 1 : 5));
            text.addView(value);
        }
        LinearLayout l = k.line(number, k.gap(TEXT - 28), k.grow(text));
        l.setGravity(Gravity.TOP);
        l.setPadding(0, 0, 0, k.dp(15));
        return l;
    }

    private void fillGuests() {
        Kit k = Kit.of(main);
        TextView head = k.text(Type.TITLE, Shares.title());
        head.setAccessibilityHeading(true);
        state = k.text(Type.BODY, "", k.look.dim);
        state.setPadding(0, k.dp(5), 0, 0);
        LinearLayout titles = k.column(head, state);
        titles.setPadding(k.dp(4), k.dp(4), k.dp(4), k.dp(8));
        guests = new Rows<>(k, "Nobody is here yet.", this::newGuest, this::fillGuest);
        running = new Rows<>(k, "No file now.", this::newTransfer, this::fillTransfer);
        over = new Rows<>(k, "No file yet.", this::newTransfer, this::fillTransfer);
        LinearLayout l = k.column(titles, k.head("Guests"), guests.list, k.head("On the way"), running.list, k.head("Done"), over.list);
        k.pad(l, SIDE, 10);
        Kit.fill(main, l);
    }

    private void follow(Sharing s) {
        if (state == null) return;
        String can = RIGHTS[s.plan.rights.ordinal()];
        can = "Guests can " + Character.toLowerCase(can.charAt(0)) + can.substring(1) + ". Ends in " + Texts.about(s.left()) + " if nobody uses it.";
        if (!can.contentEquals(state.getText())) state.setText(can);

        guests.show(Shares.guests());
        Map<Object, Transfer> now = new LinkedHashMap<>(), before = new LinkedHashMap<>();
        for (Transfer t : s.transfers()) (t.state() == Transfer.State.RUNNING ? now : before).put(t, t);
        running.show(now);
        over.show(before);
    }

    private Row newGuest(Guest g) {
        boolean ftp = g.program().equals("FTP");
        return Kit.of(main).row(ftp ? Icons.PLUG : Icons.WIFI, ftp ? "An FTP program" : g.program(), g.address()).run(() -> sendAway(g));
    }

    private void fillGuest(Row r, Guest g) {
        r.end(System.currentTimeMillis() - g.seen() < 60_000 ? "Now" : Texts.when(g.seen()));
    }

    private void sendAway(Guest g) {
        new Ask("Send this guest away?").icon(Icons.WIFI)
            .text(g.program() + " at " + g.address() + " gets no answer any more until you stop the sharing. What it has downloaded stays there.")
            .danger("Send away", () -> {
                Sharing s = Shares.now();
                if (s != null) Work.run(() -> s.ban(g));
            }).cancel("Let it stay").show();
    }

    private Row newTransfer(Transfer t) {
        return Kit.of(main).row(t.in ? Icons.DOWNLOADS : Icons.UPLOAD, t.name, "").run(() -> lead(t));
    }

    private void fillTransfer(Row r, Transfer t) {
        Kit k = Kit.of(r);
        String who = (t.in ? " from " : " to ") + (t.guest.program().equals("FTP") ? "FTP at " + t.guest.address() : t.guest.program());
        long size = t.size(), done = t.done();
        switch (t.state()) {
            case RUNNING:
                r.note(Texts.size(done) + (size < 0 ? "" : " of " + Texts.size(size)) + who).noteInk(0).end("").part(size > 0 ? (double) done / size : -1);
                break;
            case DONE:
                r.note(Texts.size(Math.max(done, size)) + who).noteInk(0).end(Texts.when(t.when())).part(-1);
                break;
            case BROKEN:
                r.note("Stopped at " + Texts.size(done) + who).noteInk(k.look.warn).end(Texts.when(t.when())).part(-1);
                break;
            default: throw new AssertionError(t.state());
        }
    }

    /** To the file that a guest took or brought. What didn't arrive whole isn't there. */
    private static void lead(Transfer t) {
        Sharing s = Shares.now();
        if (s == null) return;
        boolean whole = !t.in || t.state() == Transfer.State.DONE;
        Spot file = new Spot(s.plan.source, whole ? t.path : FilePath.parent(t.path));
        Deck.showItem(file);
    }

    private void stop() {
        // The same button has just started it, and a press that comes twice would end it again.
        if (SystemClock.uptimeMillis() - began >= 1000) askStop();
    }

    /** Ends it, and asks first if that would cut something off. */
    static void askStop() {
        Sharing s = Shares.now();
        if (s == null) return;
        int n = 0;
        for (Transfer t : s.transfers()) if (t.state() == Transfer.State.RUNNING) n++;
        if (n == 0) {
            Shares.stop();
            return;
        }
        new Ask("Stop now?").icon(Icons.WIFI).text(Texts.count(n, "file is", "files are") + " still on the way and would break off.")
            .danger("Stop sharing", Shares::stop).cancel("Go on").show();
    }

    // Both.

    @Override
    protected View first(boolean second) {
        // What stands above this screen, such as the line about the sharing, would be the first thing otherwise.
        if (main == null || second != Deck.onBoth()) return null;
        View v = Stage.firstIn(main);
        return v != null ? v : Stage.firstIn(foot);
    }

    private void fillFoot() {
        Kit k = Kit.of(foot);
        LinearLayout l = k.column();
        l.setBackgroundColor(k.look.bar);
        k.pad(l, SIDE, 9);
        if (Shares.now() != null) {
            l.addView(k.flow(k.mainButton(Icons.STOP, "Stop sharing", this::stop)));
        } else if (Shares.starting()) {
            l.addView(k.bar(-1));
            l.addView(k.gap(8));
            l.addView(k.text(Type.BODY, "Starting…"));
        } else {
            if (Shares.why() != null) l.addView(new Fact(k, Icons.WARNING, k.look.warn, Shares.why()));
            Btn start = k.mainButton(Icons.WIFI, "Start sharing", this::start);
            Flow buttons = k.flow(start);
            if (networks != null && networks.isEmpty()) {
                buttons.addView(k.button(Icons.SETTINGS, "Wi-Fi settings", () -> Deck.start(new Intent(Settings.Panel.ACTION_WIFI), null)));
            }
            l.addView(buttons);
        }
        Kit.fill(foot, l);
        changed();
    }

    @Override
    protected boolean press(Press p) {
        if (!p.is(Press.Key.X) || Shares.starting()) return false;
        if (Shares.now() == null) start();
        else stop();
        return true;
    }

    /** Nothing in the steps can have the focus, so only the stick gets to those that there is no room for. */
    @Override
    protected boolean stick(float dx, float dy) {
        for (ScrollView v : new ScrollView[] {beside, around}) {
            if (v == null || !v.canScrollVertically(dy > 0 ? 1 : -1)) continue;
            v.scrollBy(0, Math.round(dy));
            return true;
        }
        return false;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return Hints.of();
        if (Shares.starting()) return Hints.of("B", "Back");
        return Hints.of("X", Shares.now() == null ? "Start sharing" : "Stop sharing", "B", "Back");
    }

    /** Rows that stay for as long as what they are about, so that neither the focus nor the scrolling moves. */
    private static final class Rows<T> {
        interface Maker<T> {
            Row make(T of);
        }

        final LinearLayout list;
        private final TextView none;
        private final Maker<T> maker;
        private final BiConsumer<Row, T> filler;
        private final Map<Object, Row> rows = new HashMap<>();

        Rows(Kit k, String empty, Maker<T> maker, BiConsumer<Row, T> filler) {
            this.maker = maker;
            this.filler = filler;
            none = k.text(Type.BODY, empty, k.look.dim);
            none.setPadding(k.dp(14), k.dp(10), k.dp(14), k.dp(10));
            list = k.card(none);
        }

        /** @param all what stays the same about each of them, and it itself */
        void show(Map<?, T> all) {
            rows.entrySet().removeIf(e -> {
                if (all.containsKey(e.getKey())) return false;
                list.removeView(e.getValue());
                return true;
            });
            if (all.isEmpty() != (none.getParent() != null)) {
                if (all.isEmpty()) list.addView(none);
                else list.removeView(none);
            }
            int i = 0;
            for (Map.Entry<?, T> e : all.entrySet()) {
                Row r = rows.get(e.getKey());
                if (r == null) {
                    r = maker.make(e.getValue());
                    rows.put(e.getKey(), r);
                    list.addView(r, Math.min(i, list.getChildCount()));
                }
                filler.accept(r, e.getValue());
                i++;
            }
        }
    }
}
