package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

/** The way from a client ID to an account that is there, and back. */
public class SignInTest {
    /** Stands for the store that encrypts. */
    static final class MemorySafe implements Accounts.Safe {
        final Map<String, String> all = Collections.synchronizedMap(new TreeMap<>());
        /** For this name, it doesn't answer at the moment. */
        volatile String silent = "";

        @Override
        public String get(String name) throws IOException {
            if (name.equals(silent)) throw new IOException("The store doesn't answer.");
            return all.get(name);
        }

        @Override
        public void put(String name, String value) throws IOException {
            if (name.equals(silent)) throw new IOException("The store doesn't answer.");
            if (value == null) all.remove(name);
            else all.put(name, value);
        }
    }

    /** One service, and an app that nobody has signed in to yet. */
    private static final class App {
        final ServicesTest.Place p;
        final MemorySafe safe = new MemorySafe();
        final Service service;
        Accounts accounts;

        App(ServicesTest.Place p) throws IOException {
            this.p = p;
            service = p.standIn.service();
            start();
        }

        void start() throws IOException {
            accounts = new Accounts(safe, new Http(p.server::detour), key -> null, Check.folder());
            accounts.load();
        }

        void typeValues() throws IOException {
            Map.Entry<String, String> client = p.standIn.clients.entrySet().iterator().next();
            accounts.value(service.values.get(0), " " + client.getKey() + "\n");
            if (!client.getValue().isEmpty()) accounts.value(service.values.get(1), client.getValue());
        }

        SignIn begin(boolean page) throws IOException {
            Client c = accounts.client(service);
            return new SignIn(service, c, page ? service.redirect(c, Service.PORT) : null, null, !accounts.all().isEmpty());
        }

        /** What the browser does with the page: where it goes back to, or the text that it shows. */
        String browse(SignIn s, boolean allow) throws IOException {
            return open(s.page() + (allow ? "" : "&answer.cancel=1"));
        }

        private String open(String url) throws IOException {
            try (Reply r = new Http(p.server::detour).send(Request.get(url), Stop.NEVER)) {
                if (r.status == 302) return r.header("Location");
                byte[] b = new byte[4096];
                int n = Math.max(0, r.read(b));
                return new String(b, 0, n, StandardCharsets.UTF_8).replaceAll("<[^>]*>", "");
            }
        }

        Account signIn() throws IOException {
            SignIn s = begin(true);
            Check.that(s.back(browse(s, true)), "the answer fits");
            return accounts.finish(s, Stop.NEVER);
        }

        CloudSource source() {
            return new CloudSource(accounts);
        }
    }

    interface Body {
        void run(App a) throws Exception;
    }

    private static void each(Body body) throws Exception {
        ServicesTest.each(p -> body.run(new App(p)));
    }

    @Test
    public void saysWhatIsMissing() throws Exception {
        Accounts none = new Accounts(new MemorySafe(), new Http(), Collections.singletonMap("dropbox.app_key", " built-in ")::get, Check.folder());
        List<String> said = new ArrayList<>();
        for (Service s : Service.all()) {
            try {
                said.add(none.client(s).id);
            } catch (SourceException e) {
                Check.same(Kind.SIGN_IN, e.kind);
                said.add(e.getMessage());
            }
        }
        Check.same(Arrays.asList("Google Drive needs its Client ID first.", "built-in", "OneDrive needs its Application (client) ID first.",
                "pCloud needs its Client ID and its Client secret first."), said);
        Check.same("its Client ID and its Client secret", none.lacks(PCloud.SERVICE));
        Check.same("", none.lacks(Dropbox.SERVICE));
        Service.Value key = Dropbox.SERVICE.values.get(0);
        none.value(key, " typed ");
        Check.same("typed", none.client(Dropbox.SERVICE).id, "what was typed comes first");
        none.value(key, "");
        Check.same("built-in", none.client(Dropbox.SERVICE).id);
        Check.same(0, SourceContract.list(new CloudSource(none), "/").size(), "no account, no folder, and no error");
    }

    /** What the app tells the user to register is what it then uses. */
    @Test
    public void namesWhatHasToBeRegistered() throws Exception {
        each(a -> {
            a.typeValues();
            SignIn s = a.begin(true);
            String page = URLDecoder.decode(s.page(), "UTF-8");
            StringBuilder all = new StringBuilder();
            int pages = 0;
            for (Step step : a.service.steps()) {
                Check.that(step.text.endsWith("."), step.text);
                for (Step.Part p : step.parts) {
                    all.append(p.value).append('\n');
                    if (p.is == Step.Is.PAGE) pages++;
                    Check.same(p.is == Step.Is.PAGE, p.value.startsWith("https://") && p.label.matches("[A-Z].*") && !p.label.equals("Scope"), p.label);
                }
            }
            Check.that(pages > 0, "where to go");
            String own = a.service == OneDrive.SERVICE ? s.redirect.replaceAll(":[0-9]+$", "") : s.redirect;
            if (a.service == Drive.SERVICE) own = own.substring(0, own.indexOf(':'));
            Check.that(all.toString().contains(own + "\n"), own + " in " + all);
            String scopes = page.contains("&scope=") ? page.replaceAll(".*&scope=([^&]*).*", "$1") : "";
            for (String scope : scopes.split(" ")) Check.that(all.toString().contains(scope), scope + " in " + all);
            for (Service.Value v : a.service.values) {
                String label = v.label.replaceAll(",.*", "");
                Check.that(!v.needed || a.service.steps().stream().anyMatch(step -> step.text.contains("Copy the ") && step.text.contains(label)), label);
            }
        });
    }

    @Test
    public void noticesAValueThatWasCopiedWrongly() {
        Service.Value google = Drive.SERVICE.values.get(0), microsoft = OneDrive.SERVICE.values.get(0), dropbox = Dropbox.SERVICE.values.get(0);
        Check.same(null, google.odd(""));
        Check.same(null, google.odd(" 123-abc.apps.googleusercontent.com\n"));
        Check.same("It ends in .apps.googleusercontent.com.", google.odd("123-abc"));
        Check.same(null, microsoft.odd("01234567-89ab-cdef-0123-456789abcdef"));
        Check.that(microsoft.odd("01234567-89ab-cdef-0123-456789abcde") != null, "one digit is missing");
        Check.same(null, dropbox.odd("abcdefghijklmno"));
        Check.same("There is a space in it.", dropbox.odd("App key abcdefghijklmno"));
    }

    @Test
    public void signsInAndOut() throws Exception {
        each(a -> {
            Check.fails(Kind.SIGN_IN, () -> a.accounts.client(a.service));
            a.typeValues();
            Account account = a.signIn();
            boolean microsoft = a.service == OneDrive.SERVICE;
            boolean work = microsoft && ((MicrosoftStandIn) a.p.standIn).work;
            Check.same(microsoft ? work ? "Anna Example (work or school)" : "Anna Example" : "anna@example.com", account.label);
            if (microsoft) Check.same(work ? "https://myapps.microsoft.com" : "https://account.live.com/consent/Manage", account.service.permissions(account.label));
            byte[] data = {1, 2, 3};
            String path = "/" + a.service.name + "/box/a.txt";
            SourceContract.write(a.source(), path, data, false);

            a.start();
            Check.same(1, a.accounts.all().size(), "the account is still there after a restart");
            Map<String, FileItem> top = SourceContract.list(a.source(), "/");
            Check.same(Collections.singleton(a.service.name), top.keySet());
            Check.same(data, SourceContract.read(a.source(), path));

            Account now = a.accounts.all().get(0);
            Check.same(!microsoft, a.accounts.signOut(now, Stop.NEVER), "the service took the permission back");
            if (!microsoft) Check.same(0, lastingOnes(a), "no permission is left at the service");
            Check.same(0, a.accounts.all().size());
            for (String key : a.safe.all.keySet()) Check.that(key.startsWith("cloud.value."), key + " is left behind");
            Check.fails(Kind.NOT_FOUND, () -> SourceContract.list(a.source(), "/" + a.service.name));
        });
    }

    /** One permission belongs to the test's own branch. Dropbox takes back all of them here. */
    private static int lastingOnes(App a) {
        return Math.max(0, a.p.standIn.lasting.size() - 1);
    }

    @Test
    public void signsOutWithoutAConnectionToo() throws Exception {
        each(a -> {
            a.typeValues();
            Account account = a.signIn();
            a.p.server.close();
            Check.same(false, a.accounts.signOut(account, Stop.NEVER));
            Check.same(0, a.accounts.all().size());
        });
    }

    @Test
    public void takesOnlyItsOwnAnswer() throws Exception {
        each(a -> {
            a.typeValues();
            SignIn s = a.begin(true), other = a.begin(true);
            String good = a.browse(s, true);
            Check.that(!s.back(good.replace("state=", "state=x")), "another state");
            Check.that(!s.back(good.replaceAll("state=[^&]*&?", "")), "no state");
            Check.that(!other.back(good), "the answer to another sign-in");
            Check.that(!s.back("/?state=" + s.state), "neither a code nor an error");
            Check.that(!s.back("/favicon.ico"), "what a browser asks for by itself");
            Check.that(!s.back("abcdefghijklmnop"), "a code without a state, although the browser goes back to the app");
            Check.that(s.back(good), "the right one");
            Check.that(!s.back(good), "the right one once more");
            a.accounts.finish(s, Stop.NEVER);

            // Somebody who has seen the answer can't do anything with it.
            if (!a.service.showsCode() || a.service == Dropbox.SERVICE) {
                String code = good.replaceAll(".*[?&]code=([^&]*).*", "$1");
                SignIn thief = a.begin(true);
                String fresh = a.browse(a.begin(true), true).replaceAll(".*[?&]code=([^&]*).*", "$1");
                for (String c : Arrays.asList(code, fresh)) {
                    SignIn t = new SignIn(a.service, thief.client, thief.redirect, null, false);
                    Check.that(t.back("/?code=" + c + "&state=" + t.state), "");
                    SourceException e = Check.fails(Kind.DENIED, () -> a.accounts.finish(t, Stop.NEVER));
                    Check.that(e.getMessage().startsWith(a.service.name + " refused the sign-in: "), e.getMessage());
                }
            }
        });
    }

    @Test
    public void saysWhyItFailed() throws Exception {
        each(a -> {
            a.typeValues();
            SignIn s = a.begin(true);
            Check.that(s.back(a.browse(s, false)), "the answer fits");
            Check.same("The sign-in was cancelled.", Check.fails(Kind.DENIED, () -> a.accounts.finish(s, Stop.NEVER)).getMessage());

            // The browser shows what the service says about a wrong client ID, and the app can stop waiting.
            a.accounts.value(a.service.values.get(0), "wrong-id");
            SignIn w = a.begin(true);
            Check.that(!w.back(a.browse(w, true)), "no answer to a wrong client ID");
            StopSwitch stop = new StopSwitch();
            new Thread(() -> {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    // Then a little earlier.
                }
                stop.stop();
            }).start();
            Check.fails(StoppedException.class, () -> a.accounts.finish(w, stop));

            // The ID was right when the page opened, and isn't any more.
            a.typeValues();
            SignIn gone = a.begin(true);
            Check.that(gone.back(a.browse(gone, true)), "the answer fits");
            a.p.standIn.clients.clear();
            String why = Check.fails(Kind.DENIED, () -> a.accounts.finish(gone, Stop.NEVER)).getMessage();
            Check.that(why.matches("(?s)[A-Za-z ]+ refused the sign-in: .{10,}") && !why.contains("Trace ID"), why);
            Check.same(0, a.accounts.all().size());
        });
    }

    @Test
    public void wantsAllPermissionsFromGoogle() throws Exception {
        try (ServicesTest.Place p = ServicesTest.google()) {
            App a = new App(p);
            a.typeValues();
            ((GoogleStandIn) p.standIn).granted = "https://www.googleapis.com/auth/drive.readonly";
            SourceException e = Check.fails(Kind.DENIED, a::signIn);
            Check.same("The app needs every permission on Google Drive's page. Sign in again and tick them all.", e.getMessage());
        }
    }

    @Test
    public void usesAClientOfTheTypeDesktopToo() throws Exception {
        try (ServicesTest.Place p = ServicesTest.google()) {
            App a = new App(p);
            p.standIn.clients.clear();
            p.standIn.clients.put("desktop.apps.googleusercontent.com", "desktop-secret");
            a.typeValues();
            SignIn s = a.begin(true);
            Check.same("http://127.0.0.1:28417", s.redirect);
            Check.that(s.back(a.browse(s, true)), "the answer fits");
            a.accounts.finish(s, Stop.NEVER);
            p.standIn.expire();
            a.start();
            Check.same(2, SourceContract.list(a.source(), "/Google Drive").size(), "box, and what others share");
        }
    }

    @Test
    public void takesACodeThatWasCopied() throws Exception {
        each(a -> {
            if (!a.service.showsCode()) return;
            if (a.p.standIn instanceof PCloudStandIn) ((PCloudStandIn) a.p.standIn).home = "eapi.pcloud.com";
            a.typeValues();
            SignIn s = a.begin(false);
            String code = a.browse(s, true);
            Check.that(!s.back("no code"), "no code");
            Check.that(s.back("  " + code + "\n"), "a code with the spaces from copying");
            Account now = a.accounts.finish(s, Stop.NEVER);
            Check.same(a.service == PCloud.SERVICE ? "eapi.pcloud.com" : "", now.host);
            Check.same(1, SourceContract.list(a.source(), "/" + now.name).size());
        });
    }

    /** pCloud's servers in Europe don't know the accounts in the United States. */
    @Test
    public void findsAnAccountInEurope() throws Exception {
        try (ServicesTest.Place p = ServicesTest.pcloud()) {
            ((PCloudStandIn) p.standIn).home = "eapi.pcloud.com";
            App a = new App(p);
            a.typeValues();
            Check.same("eapi.pcloud.com", a.signIn().host);
            Check.same(0, p.server.count("//api.pcloud.com/oauth2_token"), "nobody asks the wrong server");
            a.start();
            SourceContract.write(a.source(), "/pCloud/a.txt", new byte[] {1}, false);
            Check.same(0, p.server.count("//api.pcloud.com/u"), "nobody asks the wrong server");
        }
    }

    @Test
    public void keepsEveryNewPermission() throws Exception {
        try (ServicesTest.Place p = ServicesTest.microsoft(false)) {
            App a = new App(p);
            a.typeValues();
            Account account = a.signIn();
            String first = a.safe.get("cloud.token." + account.id);
            p.standIn.expire();
            SourceContract.list(a.source(), "/OneDrive");
            String second = a.safe.get("cloud.token." + account.id);
            Check.that(!second.equals(first), "Microsoft gives a new one each time");
            // Its old one doesn't work for long after that.
            p.standIn.lasting.retainAll(Collections.singleton(second));
            p.standIn.expire();
            a.start();
            SourceContract.list(a.source(), "/OneDrive");
        }
    }

    /** The app's store answers slowly and not on the main thread, so the accounts come as soon as somebody needs them. */
    @Test
    public void readsTheAccountsWhenTheyAreNeeded() throws Exception {
        try (ServicesTest.Place p = ServicesTest.dropbox()) {
            App a = new App(p);
            a.typeValues();
            a.signIn();
            boolean[] locked = {true};
            Accounts late = new Accounts(new Accounts.Safe() {
                @Override
                public String get(String name) throws IOException {
                    if (locked[0]) throw new IOException("The store doesn't answer.");
                    return a.safe.get(name);
                }

                @Override
                public void put(String name, String value) {
                    throw new AssertionError("nothing has changed");
                }
            }, new Http(p.server::detour), key -> null, Check.folder());
            CloudSource s = new CloudSource(late);
            int[] told = {0};
            late.watch(() -> told[0]++);
            Check.same(0, late.all().size());
            Check.fails(IOException.class, () -> SourceContract.list(s, "/"));
            Check.that(!late.loaded(), "it tries again");
            locked[0] = false;
            Check.same(new byte[0].length, SourceContract.list(s, "/Dropbox/box").size());
            Check.same(Collections.singleton("Dropbox"), SourceContract.list(s, "/").keySet());
            Check.same(1, told[0]);
        }
    }

    /** If the new one can't be written down, the app goes on with the old one, which is also what it has after a restart. */
    @Test
    public void usesNoPermissionThatItHasntWrittenDown() throws Exception {
        try (ServicesTest.Place p = ServicesTest.microsoft(false)) {
            String old = p.standIn.newLasting();
            boolean[] full = {true};
            Token t = new Token(OneDrive.SERVICE, new Client(p.standIn.clients.keySet().iterator().next(), ""), new Http(p.server::detour), old, new Token.Keeper() {
                @Override
                public void renewed(String now) throws IOException {
                    if (full[0]) throw new IOException("no space");
                }

                @Override
                public void ended() {
                }
            });
            Check.fails(IOException.class, () -> t.get(null, Stop.NEVER));
            full[0] = false;
            t.get(null, Stop.NEVER);
            for (Server.Call c : p.server.calls) Check.same(old, c.form().get("refresh_token"));
            Check.same(2, p.server.calls.size());
        }
    }

    /** An answer that comes too late must not bring back the permission of an account that the user has signed out. */
    @Test
    public void writesNothingForAnAccountThatHasGone() throws Exception {
        each(a -> {
            a.typeValues();
            Account account = a.signIn();
            a.accounts.signOut(account, Stop.NEVER);
            account.renewed("late");
            a.safe.all.keySet().removeIf(k -> k.startsWith("cloud.value."));
            Check.same(Collections.emptyMap(), a.safe.all);
        });
    }

    @Test
    public void tellsWhenAnAccountHasToSignInAgain() throws Exception {
        each(a -> {
            a.typeValues();
            Account account = a.signIn();
            SourceContract.list(a.source(), "/" + account.name);
            int[] told = {0};
            a.accounts.watch(() -> told[0]++);
            a.p.standIn.lasting.clear();
            a.p.standIn.expire();
            Check.fails(Kind.SIGN_IN, () -> SourceContract.list(a.source(), "/" + account.name));
            Check.same(1, told[0]);
            Check.that(!account.signedIn(), "the app knows that");
            a.start();
            Check.that(!a.accounts.all().get(0).signedIn(), "and still knows it after a restart");
            Check.same(Collections.singleton(account.name), SourceContract.list(a.source(), "/").keySet(), "its folder stays");

            a.source().move("/" + account.name, "/My files", Stop.NEVER);
            Account again = a.signIn();
            Check.same(1, a.accounts.all().size(), "the same account again isn't a second one");
            Check.same(account.id, again.id);
            Check.same("My files", again.name);
            SourceContract.list(a.source(), "/My files");
        });
    }

    @Test
    public void keepsSeveralAccountsApart() throws Exception {
        each(a -> {
            a.typeValues();
            Account anna = a.signIn();
            a.p.standIn.user = "ben@example.com";
            // Another client ID, as the guide says for a second Google account. The first one goes on with its own.
            a.p.standIn.clients.put("second-client", a.p.standIn.clients.values().iterator().next());
            a.accounts.value(a.service.values.get(0), "second-client");
            SignIn s = a.begin(true);
            Check.that(s.another && s.page().matches(".*(select_account|force_reauthentication=true|force_reapprove=1).*"), s.page());
            Check.that(s.back(a.browse(s, true)), "the answer fits");
            Account ben = a.accounts.finish(s, Stop.NEVER);
            Check.same(a.service.name + " 2", ben.name);
            a.p.standIn.expire();
            a.start();
            List<String> names = new ArrayList<>();
            a.source().list("/", i -> names.add(i.name), Stop.NEVER);
            Check.same(Arrays.asList(a.service.name, a.service.name + " 2"), names);
            ben = a.accounts.of(ben.id);
            Check.same(Kind.EXISTS, a.accounts.refuses(ben, anna.name).kind);
            Check.same(Kind.BAD_NAME, a.accounts.refuses(ben, "a/b").kind);
            for (String fine : Arrays.asList(ben.name, "Ben")) Check.same(null, a.accounts.refuses(ben, fine));
            a.source().move("/" + ben.name, "/Ben", Stop.NEVER);
            a.source().move("/Ben", "/B", Stop.NEVER);
            a.start();
            Check.same(Arrays.asList(a.service.name + " 2", "Ben"), new ArrayList<>(a.accounts.of(ben.id).before));
            Check.same(null, a.accounts.refuses(a.accounts.of(anna.id), "Ben"));
            a.p.standIn.user = "cleo@example.com";
            Check.same(a.service.name + " 3", a.signIn().name, "the second name still leads to Ben's account");
            for (Account x : a.accounts.all()) SourceContract.list(a.source(), "/" + x.name);
            Check.that(!a.accounts.of(anna.id).client.id.equals(a.accounts.of(ben.id).client.id), "each has its own client ID");
            Check.same(a.accounts.of(ben.id), a.source().of("/" + a.service.name + " 2/x"));
        });
    }

    /** A line on a screen still has the account from before it signed in again. */
    @Test
    public void knowsAnAccountThatHasSignedInAgain() throws Exception {
        each(a -> {
            a.typeValues();
            Account before = a.signIn();
            Check.that(a.signIn() != before, "another one in its place");
            Check.same(null, a.accounts.refuses(before, before.name));
            a.accounts.rename(before, "My files");
            Check.same(Collections.singleton("My files"), SourceContract.list(a.source(), "/").keySet());
            a.accounts.signOut(before, Stop.NEVER);
            Check.same(0, a.accounts.all().size());
            for (String key : a.safe.all.keySet()) Check.that(key.startsWith("cloud.value."), key + " is left behind");
            for (Check.Body late : Arrays.<Check.Body>asList(() -> a.accounts.signOut(before, Stop.NEVER), () -> a.accounts.rename(before, "Mine"))) {
                Check.same("“" + before.name + "” isn't signed in any more.", Check.fails(Kind.NOT_FOUND, late).getMessage());
            }
            a.start();
            Check.same(0, a.accounts.all().size());
        });
    }

    /** Ending the permission takes as long as the connection wants. Until then, somebody can sign in again. */
    @Test
    public void staysWhenItSignsInAgainDuringTheSignOut() throws Exception {
        try (ServicesTest.Place p = ServicesTest.dropbox()) {
            App a = new App(p);
            a.typeValues();
            Account before = a.signIn();
            Account[] now = {null};
            p.server.log = (call, answer) -> {
                if (!call.url().contains("revoke") || now[0] != null) return;
                try {
                    now[0] = a.signIn();
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            };
            Check.fails(StoppedException.class, () -> a.accounts.signOut(before, Stop.NEVER));
            Check.same(Collections.singletonList(now[0]), a.accounts.all());
            Check.that(now[0].signedIn() && now[0].lasting().equals(a.safe.get("cloud.token." + before.id)), "with its new permission");
        }
    }

    /** Three accounts, and something is wrong with what the device has kept about the second one. */
    @Test
    public void keepsTheOthersWhenOneIsDamaged() throws Exception {
        for (String damaged : new String[] {null, "", "{\"service\":\"dropb", "{\"service\":\"another\"}", "[]"}) {
            try (ServicesTest.Place p = ServicesTest.dropbox()) {
                App a = new App(p);
                a.typeValues();
                List<String> ids = new ArrayList<>();
                for (String user : new String[] {"anna@example.com", "ben@example.com", "cleo@example.com"}) {
                    p.standIn.user = user;
                    ids.add(a.signIn().id);
                }
                a.safe.put("cloud.account." + ids.get(1), damaged);
                a.start();
                Check.same(new TreeSet<>(Arrays.asList("Dropbox", "Dropbox 3")), SourceContract.list(a.source(), "/").keySet());
                SourceContract.list(a.source(), "/Dropbox 3");
                p.standIn.user = "ben@example.com";
                Check.same("Dropbox 2", a.signIn().name, "the second one can sign in again");
                a.start();
                Check.same(3, a.accounts.all().size());
                if (damaged == null) Check.same(null, a.safe.get("cloud.token." + ids.get(1)), "nobody could end that permission any more");
            }
        }
    }

    /** Nothing that fails for a moment may shorten the list of accounts. */
    @Test
    public void forgetsNobodyWhileTheStoreIsSilent() throws Exception {
        try (ServicesTest.Place p = ServicesTest.dropbox()) {
            App a = new App(p);
            a.typeValues();
            Account anna = a.signIn();
            p.standIn.user = "ben@example.com";
            Account ben = a.signIn();
            Map<String, String> before = new TreeMap<>(a.safe.all);
            SignIn third = a.begin(true);
            p.standIn.user = "cleo@example.com";
            Check.that(third.back(a.browse(third, true)), "the answer fits");
            for (String name : Arrays.asList("cloud.accounts", "cloud.account." + anna.id, "cloud.account." + ben.id, "cloud.token." + ben.id)) {
                a.safe.silent = name;
                Check.fails(IOException.class, a::start);
                Check.fails(IOException.class, () -> a.accounts.finish(third, Stop.NEVER));
                Check.same(before, new TreeMap<>(a.safe.all), name);
                a.safe.silent = "";
                Check.same(2, SourceContract.list(a.source(), "/").size(), "it tries again");
            }
            // It fails while the list is written.
            a.safe.silent = "cloud.accounts";
            Check.fails(IOException.class, () -> a.accounts.signOut(anna, Stop.NEVER));
            Check.fails(IOException.class, () -> a.accounts.finish(third, Stop.NEVER));
            Check.same(2, a.accounts.all().size());
            a.safe.silent = "";
            a.start();
            Check.same(2, a.accounts.all().size());
            a.accounts.signOut(anna, Stop.NEVER);
            Check.same(Collections.singleton("Dropbox 2"), SourceContract.list(a.source(), "/").keySet());
        }
    }

    /** The page on this device that the browser goes back to. */
    @Test
    public void listensOnlyForTheRightAnswer() throws Exception {
        AtomicReference<String> got = new AtomicReference<>();
        Loopback page = new Loopback(0, "<h1>Done</h1>");
        int port = page.port();
        page.serve(s -> s.contains("state=right") && got.compareAndSet(null, s));
        try (Socket idle = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port)) {
            Check.that(ask(port, "GET /?code=1&state=wrong HTTP/1.1").startsWith("HTTP/1.1 404 "), "wrong state");
            Check.that(ask(port, "GET /favicon.ico HTTP/1.1").startsWith("HTTP/1.1 404 "), "favicon");
            Check.that(ask(port, "POST /?code=1&state=right HTTP/1.1").startsWith("HTTP/1.1 404 "), "not a page");
            Check.that(ask(port, "GET /other?code=1&state=right HTTP/1.1").startsWith("HTTP/1.1 404 "), "another page");
            ask(port, "");
            Check.same(null, got.get());
            String answer = ask(port, "GET /?code=1&state=right HTTP/1.1");
            Check.that(answer.startsWith("HTTP/1.1 200 OK") && answer.endsWith("<h1>Done</h1>"), answer);
            Check.same("/?code=1&state=right", got.get());
            Check.that(ask(port, "GET /?code=2&state=right HTTP/1.1").startsWith("HTTP/1.1 404 "), "only once");
        }
        page.close();
        Check.fails(IOException.class, () -> ask(port, "GET / HTTP/1.1"));
    }

    /** "localhost" has two addresses. An app that sits at one of them could get the answer, so both have to be free. */
    @Test
    public void noticesAnotherAppAtItsAddress() throws Exception {
        byte[] six = new byte[16];
        six[15] = 1;
        for (byte[] address : new byte[][] {{127, 0, 0, 1}, six}) {
            ServerSocket taken;
            try {
                taken = new ServerSocket(0, 1, InetAddress.getByAddress(address));
            } catch (IOException e) {
                Check.that(address == six, "only the second address may be missing");
                try (Loopback one = new Loopback(0, "")) {
                    Check.that(one.port() > 0, "it works with the first one");
                }
                continue;
            }
            int port = taken.getLocalPort();
            try {
                Check.fails(IOException.class, () -> new Loopback(port, ""));
            } finally {
                taken.close();
            }
            // Nothing of the first try holds the port.
            new Loopback(port, "").close();
        }
    }

    private static String ask(int port, String first) throws IOException {
        try (Socket s = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port)) {
            s.setSoTimeout(20_000);
            s.getOutputStream().write((first + "\r\nHost: localhost\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            StringBuilder b = new StringBuilder();
            for (int c; (c = s.getInputStream().read()) >= 0; ) b.append((char) c);
            return b.toString();
        }
    }
}
