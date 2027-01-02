package dev.thorfiles.cloud;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * One sign-in, from the page in the browser to the account. It lies on one display. While the browser covers that one,
 * the core shows it on the other.
 */
final class SignInScreen extends Screen {
    private enum Step { OPENING, WAITING, CHECKING, FAILED }

    /** Codes and pages of the services don't last longer than that. */
    private static final long LONGEST = 30 * 60_000;
    /** There is only one at a time, because all of them come back to the same address. */
    private static SignInScreen open;
    /** What there is to say as soon as the app shows again. */
    private static Runnable news;

    private final Service service;
    private final Client client;
    /** The account that has to sign in once more, or null for a new one. */
    private final Account again;
    private final Consumer<Boolean> done;
    private final Runnable late = () -> failed(new IOException("Nobody has answered for half an hour. Start again when you are ready."));

    private Step step = Step.OPENING;
    /** The page shows a code to copy, because it can't come back by itself. */
    private boolean code;
    private boolean noBrowser, more, signedIn;
    private String why, typed = "";
    private volatile SignIn signIn;
    private Loopback door;
    private StopSwitch work;
    private Field field;
    private View first;

    private SignInScreen(Service service, Client client, Account again, Consumer<Boolean> done) {
        this.service = service;
        this.client = client;
        this.again = again;
        this.done = done;
    }

    /** Again: the account that has to sign in once more, or null for a new one. Done can be null. It hears whether it worked. */
    static void begin(Service s, Account again, Consumer<Boolean> done) {
        Work.run(stop -> again != null && !Cloud.ACCOUNTS.missing(s).isEmpty() ? again.client : Cloud.ACCOUNTS.client(s), now -> {
            if (again == null || again.client.id.equals(now.id) && again.client.secret.equals(now.secret)) {
                show(s, now, again, done);
                return;
            }
            boolean[] chosen = {false};
            String what = s.values.get(0).label;
            new Ask("Which " + what + "?").icon(Icons.KEY).text("“" + again.name + "” signed in with another " + what + " than the one that is in the settings now.")
                    .main("The one from then", () -> {
                        chosen[0] = true;
                        show(s, again.client, again, done);
                    }).button("The one from the settings", () -> {
                        chosen[0] = true;
                        show(s, now, again, done);
                    }).cancel("Cancel").onClose(() -> {
                        if (!chosen[0] && done != null) done.accept(false);
                    }).show();
        }, e -> {
            if (done != null) done.accept(false);
            ServiceScreen.show(s);
            Say.failed(e);
        });
    }

    private static void show(Service s, Client client, Account again, Consumer<Boolean> done) {
        giveUp();
        open = new SignInScreen(s, client, again, done);
        Deck.open(open);
        open.start(false);
    }

    /** Ends the one that is open. */
    static void giveUp() {
        if (open != null) open.close();
    }

    /** What a browser has opened in this app. Only the answer to the sign-in that is open means something. */
    static void back(String address) {
        if (address.equals(BackActivity.DONE)) return;
        if (open != null && open.signIn != null && open.signIn.back(address)) open.check();
        else if (open == null) say(() -> Say.it("That sign-in isn't open any more. Start it again."));
    }

    /** The browser may still cover the app, and a message that nobody can see would be lost. */
    private static void say(Runnable r) {
        if (Deck.activity() != null) r.run();
        else news = r;
    }

    /** The app shows again. */
    static void front() {
        Runnable r = news;
        news = null;
        if (r != null) r.run();
    }

    // Its way

    private void start(boolean withCode) {
        end();
        code = withCode;
        signIn = null;
        typed = "";
        go(Step.OPENING);
        work = Work.run(this::prepare, s -> {
            signIn = s;
            SignInService.start(service.name);
            Work.later(LONGEST, late);
            browse();
        }, this::failed);
    }

    private void browse() {
        noBrowser = !Browser.signIn(signIn.page());
        go(Step.WAITING);
    }

    /** In the background: what the browser comes back to. */
    private SignIn prepare(Stop stop) throws IOException {
        Service.Way way = service.way(client);
        String to = code ? null : service.redirect(client, Service.PORT);
        if (!code && way != Service.Way.APP) {
            Loopback made = door(way == Service.Way.ANY_PORT);
            // Another app has the one port that the service knows.
            code = made == null;
            to = code ? null : service.redirect(client, made.port());
            keep(made, stop);
        }
        SignIn s = new SignIn(service, client, to, again == null ? null : again.label, Cloud.at(service).size() > (again == null ? 0 : 1));
        if (door != null) door.serve(text -> {
            if (!s.back(text)) return false;
            Work.main(() -> {
                check();
                Browser.back(Deck.context());
            });
            return true;
        });
        return s;
    }

    private Loopback door(boolean anyPort) throws IOException {
        try {
            return new Loopback(Service.PORT, page());
        } catch (IOException e) {
            return anyPort ? new Loopback(0, page()) : null;
        }
    }

    private synchronized void keep(Loopback made, Stop stop) throws StoppedException {
        if (stop.stopped() && made != null) made.close();
        stop.check();
        door = made;
    }

    /** What the browser shows at the end. Most of the time nobody sees it, because the app comes to the front. */
    private String page() {
        return "<!doctype html><html lang=en><meta name=viewport content='width=device-width'><meta name=color-scheme content='light dark'><title>Signed in</title>"
                + "<body style='font:18px/1.5 sans-serif;max-width:26em;margin:15vh auto;padding:0 1.5em;text-align:center'>"
                + "<h1 style='font-size:1.5em'>" + service.name + " has answered</h1><p>You can close this page and go back to the app.</p>"
                + "<p><a href='" + BackActivity.DONE + "' style='display:inline-block;padding:.7em 1.6em;border-radius:.7em;background:#1a56c4;color:#fff;text-decoration:none'>Back to the app</a></p>";
    }

    private void check() {
        if (step == Step.CHECKING || !isOpen()) return;
        end();
        go(Step.CHECKING);
        work = Work.run(stop -> Cloud.ACCOUNTS.finish(signIn, stop), this::finished, this::failed);
    }

    private void finished(Account a) {
        signedIn = again == null || again.id.equals(a.id);
        Cloud.ACCOUNTS.used(a);
        close();
        String name = "“" + a.name + "”";
        say(() -> {
            if (!signedIn) Say.it("That is another account, and it is here now too: " + name + ". “" + again.name + "” still needs its sign-in.");
            else if (done != null) Say.it(name + " is signed in.");
            else Say.it(name + " is signed in.", "Show", () -> Deck.show(Cloud.spot(a)));
        });
    }

    private void failed(Exception e) {
        end();
        SignInService.stop();
        why = Say.why(e);
        go(Step.FAILED);
    }

    private void go(Step now) {
        step = now;
        again();
        changed();
    }

    /** Nothing waits for the browser any more. */
    private void end() {
        if (work != null) work.stop();
        Work.never(late);
        synchronized (this) {
            if (door != null) door.close();
            door = null;
        }
    }

    /** Nobody needs the page after "Cancel". */
    @Override
    protected boolean back() {
        if (step == Step.WAITING && !noBrowser) Browser.back(Deck.context());
        return true;
    }

    @Override
    protected void closed() {
        if (open == this) open = null;
        end();
        SignInService.stop();
        if (done != null) done.accept(signedIn);
    }

    // What it shows

    @Override
    protected String title() {
        return "Sign in to " + service.name;
    }

    @Override
    protected boolean both() {
        return false;
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        top.setBackgroundColor(k.look.ground);
        LinearLayout l = k.column();
        l.setGravity(Gravity.CENTER);
        first = null;
        fill(k, l);
        Kit.fill(top, k.scroll(k.pad(l, 16, 16)));
        // After the browser, this is what the user goes on with.
        Stages.use(Stage.of(top));
    }

    @Override
    protected void detach() {
        field = null;
        first = null;
    }

    private void fill(Kit k, LinearLayout l) {
        switch (step) {
            case OPENING:
                l.addView(k.empty(Icons.CLOUD, title(), "Opening the browser…", null));
                break;
            case WAITING:
                if (noBrowser) {
                    l.addView(k.empty(Icons.WARNING, "There is no browser here", "The sign-in runs in a browser, so that this app never sees your password. Install one and try it again.",
                            k.mainButton(Icons.REFRESH, "Try again", this::browse)));
                } else if (code) {
                    l.addView(k.empty(Icons.CLOUD, "Copy the code from the browser", service.name + " shows one after you have allowed the app there. Paste it here.", null));
                    add(k, l, answer(k));
                    add(k, l, others(k, k.button(Icons.OPEN_WITH, "Open the page again", this::browse), address(k)));
                } else {
                    Btn page = k.mainButton(Icons.OPEN_WITH, "Open the page again", this::browse);
                    first = page;
                    l.addView(k.empty(Icons.CLOUD, "Go on in the browser", service.name + " asks there whether this app may see and change your files. After that, you come back here by yourself.", page));
                    Btn fold = k.flatButton(more ? Icons.CHEVRON_UP : Icons.CHEVRON_DOWN, "It doesn't come back?", () -> {
                        more = !more;
                        again();
                    });
                    add(k, l, others(k, fold));
                    if (more) {
                        TextView t = k.text(Type.NOTE, "If the browser shows an error of " + service.name + ", a value is wrong or a step is still missing.", k.look.dim);
                        t.setGravity(Gravity.CENTER);
                        add(k, l, t);
                        add(k, l, others(k, values(k), service.showsCode() ? k.button(Icons.TEXT, "Use a code instead", () -> start(true)) : null, address(k)));
                        // No browser shows an address that only leads back to this app.
                        if (signIn.redirect.startsWith("http:")) add(k, l, answer(k));
                    }
                }
                break;
            case CHECKING:
                l.addView(k.empty(Icons.CLOUD, "One moment", service.name + " has answered. The app gets to know the account now.", null));
                Bar b = k.bar(-1);
                l.addView(b, new LinearLayout.LayoutParams(k.dp(200), LinearLayout.LayoutParams.WRAP_CONTENT));
                break;
            case FAILED:
                l.addView(k.empty(Icons.WARNING, "That didn't work", why, k.mainButton(Icons.REFRESH, "Try again", () -> start(code))));
                add(k, l, others(k, values(k)));
                break;
            default:
                throw new AssertionError(step);
        }
    }

    private static void add(Kit k, LinearLayout l, View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(v instanceof Flow ? LinearLayout.LayoutParams.WRAP_CONTENT : Math.min(k.dp(480), k.context.getResources().getDisplayMetrics().widthPixels - k.dp(32)),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = k.dp(8);
        l.addView(v, p);
    }

    private static Flow others(Kit k, View... buttons) {
        Flow f = k.flow();
        for (View b : buttons) if (b != null) f.addView(b);
        return f;
    }

    private Btn values(Kit k) {
        return k.button(Icons.KEY, "Look at its " + service.values.get(0).label, () -> {
            close();
            ServiceScreen.show(service);
        });
    }

    private Btn address(Kit k) {
        return k.button(Icons.COPY, "Copy its address", () -> {
            Cloud.copy("Address", signIn.page());
            Say.it("Open the address in the browser that you want to use.");
        });
    }

    /** For the code that the page shows, or for the address that a browser couldn't open. */
    private View answer(Kit k) {
        field = k.field(code ? "Code" : "The address where the browser stopped", typed).mono();
        field.hint(code ? "" : signIn.redirect + "…").onChange(s -> typed = s).onDone(this::take);
        Btn paste = k.button(Icons.PASTE, "Paste", this::paste), on = k.mainButton(null, "Go on", this::take);
        if (code) first = field;
        LinearLayout.LayoutParams room = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        room.topMargin = k.dp(8);
        room.gravity = Gravity.RIGHT;
        LinearLayout l = k.column(field);
        l.addView(k.line(paste, k.gap(8), on), room);
        return l;
    }

    private void paste() {
        ClipData c = ((ClipboardManager) Deck.context().getSystemService(Context.CLIPBOARD_SERVICE)).getPrimaryClip();
        CharSequence s = c == null || c.getItemCount() == 0 ? null : c.getItemAt(0).getText();
        if (s == null) {
            Say.it("There is no text to paste.");
            return;
        }
        field.set(s.toString().trim());
        take();
    }

    private void take() {
        if (field == null || typed.trim().isEmpty()) return;
        if (!signIn.back(typed)) {
            field.error(code ? "That isn't a code." : "That isn't the answer to this sign-in.");
            return;
        }
        check();
        Browser.back(Deck.context());
    }

    @Override
    protected View first(boolean second) {
        return first;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return Hints.of("B", step == Step.FAILED ? "Close" : "Cancel");
    }
}
