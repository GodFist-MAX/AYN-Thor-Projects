package dev.thorfiles.share;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Secrets;
import dev.thorfiles.app.Sign;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * The sharing that runs, if one does, and everything around it: the line on the displays and the notification, both with
 * a way to end it, and what keeps the device awake meanwhile. On the main thread.
 */
final class Shares {
    static final Prefs PREFS = Prefs.of("share");
    /** How often the line and the notification are looked after, in milliseconds. */
    private static final long STEP = 2000;
    private static final String CERTIFICATE = "share/certificate", CODE = "share/code";
    private static final Sign SIGN = new Sign(Icons.WIFI, () -> Deck.openTool(SharePart.TOOL)).onStop(ShareScreen::askStop);

    private static Sharing now;
    /** Held for as long as it is shared. */
    private static Spot shared;
    private static boolean starting, untold;
    /** Why it ended, and what the line and the notification say now. */
    private static String why, said;
    private static BooleanSupplier watcher;
    private static PowerManager.WakeLock awake;
    private static WifiManager.WifiLock radio;

    private Shares() {
    }

    /** Only what lies on the device itself: nothing private, nothing from a server, and no inside of an archive. */
    static boolean fits(FileSource s) {
        return !s.can().contains(Can.PRIVATE) && !s.can().contains(Can.FAR) && s.inside() == null && s.file("/") != null;
    }

    /** Null if nothing is shared. */
    static Sharing now() {
        return now;
    }

    static boolean starting() {
        return starting;
    }

    /** Why it ended by itself or couldn't start. Null if the user ended it. */
    static String why() {
        return why;
    }

    /** Hears on the main thread when a sharing begins or ends, and answers whether the user sees it there. Null for nobody. */
    static void watch(BooleanSupplier r) {
        watcher = r;
    }

    // The user's choices.

    /** The folder that is shared or that will be. Null if the user hasn't chosen one yet, or if it can't be found. */
    static Spot folder() {
        if (shared != null) return shared;
        try {
            Spot s = PREFS.has("folder") ? Spot.parse(PREFS.text("folder", "")) : null;
            return s != null && fits(s.source) ? s : null;
        } catch (IOException e) {
            return null; // A card that isn't in the device, for example.
        }
    }

    static void folder(Spot s) {
        PREFS.put("folder", s.save());
        why = null;
    }

    /** The chosen folder stays the chosen one when it gets another path. */
    static void listen() {
        Events.listen(new Events.Listener() {
            @Override
            public void moved(String source, String from, String toSource, String to) {
                String saved = PREFS.text("folder", ""), now = Spot.moved(saved, source, from, toSource, to);
                if (!now.equals(saved)) follow(now);
            }

            @Override
            public void forget(String source, String path) {
                String saved = PREFS.text("folder", ""), gone = Spot.save(source, path);
                if (saved.equals(gone) || saved.startsWith(gone + "/")) PREFS.remove("folder");
            }
        });
    }

    private static void follow(String saved) {
        try {
            if (fits(Spot.parse(saved).source)) {
                PREFS.put("folder", saved);
                return;
            }
        } catch (IOException e) {
            // It went where nothing can be shared from.
        }
        PREFS.remove("folder");
    }

    static Rights rights() {
        return Rights.values()[(int) PREFS.number("rights", 0)];
    }

    static boolean web() {
        return PREFS.is("web", true);
    }

    static boolean ftp() {
        return PREFS.is("ftp", false);
    }

    static boolean encrypted() {
        return PREFS.is("encrypted", false);
    }

    static boolean hidden() {
        return PREFS.is("hidden", false);
    }

    static boolean sameCode() {
        return PREFS.is("same code", false);
    }

    static void sameCode(boolean on) {
        PREFS.put("same code", on);
        if (!on) Work.run(() -> Secrets.remove(CODE));
    }

    static int minutes() {
        return (int) PREFS.number("minutes", 15);
    }

    // Beginning and ending.

    static void start(Spot folder) {
        if (starting || now != null) return;
        starting = true;
        why = null;
        Sharing.Plan p = new Sharing.Plan();
        p.folder = folder.path;
        p.rights = rights();
        p.web = web();
        p.ftp = ftp();
        p.hidden = hidden();
        p.minutes = minutes();
        p.app = Deck.name();
        p.assets = Shares::asset;
        p.network = LocalNetworks::now;
        boolean encrypted = encrypted(), same = sameCode();
        Work.run(stop -> {
            if (same) p.code = code();
            if (encrypted) p.certificate = certificate();
            p.source = Sources.hold(folder.source);
            boolean good = false;
            try {
                Sharing s = Sharing.start(p, over -> Work.main(() -> ended(over)));
                good = true;
                return s;
            } finally {
                if (!good) Sources.release(p.source);
            }
        }, s -> began(s, new Spot(p.source, p.folder)), e -> {
            starting = false;
            why = Say.why(e);
            tell();
        });
        tell();
    }

    private static byte[] asset(String name) throws IOException {
        try (InputStream in = Deck.context().getAssets().open("share/" + name)) {
            return in.readAllBytes();
        }
    }

    private static String code() throws IOException {
        String code = Secrets.text(CODE);
        if (CodeCheck.isCode(code)) return code;
        code = CodeCheck.random();
        Secrets.put(CODE, code);
        return code;
    }

    /** The same one for as long as it is valid, so that a browser that knows it doesn't warn again. */
    private static OwnCertificate certificate() throws IOException {
        OwnCertificate c = OwnCertificate.read(Secrets.text(CERTIFICATE));
        if (c != null) return c;
        c = OwnCertificate.make(Deck.name());
        Secrets.put(CERTIFICATE, c.write());
        return c;
    }

    private static void began(Sharing s, Spot folder) {
        starting = false;
        now = s;
        shared = folder;
        if (!s.running()) {
            ended(s);
            return;
        }
        Context c = Deck.context();
        String tag = c.getPackageName() + ":share";
        awake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag);
        awake.acquire();
        radio = c.getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, tag);
        radio.acquire();
        try {
            ShareService.start(c);
        } catch (IllegalStateException e) {
            // Android lets an app begin nothing while another one is in front.
            Work.run(() -> s.end("The app has to stay open until the sharing has begun."));
            return;
        }
        said = where();
        SIGN.text(title() + " at " + said).show();
        Work.later(STEP, () -> tick(s));
        tell();
    }

    /** Keeps the line and the notification true. */
    private static void tick(Sharing s) {
        if (s != now) return;
        String where = where();
        if (!where.equals(said)) {
            said = where;
            SIGN.text(title() + " at " + where);
            ShareService.update(Deck.context());
        }
        Work.later(STEP, () -> tick(s));
    }

    static void stop() {
        Sharing s = now;
        if (s != null) Work.run(s::stop);
    }

    private static void ended(Sharing s) {
        if (s != now) return; // It has ended before it was here. began() comes back to it.
        now = null;
        said = null;
        why = s.why();
        SIGN.hide();
        ShareService.stop(Deck.context());
        if (awake != null) awake.release();
        if (radio != null) radio.release();
        awake = null;
        radio = null;
        Sources.release(shared.source);
        shared = null;
        untold = why != null;
        boolean seen = tell();
        if (!Deck.shows()) return;
        if (seen) untold = false;
        front();
    }

    /** The app shows again. What has ended meanwhile is news. */
    static void front() {
        if (untold) Say.it("Nothing is shared any more. " + why);
        untold = false;
    }

    /** The app shows nowhere any more. What nobody could see doesn't go on. */
    static void back() {
        Sharing s = now;
        if (s == null || ShareService.shows(Deck.context())) return;
        Work.run(() -> s.end("The app wasn't in front any more, and its notifications are off."));
    }

    private static boolean tell() {
        return watcher != null && watcher.getAsBoolean();
    }

    /**
     * Who is there. An FTP program comes with several connections at once and signs in on each of them, and that is one
     * guest here.
     */
    static Map<String, Guest> guests() {
        Map<String, Guest> all = new LinkedHashMap<>();
        for (Guest g : now.guests()) all.merge(g.program() + "\n" + g.address(), g, (a, b) -> a.seen() > b.seen() ? a : b);
        return all;
    }

    // In words.

    static String title() {
        return now == null ? "Nothing is shared" : "“" + shared.name() + "” is shared";
    }

    /** The address and how many are there. */
    static String where() {
        if (now == null) return "";
        int guests = guests().size();
        return (now.webAddresses().isEmpty() ? now.ftpAddresses() : now.webAddresses()).get(0)
            + (guests == 0 ? "" : ", " + Texts.count(guests, "guest", "guests"));
    }
}
