package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.OneThing;

import java.util.Locale;
import java.util.Random;

/** What makes a folder one thing, and how somebody asks a place for it. */
public class OneThingTest {
    private static boolean file(String path, long size) {
        return OneThing.marks(FileItem.file(path, size, 0));
    }

    private static boolean folder(String path) {
        return OneThing.marks(FileItem.folder(path, 0));
    }

    @Test
    public void keys() {
        for (String name : new String[]{"vault.key", "VAULT.KEY", "vault-ab2cdefg.key", "vault (2).key", "Vault-ab2cdefg (1).Key", "vault.old.key"}) {
            Check.that(file("/" + name, Place.KEY) && file("/a/b/" + name, Place.KEY), name);
            Check.that(!folder("/a/" + name), name + " as a folder");
            for (long size : new long[]{-1, 0, 167, 169, 100_000}) Check.that(!file("/a/" + name, size), name + " with " + size + " bytes");
        }
        for (String name : new String[]{"my vault.key", ".vault.key", "vault.key.txt", "vault.keys", "vaul.key", "vaultkey", "vault", ".key", "readme.txt"}) {
            Check.that(!file("/a/" + name, Place.KEY), name);
        }
    }

    @Test
    public void pieces() {
        Random random = new Random(7);
        byte[] bytes = new byte[16];
        for (int i = 0; i < 2000; i++) {
            random.nextBytes(bytes);
            String name = Place.piece(bytes);
            Check.that(folder("/Safe/data/" + name) && folder("/DATA/" + name), name + " as a folder");
            Check.that(file("/Safe/new/" + name, 5) && file("/New/" + name, 0), name + " as a file");
            Check.that(!file("/Safe/data/" + name, 5) && !folder("/Safe/new/" + name), name + " the other way round");
            Check.that(!folder("/" + name) && !file("/" + name, 5) && !folder("/Safe/data 2/" + name) && !folder("/data/x/" + name) && !file("/new/x/" + name, 5), name + " elsewhere");
        }
        String name = Place.piece(1), most = name.substring(0, 25);
        for (String other : new String[]{most, name + "a", name.toUpperCase(Locale.ROOT), "0" + name.substring(1), most + "b", most + "2", most + ".", "a folder with twenty-six l", "counterrevolutionarynesses"}) {
            Check.that(!folder("/data/" + other) && !file("/new/" + other, 5), other);
        }
    }

    @Test
    public void asksThePlace() throws Exception {
        Place p = new Place("one");
        String one = Place.piece(1), in = "/data/" + one + "/x";
        p.file("/Safe/vault.key", Place.KEY).file("/Safe" + in + "/1", 10).file("/Old/vault-abcdefgh.key", Place.KEY);
        p.file("/Half" + in + "/1", 10).file("/Half/new/" + Place.piece(2), 10).file("/Other/vault.key", 169).folder("/Other/data/none").file("/file", Place.KEY);
        Check.that(OneThing.is(p, "/Safe", Stop.NEVER) && p.looks.isEmpty(), "the usual name needs no list");
        for (String f : new String[]{"/Old", "/Safe/data", "/Half/data", "/Half/new"}) Check.that(OneThing.is(p, f, Stop.NEVER), f);
        for (String f : new String[]{"/", "/Half", "/Half/data/" + one, "/Half" + in, "/Other", "/Other/data", "/file", "/nowhere", "/nowhere/data"}) Check.that(!OneThing.is(p, f, Stop.NEVER), f);
        Check.same("/Safe", OneThing.around(p, "/Safe" + in, Stop.NEVER));
        Check.same("/Half/data", OneThing.around(p, "/Half" + in, Stop.NEVER));
        Check.same("/Half/new", OneThing.around(p, "/Half/new", Stop.NEVER));
        for (String f : new String[]{"/Half", "/Other/data/none", "/nowhere/at/all", "/"}) Check.same(null, OneThing.around(p, f, Stop.NEVER));

        // Whoever can't look doesn't say no.
        p.denied.add("/Half/data");
        Check.fails(SourceException.Kind.DENIED, () -> OneThing.is(p, "/Half/data", Stop.NEVER));
        p.closed = SourceException.Kind.OFFLINE;
        Check.fails(SourceException.Kind.OFFLINE, () -> OneThing.is(p, "/Half", Stop.NEVER));
    }
}
