package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.util.List;
import java.util.Locale;

/** Folders whose files only work together: no rule takes anything out of one or puts anything in. */
public class VaultsTest {
    /** A vault with all that is in one, and files beside it that a rule may have. */
    private static void vault(World w, String folder) throws Exception {
        for (String n : World.list("vault.key", "vault-copy.key", "READ ME.txt", ".nomedia", "data/7f2c/Qm9vdA", "data/a01b/7hYx", "new/8Jk2")) w.file(folder + "/" + n);
    }

    private static String closed(String folder) {
        return folder + ": A vault. Its files only work together.";
    }

    @Test
    public void leavesAVaultAlone() throws Exception {
        try (World w = new World()) {
            vault(w, "/Documents/Private");
            w.file("/Documents/a.txt");
            w.file("/Documents/Private papers/b.txt");
            List<String> before = w.tree();
            Rule r = w.rule("/Documents", "/Old");
            r.deep = true;
            Plan p = w.plan(r);
            Check.same(World.list("/Documents/a.txt -> /Old/a.txt", "/Documents/Private papers/b.txt -> /Old/b.txt"), World.go(p));
            Check.same(World.list(closed("/Documents/Private")), World.closed(p));
            Check.same(0, p.stay.size());
            Check.same(2, w.run(w.on(r)).done);
            before.removeAll(World.list("/Documents/a.txt", "/Documents/Private papers/b.txt"));
            Check.same(before, w.tree().subList(0, before.size()));

            // Right in the vault, or in the folders with its pieces.
            for (String from : World.list("/Documents/Private", "/Documents/Private/data", "/Documents/Private/data/7f2c", "/Documents/Private/new")) {
                for (Rule.Act act : Rule.Act.values()) {
                    Rule in = w.rule(from, act == Rule.Act.SORT ? null : "/Old");
                    in.act = act;
                    in.by = Rule.By.ENDING;
                    in.deep = true;
                    if (act == Rule.Act.SORT) Check.same(Vaults.refuses(in.from), Runner.wrong(in));
                    else Check.same(World.list(closed(from)) + "[]", World.closed(w.plan(in)) + "" + World.go(w.plan(in)));
                }
            }
        }
    }

    /** What a vault looks like with other apps, and with a name that somebody has typed in capitals. */
    @Test
    public void knowsOtherVaults() throws Exception {
        for (String key : World.list("vault.key", "vault-copy.key", "VAULT.KEY", "vault.cryptomator", "masterkey.cryptomator", "gocryptfs.conf", ".encfs6.xml", "cryfs.config")) {
            try (World w = new World()) {
                w.file("/A/Safe/" + key);
                w.file("/A/Safe/d/XY/one.c9r");
                w.file("/A/b.txt");
                Rule r = w.rule("/A", "/B");
                r.deep = true;
                Check.same(World.list("/A/b.txt -> /B/b.txt"), World.go(w.plan(r)), key);
                Check.same(World.list(closed("/A/Safe")), World.closed(w.plan(r)), key);
                // On some storages, a name in capitals is another one.
                if (w.source().stat("/A/Safe/" + key.toLowerCase(Locale.ROOT), Stop.NEVER) == null) continue;
                Check.same(World.list(closed("/A/Safe/d/XY")), World.closed(w.plan(w.rule("/A/Safe/d/XY", "/B"))), key);
            }
        }
        try (World w = new World()) {
            // A folder can be called like a key, and "data" alone says nothing.
            w.file("/A/vault.key/a.txt");
            w.file("/A/data/b.txt");
            Rule r = w.rule("/A", "/B");
            r.deep = true;
            Check.same(World.list("/A/data/b.txt -> /B/b.txt", "/A/vault.key/a.txt -> /B/a.txt"), World.go(w.plan(r)));
            Check.same(1, w.plan(w.rule("/A/data", "/B")).go.size());
        }
    }

    @Test
    public void putsNothingIntoAVault() throws Exception {
        try (World w = new World()) {
            vault(w, "/Safe");
            vault(w, "/Sorted/txt");
            for (String n : World.list("/A/a.txt", "/A/b.jpg")) w.file(n);
            String no = "“Safe” is a vault, and its files only work together. So a rule can't put anything in there.";
            Check.same(no, Runner.wrong(w.rule("/A", "/Safe")));
            Check.same(no, Check.fails(SourceException.Kind.UNSUPPORTED, () -> w.plan(w.rule("/A", "/Safe"))).getMessage());
            Check.same(no.replace("Safe", "a01b"), Runner.wrong(w.rule("/A", "/Safe/data/a01b")));
            Check.same(null, Runner.wrong(w.rule("/A", "/Safer")));

            // One of its subfolders is one. The others work.
            Rule r = w.rule("/A", "/Sorted");
            r.by = Rule.By.ENDING;
            Plan p = w.plan(r);
            Check.same(World.list("/A/b.jpg -> /Sorted/jpg/b.jpg"), World.go(p));
            Check.same(World.list("/A/a.txt: " + no.replace("Safe", "txt")), World.stay(p));
        }
    }
}
