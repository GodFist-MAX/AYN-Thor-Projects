package dev.thorfiles.net;

import android.graphics.Rect;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Secrets;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Adds a server or changes one. The form is on the display that gets typed on, and the other one says what the app makes
 * of it. Nothing connects before the button is pressed.
 */
final class ServerScreen extends Screen {
    private static final String[][] CHARSETS = {{"", "UTF-8"}, {"windows-1252", "Western European"}, {"windows-1250", "Central European"},
        {"windows-1251", "Cyrillic"}, {"windows-1253", "Greek"}, {"windows-1254", "Turkish"}, {"windows-1255", "Hebrew"},
        {"windows-1256", "Arabic"}, {"Shift_JIS", "Japanese"}, {"EUC-KR", "Korean"}, {"GB18030", "Chinese, simplified"},
        {"Big5", "Chinese, traditional"}};

    /** The form that waits for its own connection now, or null. */
    private static ServerScreen connecting;

    private final Draft draft;
    private final Consumer<Boolean> done;
    private boolean saved, touched, more, keep = true;
    /** The id under which this form was saved last, because another kind of server is another one. */
    private String id = "";
    private SshKeys.Found key;
    private char[] typed, typedKey;
    /** Runs while it connects. */
    private StopSwitch work;
    private String failure;
    /** The form is built again around the address while the user types there. */
    private boolean typesOn;

    private double width;
    private FrameLayout form, foot, about;
    /** What is below "More". */
    private LinearLayout rest;
    private Field address, port, user, domain, folder;
    private Password password, keyPassword;
    private Row keyRow;

    /** @param done hears once whether the server was saved; null if nobody waits for it */
    private ServerScreen(Draft draft, Consumer<Boolean> done) {
        this.draft = draft;
        this.done = done;
        Server s = draft.server();
        if (s == null) return;
        id = s.id;
        keep = StoredLogins.keeps(s.passwordName()) && StoredLogins.keeps(s.keyPasswordName());
    }

    static void add() {
        Deck.open(new ServerScreen(new Draft(Server.Kind.SMB), null));
    }

    /** Whether the form of this server is open and waits for its own connection. */
    static boolean asks(Server s) {
        return connecting != null && connecting.isOpen() && connecting.id.equals(s.id);
    }

    /** @param done hears whether the user has saved it; can be null */
    static void edit(Server s, Consumer<Boolean> done) {
        if (asks(s)) {
            // The question came from the form itself, which is still there.
            if (done != null) done.accept(false);
            return;
        }
        Deck.open(new ServerScreen(new Draft(s), done));
    }

    @Override
    protected String title() {
        return draft.isNew() ? "Add a server" : "Edit a server";
    }

    // Building.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        ViewGroup in = bottom == null ? top : bottom;
        // Each view needs the context of its own display, or a text field's selection handles end the app.
        Kit k = Kit.of(in);
        boolean narrow = bottom == null && top.getResources().getConfiguration().screenWidthDp < 720;
        form = new FrameLayout(k.context) {
            @Override
            public void requestChildFocus(View child, View focused) {
                super.requestChildFocus(child, focused);
                // A tap leads from one text field to the next, and nobody else hears of it.
                post(ServerScreen.this::addressDone);
            }
        };
        foot = new FrameLayout(k.context);
        about = new FrameLayout(top.getContext());
        LinearLayout inner = k.column(form);
        if (narrow) inner.addView(about);
        LinearLayout left = k.column(k.growDown(k.scroll(inner)), foot);
        left.setBackgroundColor(k.look.ground);
        about.setBackgroundColor(narrow ? k.look.ground : k.look.bar);
        if (bottom != null) {
            Kit.fill(top, about);
            Kit.fill(bottom, left);
        } else if (narrow) {
            Kit.fill(top, left);
        } else {
            LinearLayout both = new LinearLayout(k.context);
            both.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 3));
            both.addView(about, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2));
            Kit.fill(in, both);
        }
        width = in.getResources().getConfiguration().screenWidthDp * (bottom == null && !narrow ? 0.6 : 1);
        fillForm();
        fillFoot();
        fillAbout();
        Stage s = Stage.of(in);
        if (s != null) s.messagesAbove(foot);
    }

    @Override
    protected void detach() {
        takePasswords();
        form = foot = about = null;
    }

    private void fillForm() {
        Kit k = Kit.of(form);
        Server.Kind kind = draft.kind;
        LinearLayout l = k.column();
        k.pad(l, 14, 10);
        TextView head = k.text(Type.TITLE, title());
        head.setPadding(k.dp(4), k.dp(4), k.dp(4), k.dp(12));
        head.setAccessibilityHeading(true);
        l.addView(head);
        if (draft.isNew()) {
            Chips kinds = k.chips(false, on -> kind(Server.Kind.valueOf(on.iterator().next())));
            for (Server.Kind one : Server.Kind.values()) kinds.add(one.name(), one.title, null, one == kind);
            l.addView(kinds);
            l.addView(k.gap(14));
        }

        boolean web = kind == Server.Kind.WEBDAV;
        address = k.field(web ? "Web address" : "Computer", draft.address)
            .kind(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).mono()
            .hint(web ? slim() ? "https://example.com/dav" : "https://cloud.example.com/remote.php/dav" : slim() ? "192.168.1.20" : "nas.local or 192.168.1.20")
            .onChange(this::addressTyped).onDone(this::addressDone);
        port = k.field("Port", draft.port).number().onChange(s -> typed(() -> draft.port = s));
        if (web) {
            l.addView(address);
        } else {
            port.setLayoutParams(new LinearLayout.LayoutParams(k.dp(104), ViewGroup.LayoutParams.WRAP_CONTENT));
            l.addView(beside(k, k.grow(address), port));
        }
        l.addView(k.gap(12));

        Server old = draft.server();
        boolean byKey = kind == Server.Kind.SFTP && draft.useKey;
        user = k.field("User name", draft.user).onChange(s -> typed(() -> draft.user = s));
        password = k.password("Password");
        password.hint(typed != null || draft.password != null ? "Typed already" : old != null && StoredLogins.has(old.passwordName())
            ? "Stored" : "Empty: the app asks").onChange(s -> typed(null));
        keyPassword = k.password("Password of the key");
        keyPassword.hint(typedKey != null ? "Typed already" : old != null && StoredLogins.has(old.keyPasswordName())
            ? "Stored" : "Empty: the app asks").onChange(s -> typed(null));
        if (kind == Server.Kind.SFTP) {
            l.addView(k.choice("Sign in with", null, new String[] {"Password", "SSH key"}, byKey ? 1 : 0, i -> change(() -> draft.useKey = i == 1)));
            l.addView(k.gap(6));
        }
        if (kind == Server.Kind.FTP) {
            l.addView(k.choice("Protection", null, new String[] {"TLS", "TLS from the first byte", "None"}, draft.safety.ordinal(),
                i -> change(() -> draft.safety = Server.Safety.values()[i])));
            l.addView(k.gap(6));
        }
        l.addView(pair(k, user, byKey ? keyPassword : password));
        l.addView(k.gap(12));
        if (byKey) {
            keyRow = k.link(Icons.KEY, "", "", this::chooseKey);
            l.addView(keyRow);
            showKey(false);
            l.addView(k.gap(12));
        }
        Field name = k.field("Name in the list", draft.name).hint("Empty: the address").onChange(s -> typed(() -> draft.name = s));
        folder = k.field(kind == Server.Kind.SMB ? "Share or folder to open" : "Folder to open", draft.folder).mono()
            .onChange(s -> typed(() -> draft.folder = s));
        l.addView(pair(k, name, folder));

        l.addView(k.gap(4));
        rest = k.column();
        l.addView(k.line(k.flatButton(more ? Icons.CHEVRON_UP : Icons.CHEVRON_DOWN, "More", () -> {
            more = !more;
            formAgain();
            if (more) reveal(rest);
        })));
        domain = null;
        if (more) fillMore(k);
        l.addView(rest);
        Kit.fill(form, l);
        hints();
    }

    /** What stands in the fields that are empty. The address may say it already. */
    private void hints() {
        Address a = null;
        try {
            a = Address.read(draft.address);
        } catch (Address.Broken e) {
            // It isn't complete yet.
        }
        boolean web = draft.kind == Server.Kind.WEBDAV, smb = draft.kind == Server.Kind.SMB;
        port.hint(Integer.toString(a != null && a.port != 0 ? a.port : standard()));
        user.hint(a != null && !a.user.isEmpty() ? a.user : smb ? "Empty: as a guest" : draft.kind == Server.Kind.SFTP ? "" : "Empty: no account");
        folder.hint(a != null && !web && a.path.length() > 1 ? a.path : smb ? "Empty: all shares" : web ? "Empty: all folders" : "Empty: home folder");
    }

    /** An address such as sftp://nas says itself what it is. The form follows while the user types on. */
    private void addressTyped(String s) {
        typed(() -> draft.address = s);
        hints();
        Stage stage = Stage.of(form);
        // The controller's keyboard belongs to this field, so then the form waits until the user is done with it.
        if (stage == null || stage.ringShows() || !draft.heed()) return;
        form.post(() -> {
            if (form == null) return;
            typesOn = true;
            formAgain();
            Stage.of(form).focus(address);
            address.type();
            typesOn = false;
        });
    }

    /** The parts of an address go into their own fields, once the user is done with it. */
    private void addressDone() {
        if (form == null || typesOn || address.hasFocus()) return;
        Server.Kind kind = draft.kind;
        Server.Safety safety = draft.safety;
        if (!draft.adapt()) return;
        if (draft.kind != kind || draft.safety != safety) {
            change(null);
            return;
        }
        // The user may be typing in another field already, so the form stays.
        address.set(draft.address);
        port.set(draft.port);
        user.set(draft.user);
        folder.set(draft.folder);
        if (domain != null) domain.set(draft.domain);
        if (draft.password != null) password.hint("Typed already");
    }

    @Override
    protected void focusMoved() {
        addressDone();
    }

    private void fillMore(Kit k) {
        Server.Kind kind = draft.kind;
        Server old = draft.server();
        if (kind == Server.Kind.SMB) {
            domain = k.field("Domain", draft.domain).hint("Only in networks of companies").onChange(s -> typed(() -> draft.domain = s));
            rest.addView(domain);
            rest.addView(k.gap(6));
            rest.addView(k.toggle("Only with encryption", "Refuses servers that can't encrypt everything", draft.encrypt,
                b -> typed(() -> draft.encrypt = b)));
        }
        if (kind == Server.Kind.FTP) {
            String[] names = new String[CHARSETS.length];
            int chosen = 0;
            for (int i = 0; i < names.length; i++) {
                names[i] = CHARSETS[i][1];
                if (CHARSETS[i][0].equalsIgnoreCase(draft.charset)) chosen = i;
            }
            rest.addView(k.choice("Character set", "For old servers that show wrong letters", names, chosen, i -> typed(() -> draft.charset = CHARSETS[i][0])));
        }
        rest.addView(k.toggle("Keep the password", "In the app, encrypted. Otherwise only until the app ends", keep, b -> typed(() -> keep = b)));
        if (old != null && !(old.hostKey + old.certificate).isEmpty()) {
            rest.addView(k.toggle(kind == Server.Kind.SFTP ? "Forget the server's key" : "Forget the server's certificate",
                "Then the app asks again at the next contact", draft.forget, b -> typed(() -> draft.forget = b)));
        }
    }

    private int standard() {
        return draft.kind == Server.Kind.FTP && draft.safety == Server.Safety.TLS_AT_ONCE ? 990 : draft.kind.port;
    }

    private static LinearLayout beside(Kit k, View a, View b) {
        LinearLayout l = k.line(a, k.gap(12), b);
        l.setGravity(Gravity.TOP);
        return l;
    }

    private LinearLayout pair(Kit k, View a, View b) {
        return slim() ? k.column(a, k.gap(12), b) : beside(k, k.grow(a), k.grow(b));
    }

    /** As wide as a phone. */
    private boolean slim() {
        return width < 440;
    }

    /** What the typing changes doesn't build the form again. */
    private void typed(Runnable change) {
        if (change != null) change.run();
        touched = true;
        if (failure != null && work == null) {
            failure = null;
            fillFoot();
        }
        fillAbout();
    }

    /** What changes the form itself does. */
    private void change(Runnable change) {
        typed(change);
        formAgain();
    }

    private void formAgain() {
        if (form == null) return;
        takePasswords();
        Stage s = Stage.of(form);
        int[] focus = s == null ? null : s.focusIn(form);
        fillForm();
        if (s != null) s.focusAt(form, focus);
    }

    private void kind(Server.Kind kind) {
        if (kind == draft.kind) return;
        change(() -> draft.kind = kind);
    }

    private void showKey(boolean missing) {
        Kit k = Kit.of(form);
        Server old = draft.server();
        boolean stored = old != null && StoredLogins.has(old.keyName());
        keyRow.title(key != null ? key.name : stored ? "The key is stored" : "Choose the key file");
        keyRow.note(key != null ? key.type + (key.locked ? ", with a password" : "") : stored ? "Press to choose another one" : "Such as id_ed25519, in a folder of this device");
        keyRow.noteInk(missing ? k.look.bad : 0);
    }

    private void fillFoot() {
        if (foot == null) return;
        Kit k = Kit.of(foot);
        Stage s = Stage.of(foot);
        int[] focus = s == null ? null : s.focusIn(foot);
        LinearLayout l = k.column();
        l.setBackgroundColor(k.look.bar);
        k.pad(l, 14, 9);
        if (work != null) {
            l.addView(k.bar(-1));
            l.addView(k.gap(6));
            TextView t = k.text(Type.BODY, connecting == this ? "Connecting to " + draft.server().host + "…" : "Saving…");
            l.addView(k.line(k.grow(t), k.gap(10), k.button(Icons.CLOSE, "Cancel", this::cancel)));
        } else {
            if (failure != null) l.addView(new Fact(k, Icons.WARNING, k.look.bad, failure));
            Flow buttons = k.flow(k.mainButton(Icons.CHECK, done != null ? "Save and go on" : "Save and connect", () -> save(true)));
            if (done == null) buttons.addView(k.button("Only save", () -> save(false)));
            l.addView(buttons);
        }
        Kit.fill(foot, l);
        if (s != null) s.focusAt(foot, focus);
        changed();
    }

    private void fillAbout() {
        if (about == null) return;
        Kit k = Kit.of(about);
        Address a = null;
        try {
            a = Address.read(draft.address);
        } catch (Address.Broken e) {
            // It isn't complete yet. Then the rest of the form alone decides.
        }
        Server.Kind kind = draft.isNew() && a != null && a.kind != null ? a.kind : draft.kind;
        boolean account = !draft.user.trim().isEmpty() || a != null && !a.user.isEmpty();
        boolean plain = (a != null && a.safety != null ? a.safety : draft.safety) == Server.Safety.NONE;

        LinearLayout facts = k.card();
        k.pad(facts, 14, 10);
        facts.addView(protection(k, kind, account, plain, draft.encrypt));
        facts.addView(new Fact(k, Icons.KEY, k.look.dim, signIn(kind, account)));
        facts.addView(new Fact(k, Icons.INFO, k.look.dim, help(kind)));

        String name = draft.name.trim();
        LinearLayout titles = k.column(k.text(Type.TITLE, name.isEmpty() ? kind.title : name));
        if (a != null) {
            TextView target = k.text(Type.MONO, target(a, kind, plain), k.look.dim);
            target.setPadding(0, k.dp(5), 0, 0);
            titles.addView(target);
        }
        LinearLayout l = k.column(k.line(new Emblem(k, Icons.SERVER, k.accent), k.gap(14), k.grow(titles)), k.gap(16), facts);
        k.pad(l, 22, 20);
        ScrollView s = k.scroll(l);
        s.setFillViewport(false);
        Kit.fill(about, s);
    }

    /** Where it will connect to, as the app has understood it. */
    private String target(Address a, Server.Kind kind, boolean plain) {
        if (kind == Server.Kind.WEBDAV) return (plain ? "http://" : "https://") + a.host + (a.port == 0 ? "" : ":" + a.port) + a.path;
        int p = a.port;
        try {
            if (p == 0) p = Address.port(draft.port);
        } catch (Address.Broken e) {
            // The form says so when it is saved.
        }
        return a.host + ", port " + (p == 0 ? standard() : p);
    }

    private static View protection(Kit k, Server.Kind kind, boolean account, boolean plain, boolean encrypt) {
        switch (kind) {
            case SMB:
                if (!account) {
                    return new Fact(k, Icons.UNLOCK, k.look.warn, encrypt ? "Guests can't be encrypted, so this needs a user name."
                        : "Guests aren't encrypted. Others in the network could read the files.");
                }
                return new Fact(k, Icons.LOCK, k.look.good, encrypt ? "Connects only if the server encrypts everything."
                    : "The password itself is never sent. The files are encrypted if the server can do that (SMB 3), and signed otherwise.");
            case SFTP:
                return new Fact(k, Icons.LOCK, k.look.good, "Everything is encrypted. At the first contact the app shows the server's key and asks.");
            case FTP:
            case WEBDAV:
                if (!plain) {
                    return new Fact(k, Icons.LOCK, k.look.good, "Everything is encrypted. If Android doesn't trust the server's certificate, "
                        + "the app shows it and asks.");
                }
                return new Fact(k, Icons.UNLOCK, k.look.warn, account ? "Nothing is encrypted. Others in the network could read the password and the files."
                    : "Nothing is encrypted. Others in the network could read the files.");
            default: throw new AssertionError(kind);
        }
    }

    private String signIn(Server.Kind kind, boolean account) {
        if (kind == Server.Kind.SFTP && draft.useKey) return "The app keeps a copy of the key, encrypted. It doesn't need the file any more after that.";
        if (!account && kind != Server.Kind.SFTP) return "Without a user name, the app comes in as a guest.";
        return keep ? "The app keeps the password, encrypted with a key that never leaves this device."
            : "The app forgets the password when it ends, and asks again.";
    }

    private static String help(Server.Kind kind) {
        switch (kind) {
            case SMB: return "Shared folders of Windows, macOS, Linux and most NAS devices. SMB 1 is too unsafe, so the app doesn't speak it.";
            case FTP: return "Routers, cameras, web space and old servers. If the server offers SFTP as well, that is the better choice.";
            case SFTP: return "Files over SSH: Linux, macOS with “Remote Login”, most NAS devices and rented servers.";
            case WEBDAV: return "Nextcloud, ownCloud, many NAS devices and web hosts. Nextcloud shows the address in the settings of its Files app.";
            default: throw new AssertionError(kind);
        }
    }

    // The key.

    private void chooseKey() {
        Deck.chooseFolder("Folder with the SSH key", null, spot -> Work.run(stop -> {
            FileSource source = Sources.hold(spot.source.id());
            try {
                return SshKeys.in(source, spot.path, stop);
            } finally {
                Sources.release(source);
            }
        }, this::choose, Say::failed));
    }

    private void choose(List<SshKeys.Found> keys) {
        if (!isOpen()) return;
        if (keys.isEmpty()) {
            new Ask("No SSH key in this folder").icon(Icons.KEY)
                .text("A private key is a small text file, such as id_ed25519 or a .ppk file of PuTTY. The file that ends with .pub is only its public half.")
                .main("Choose another folder", this::chooseKey).cancel("Cancel").show();
        } else if (keys.size() == 1) {
            take(keys.get(0));
        } else {
            Menu m = new Menu("Which key?");
            for (SshKeys.Found f : keys) m.add(Icons.KEY, f.name + "  (" + f.type + ")", () -> take(f));
            m.show();
        }
    }

    private void take(SshKeys.Found found) {
        key = found;
        typedKey = null;
        change(null);
    }

    // Saving.

    /** The views can go away at any time, and what was typed has to be there when they come back. */
    private void takePasswords() {
        if (password == null) return;
        if (!password.isEmpty()) {
            typed = password.chars();
            password.wipe();
        }
        if (!keyPassword.isEmpty()) {
            typedKey = keyPassword.chars();
            keyPassword.wipe();
        }
        password = keyPassword = null;
    }

    private void save(boolean connect) {
        if (work != null || form == null) return;
        Field.stopTyping();
        takePasswords();
        Server now = ServerStore.find(id);
        if (now != null) draft.accepted(now);
        Server s;
        try {
            s = draft.finish();
        } catch (Draft.Wrong e) {
            formAgain();
            wrong(e);
            return;
        }
        if (draft.password != null) {
            if (typed == null) typed = draft.password;
            draft.password = null;
        }
        boolean keyThere = key != null || StoredLogins.has(s.keyName());
        formAgain();
        fillAbout();
        if (s.useKey && !keyThere) {
            showKey(true);
            focus(keyRow);
            return;
        }
        String before = id;
        id = s.id;
        // The form can close while this still runs, and wipes its own.
        char[] word = typed == null ? null : typed.clone(), keyWord = typedKey == null ? null : typedKey.clone();
        byte[] file = key == null ? null : key.file.clone();
        failure = null;
        connecting = connect && done == null ? this : null;
        work = Work.run(stop -> {
            store(s, word, file, keyWord);
            return null;
        }, x -> {
            work = null;
            if (!before.isEmpty() && !before.equals(s.id)) ServerStore.remove(before);
            ServerStore.save(s);
            forgetTyped();
            touched = false;
            saved = true;
            if (connect && done == null) {
                open(s);
                return;
            }
            close();
            if (done == null) Say.it("“" + s.label() + "” is in the list. It connects when you open it.");
        }, this::failed);
        fillFoot();
    }

    /** In the background, because the store for secrets is slow. */
    private void store(Server s, char[] password, byte[] key, char[] keyPassword) throws IOException {
        StoredLogins logins = new StoredLogins();
        if (!s.hasAccount() || s.useKey) {
            StoredLogins.forget(s.passwordName());
            Secrets.remove(s.passwordName());
        } else {
            char[] p = password != null ? password : logins.password(s);
            if (p != null) StoredLogins.put(s.passwordName(), p, keep);
        }
        if (!s.useKey) {
            StoredLogins.forget(s.keyPasswordName());
            Secrets.remove(s.keyPasswordName());
            Secrets.remove(s.keyName());
            return;
        }
        if (key != null) {
            Secrets.put(s.keyName(), key);
            Arrays.fill(key, (byte) 0);
        }
        char[] p = keyPassword != null ? keyPassword : key != null ? null : logins.keyPassword(s);
        if (p != null) {
            StoredLogins.put(s.keyPasswordName(), p, keep);
        } else {
            StoredLogins.forget(s.keyPasswordName());
            Secrets.remove(s.keyPasswordName());
        }
    }

    private void open(Server s) {
        FileSource[] held = new FileSource[1];
        work = Work.run(stop -> {
            FileSource source = Sources.hold(s.id);
            try {
                String start = Deck.ask(source, () -> {
                    String folder = s.start.isEmpty() ? ((ServerSource) source).home(stop) : s.start;
                    // The first look at the folder shows whether everything is right.
                    source.list(folder, i -> { }, stop);
                    return folder;
                }, stop);
                held[0] = source;
                return start;
            } finally {
                if (held[0] == null) Sources.release(source);
            }
        }, start -> {
            work = null;
            connecting = null;
            if (s.start.isEmpty()) ServerStore.opensAt(s.id, start);
            Deck.show(new Spot(held[0], start));
            Sources.release(held[0]);
        }, e -> {
            if (SourceException.kind(e) != SourceException.Kind.NOT_FOUND || s.start.isEmpty() || form == null) {
                failed(e);
                return;
            }
            work = null;
            connecting = null;
            fillFoot();
            wrong(new Draft.Wrong(Draft.Field.FOLDER, "The server has no such folder."));
        });
        fillFoot();
    }

    private void failed(Exception e) {
        work = null;
        connecting = null;
        failure = Say.why(e);
        fillFoot();
    }

    private void cancel() {
        if (work != null) work.stop();
        work = null;
        connecting = null;
        fillFoot();
    }

    private void forgetTyped() {
        if (typed != null) Arrays.fill(typed, '\0');
        if (typedKey != null) Arrays.fill(typedKey, '\0');
        typed = typedKey = null;
        formAgain();
    }

    private void wrong(Draft.Wrong e) {
        Field f;
        switch (e.field) {
            case ADDRESS: f = address; break;
            case PORT: f = port; break;
            case USER: f = user; break;
            case FOLDER: f = folder; break;
            default: throw new AssertionError(e.field);
        }
        f.error(e.getMessage());
        focus(f);
    }

    /** Brings it into view, and the ring to it if that shows. */
    private void focus(View v) {
        Stage s = Stage.of(v);
        if (s == null) return;
        if (Stages.front() != null && Stages.front().ringShows()) {
            Stages.use(s);
            s.focus(v);
        }
        reveal(v);
    }

    /** With a little room around it, because a row at the very edge takes its first tap only for coming into view. */
    private static void reveal(View v) {
        int room = Kit.of(v).dp(8);
        v.post(() -> v.requestRectangleOnScreen(new Rect(0, -room, v.getWidth(), v.getHeight() + room)));
    }

    // The buttons.

    @Override
    protected View first(boolean second) {
        return form == null || second != Deck.onBoth() ? null : draft.isNew() ? null : address;
    }

    @Override
    protected boolean press(Press p) {
        if (!p.is(Press.Key.X) || Field.typing() || Stages.front() != null && Stages.front().focus() instanceof Password) return false;
        save(true);
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return Hints.of();
        if (work != null) return Hints.of("B", "Cancel");
        return Hints.of("X", done != null ? "Save and go on" : "Save and connect", "B", "Back");
    }

    @Override
    protected boolean back() {
        if (work != null) {
            cancel();
            return false;
        }
        takeTouched();
        if (!touched) return true;
        new Ask(draft.isNew() ? "Close without adding the server?" : "Close without saving?").icon(Icons.SERVER)
            .text("What you have typed here is lost then.")
            .main("Close", this::close).cancel("Go on typing").show();
        return false;
    }

    private void takeTouched() {
        if (password != null && (!password.isEmpty() || !keyPassword.isEmpty())) touched = true;
    }

    @Override
    protected void closed() {
        if (work != null) work.stop();
        if (connecting == this) connecting = null;
        if (typed != null) Arrays.fill(typed, '\0');
        if (typedKey != null) Arrays.fill(typedKey, '\0');
        if (key != null) Arrays.fill(key.file, (byte) 0);
        if (done != null) done.accept(saved);
    }
}
