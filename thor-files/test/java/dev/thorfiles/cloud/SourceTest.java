package dev.thorfiles.cloud;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** All four services in one tree, and what goes on at its top. */
public class SourceTest {
    private interface Body {
        void run(CloudSource s, Accounts a, Server server) throws Exception;
    }

    private static void all(Body body) throws Exception {
        Api.pause = 5;
        try (Server server = new Server()) {
            Accounts a = new Accounts(new SignInTest.MemorySafe(), new Http(server::detour), Collections.emptyMap(), Check.folder());
            for (StandIn s : Arrays.asList(new GoogleStandIn(server), new DropboxStandIn(server), new MicrosoftStandIn(server), new PCloudStandIn(server))) {
                String id = s.clients.keySet().iterator().next();
                a.value(s.service().values.get(0), id);
                if (!s.clients.get(id).isEmpty()) a.value(s.service().values.get(1), s.clients.get(id));
                Client c = a.client(s.service());
                SignIn in = new SignIn(s.service(), c, s.service().redirect(c, Service.PORT), null, false);
                try (Reply r = new Http(server::detour).send(Request.get(in.page()), Stop.NEVER)) {
                    in.back(r.header("Location"));
                }
                a.finish(in, Stop.NEVER);
            }
            body.run(new CloudSource(a), a, server);
            Check.same(new ArrayList<String>(), new ArrayList<>(server.mistakes));
        }
    }

    private static List<String> names(CloudSource s, String folder) throws Exception {
        List<String> names = new ArrayList<>();
        s.list(folder, i -> names.add(i.name), Stop.NEVER);
        return names;
    }

    @Test
    public void showsEachServiceAsAFolder() throws Exception {
        all((s, a, server) -> {
            server.calls.clear();
            Check.same(Arrays.asList("Google Drive", "Dropbox", "OneDrive", "pCloud"), names(s, "/"));
            Check.same(0, server.calls.size(), "the top needs no connection");
            for (String n : names(s, "/")) {
                FileItem i = s.stat("/" + n, Stop.NEVER);
                Check.that(i.folder && i.path.equals("/" + n), n);
                s.makeFolder("/" + n + "/Pictures", Stop.NEVER);
                SourceContract.write(s, "/" + n + "/Pictures/a.jpg", n.getBytes(), false);
                Check.same(n.getBytes(), SourceContract.read(s, "/" + n + "/Pictures/a.jpg"));
                Check.same("/" + n + "/Pictures/a.jpg", SourceContract.list(s, "/" + n + "/Pictures").get("a.jpg").path);
                Check.same("/" + n, s.volume("/" + n + "/Pictures/a.jpg"));
                Check.that(s.space("/" + n + "/Pictures", Stop.NEVER).free > 0, "room in " + n);
                Check.that(s.page("/" + n + "/Pictures/a.jpg", Stop.NEVER).startsWith("https://"), "a page for it");
                String note = s.trash("/" + n + "/Pictures/a.jpg", Stop.NEVER);
                Check.same(0, names(s, "/" + n + "/Pictures").size());
                s.restore(note, Stop.NEVER);
                Check.same(1, names(s, "/" + n + "/Pictures").size());
            }
            Check.that(s.can().contains(Can.FAR) && s.can().contains(Can.SET_TIME) && s.can().contains(Can.TRASH) && !s.can().contains(Can.WATCH), "" + s.can());
            try (FileSink out = s.write("/pCloud/Pictures/b.jpg", 1, false, Stop.NEVER)) {
                Check.same("/pCloud/Pictures", FilePath.parent(out.part()));
            }
        });
    }

    /** The app opens the sign-in of the account that needs it, and the others go on. */
    @Test
    public void saysWhoHasToSignInAgain() throws Exception {
        all((s, a, server) -> {
            for (Account one : a.all()) {
                server.answer("", one.service == PCloud.SERVICE ? Server.Answer.json(200, Json.of("result", 2000, "error", "Log in failed."))
                        : new Server.Answer(401), 2);
                SourceException e = Check.fails(Kind.SIGN_IN, () -> names(s, "/" + one.name));
                Check.same(one, ((SignInException) e).account);
                Check.same("Sign in to " + one.service.name + " again.", e.getMessage());
                server.instead(c -> false, null);
                for (Account other : a.all()) if (other.signedIn()) names(s, "/" + other.name);
            }
        });
        // A new token comes, and the service doesn't take that one either.
        all((s, a, server) -> {
            for (Account one : a.all()) {
                if (one.service == PCloud.SERVICE) continue;
                server.answer(one.service == Dropbox.SERVICE ? "/files/list_folder" : one.service == OneDrive.SERVICE ? "/v1.0/me" : "/drive/v3/files", new Server.Answer(401), 2);
                SourceException e = Check.fails(Kind.SIGN_IN, () -> names(s, "/" + one.name));
                Check.same(one, ((SignInException) e).account);
            }
        });
    }

    @Test
    public void takesOnlyAccountsAtItsTop() throws Exception {
        all((s, a, server) -> {
            for (String path : new String[] {"/new", "/"}) {
                Check.fails(Kind.DENIED, () -> SourceContract.write(s, path, new byte[] {1}, false));
                Check.fails(Kind.DENIED, () -> s.delete(path.equals("/") ? "/" : "/Dropbox", Stop.NEVER));
            }
            Check.fails(Kind.DENIED, () -> s.makeFolder("/new", Stop.NEVER));
            Check.fails(Kind.EXISTS, () -> s.makeFolder("/pCloud", Stop.NEVER));
            Check.fails(Kind.DENIED, () -> s.trash("/Dropbox", Stop.NEVER));
            SourceContract.write(s, "/Dropbox/a.txt", new byte[] {1}, false);
            Check.fails(Kind.DENIED, () -> s.move("/Dropbox/a.txt", "/a.txt", Stop.NEVER));
            Check.fails(Kind.DENIED, () -> s.move("/Dropbox", "/pCloud/Dropbox", Stop.NEVER));
            Check.fails(Kind.DENIED, () -> s.copyInside("/Dropbox/a.txt", "/a.txt", Stop.NEVER));
            Check.same(null, s.stat("/nobody", Stop.NEVER));
            Check.same(null, s.stat("/nobody/a.txt", Stop.NEVER));
            Check.fails(Kind.NOT_FOUND, () -> names(s, "/nobody"));
            Check.same(null, s.space("/", Stop.NEVER));
            Check.same("/", s.volume("/"));
        });
    }

    @Test
    public void movesNothingBetweenServices() throws Exception {
        all((s, a, server) -> {
            SourceContract.write(s, "/Dropbox/a.txt", new byte[] {1}, false);
            Check.fails(Kind.UNSUPPORTED, () -> s.move("/Dropbox/a.txt", "/pCloud/a.txt", Stop.NEVER));
            Check.same(false, s.copyInside("/Dropbox/a.txt", "/pCloud/a.txt", Stop.NEVER));
            Check.same(false, s.copyInside("/Dropbox", "/pCloud/Dropbox", Stop.NEVER));
            Check.same(1, names(s, "/Dropbox").size());
        });
    }

    @Test
    public void namesAnAccountAsTheUserLikes() throws Exception {
        all((s, a, server) -> {
            SourceContract.write(s, "/OneDrive/a.txt", new byte[] {1}, false);
            s.move("/OneDrive", "/Work", Stop.NEVER);
            Check.same(Arrays.asList("Google Drive", "Dropbox", "Work", "pCloud"), names(s, "/"));
            Check.same(new byte[] {1}, SourceContract.read(s, "/Work/a.txt"));
            s.move("/Work", "/WORK", Stop.NEVER);
            Check.fails(Kind.EXISTS, () -> s.move("/WORK", "/pCloud", Stop.NEVER));
            Check.fails(Kind.NOT_FOUND, () -> SourceContract.read(s, "/OneDrive/a.txt"));
            String note = s.trash("/WORK/a.txt", Stop.NEVER);
            a.signOut(a.named("WORK"), Stop.NEVER);
            Check.fails(Kind.NOT_FOUND, () -> s.restore(note, Stop.NEVER));
        });
    }
}
