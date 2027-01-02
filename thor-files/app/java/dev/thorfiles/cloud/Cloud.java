package dev.thorfiles.cloud;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageManager.PackageInfoFlags;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Secrets;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

/** The accounts as the app's screens see them, and what the user can do with one. */
final class Cloud {
    static final Accounts ACCOUNTS = new Accounts(new Store(), new Http(), Cloud::built, new File(Deck.context().getNoBackupFilesDir(), "cloud"));
    static final CloudSource SOURCE = new CloudSource(ACCOUNTS);

    /** What each service still lacks, as it was the last time that somebody looked. */
    private static volatile Map<Service, String> lacks = new HashMap<>();

    private Cloud() {
    }

    private static final class Store implements Accounts.Safe {
        @Override
        public String get(String name) throws IOException {
            return Secrets.text(name);
        }

        @Override
        public void put(String name, String value) throws IOException {
            if (value == null) Secrets.remove(name);
            else Secrets.put(name, value);
        }
    }

    /** What stood in keys/cloud.properties when the app was built. Read in the background, the first time that somebody asks. */
    private static final class Built {
        static final Properties ALL = new Properties();

        static {
            try (Reader in = new InputStreamReader(Deck.context().getAssets().open("cloud.properties"), StandardCharsets.UTF_8)) {
                ALL.load(in);
            } catch (IOException | IllegalArgumentException e) {
                // There was no such file, or it isn't one. The values can be typed in the app.
            }
        }
    }

    private static String built(String key) {
        return Built.ALL.getProperty(key);
    }

    /** Of the key that this app is signed with, in the way that Google's page wants it. */
    static String fingerprint() {
        PackageManager pm = Deck.context().getPackageManager();
        try {
            PackageInfo p = pm.getPackageInfo(Deck.context().getPackageName(), PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
            StringBuilder b = new StringBuilder();
            for (byte x : Sum.digest("SHA-1").digest(p.signingInfo.getApkContentsSigners()[0].toByteArray())) {
                b.append(b.length() == 0 ? "" : ":").append(String.format(Locale.ROOT, "%02X", x));
            }
            return b.toString();
        } catch (PackageManager.NameNotFoundException e) {
            throw new AssertionError(e);
        }
    }

    static void copy(String label, String text) {
        ((ClipboardManager) Deck.context().getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText(label, text));
    }

    // The services

    static List<Account> at(Service s) {
        List<Account> some = all();
        some.removeIf(a -> a.service != s);
        return some;
    }

    /** Looks at what the services lack, and then runs something on the main thread. */
    static void look(Runnable then) {
        Work.run(stop -> {
            ACCOUNTS.load();
            Map<Service, String> now = new HashMap<>();
            for (Service s : Service.all()) now.put(s, ACCOUNTS.lacks(s));
            return now;
        }, now -> {
            lacks = now;
            then.run();
        }, Say::failed);
    }

    static boolean ready(Service s) {
        return "".equals(lacks.get(s));
    }

    /** How things are with a service, as the last {@link #look} has found it. */
    static String state(Service s) {
        String none = lacks.getOrDefault(s, "");
        int n = at(s).size();
        String there = n == 0 ? "" : Texts.count(n, "account", "accounts");
        if (none.isEmpty()) return n > 0 ? there : lacks.containsKey(s) ? "Ready to sign in" : "";
        return (there.isEmpty() ? "Needs " : there + ". For another one, it needs ") + none + (there.isEmpty() ? " first" : "");
    }

    // The accounts

    /** By name, like the folders in a pane. */
    static List<Account> all() {
        List<Account> all = new ArrayList<>(ACCOUNTS.all());
        all.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return all;
    }

    static Spot spot(Account a) {
        return new Spot(SOURCE, "/" + a.name);
    }

    /** Whose it is, and where, if its name doesn't say that. */
    static String who(Account a) {
        return a.name.startsWith(a.service.name) ? a.label : a.service.name + (a.label.isEmpty() ? "" : ", " + a.label);
    }

    /** In the few words that fit beside a folder: whose it is, if the service has several here, and else how full it is. */
    static String note(Account a) {
        if (at(a.service).size() > 1 || !Rooms.known(a)) return who(a);
        return a.name.startsWith(a.service.name) ? Rooms.words(a) : a.service.name + ", " + Rooms.free(a);
    }

    static void menu(Account a) {
        Menu m = new Menu(a.name).icon(Icons.CLOUD, 0).add(Icons.FOLDER, "Open", () -> Deck.show(spot(a)));
        fill(m, a);
        m.show();
    }

    static void fill(Menu m, Account shown) {
        // It may have signed in again since the line with this menu was made.
        Account now = ACCOUNTS.of(shown.id), a = now == null ? shown : now;
        m.note(Rooms.known(a) ? who(a) + "\n" + Rooms.words(a) : who(a));
        m.add(Icons.KEY, "Sign in again", () -> SignInScreen.begin(a.service, a, null));
        if (a.signedIn()) m.add(Icons.OPEN_WITH, "Show on the web", () -> web("/" + a.name));
        m.add(Icons.RENAME, "Rename", () -> rename(a));
        m.line().danger(Icons.CLOSE, "Sign out", null, () -> signOut(a));
    }

    /** Shows a file or folder on the website of its service. */
    static void web(String path) {
        Work.run(stop -> SOURCE.page(path, stop), Browser::show, Say::failed);
    }

    private static void rename(Account a) {
        String[] text = {a.name};
        Field[] field = new Field[1];
        new Ask("Rename the account").icon(Icons.RENAME).text("Only its folder here gets the new name. Nothing changes at " + a.service.name + ".")
                .view(k -> field[0] = k.field("Name", text[0]).selectAll().onChange(s -> text[0] = s)).mainIf("Rename", () -> {
                    String name = text[0].trim();
                    SourceException no = ACCOUNTS.refuses(a, name);
                    if (no != null) {
                        field[0].error(no.getMessage());
                        return false;
                    }
                    Work.run(stop -> {
                        ACCOUNTS.rename(a, name);
                        return null;
                    }, x -> { }, Say::failed);
                    return true;
                }).cancel("Cancel").show();
    }

    private static void signOut(Account a) {
        new Ask("Sign out of “" + a.name + "”?").icon(Icons.CLOUD)
                .text("The files stay at " + a.service.name + ". Favorites in this account go, and rules that use it are switched off.")
                .danger("Sign out", () -> {
                    AtomicBoolean over = new AtomicBoolean();
                    Work.later(700, () -> {
                        if (!over.get()) Say.it("Signing out of “" + a.name + "”…");
                    });
                    Work.run(stop -> ACCOUNTS.signOut(a, stop), back -> {
                        over.set(true);
                        signedOut(a, back);
                    }, e -> {
                        over.set(true);
                        Say.failed(e);
                    });
                }).cancel("Cancel").show();
    }

    private static void signedOut(Account a, boolean back) {
        if (back) {
            Say.it("“" + a.name + "” is signed out.");
            return;
        }
        String page = a.service.permissions(a.label), name = a.service.name;
        Ask q = new Ask("“" + a.name + "” is signed out here").icon(Icons.CLOUD).text("This device has forgotten it. " + name + " may still list this app among those that can see your files. "
                + (page == null ? "You can take it off that list in your account there." : "You can take it off that list on its page for that."));
        if (page != null) q.button("Open that page", () -> Browser.show(page));
        q.main("Done", null).show();
    }
}
