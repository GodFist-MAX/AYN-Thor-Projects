package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What a move into a vault deletes, and what it never does. */
public class OriginalTest {
    private static final char[] PASSWORD = "five green kites".toCharArray();

    private final File place = Check.folder();
    private final FileSource device = new DeviceSource("device", "Storage", place, null);

    /** An unlocked vault that the app knows, as after the user has opened it. */
    private VaultSource open(String name) throws IOException {
        File f = new File(place, name);
        Check.that(f.mkdir(), name);
        Vault.create(new FolderDisk(f), PASSWORD, SlowKeyTest.QUICK, "What this is").close();
        VaultSource v = new VaultSource("vault-original-" + name, f);
        Check.that(v.unlock(PASSWORD, null), "the password");
        Sources.put(v);
        return v;
    }

    /** Moves something into a vault in the same steps as the queue: copy, compare, remove the original. Returns what stayed. */
    private static List<String> move(FileSource from, String path, VaultSource to, String folder, Original original) throws IOException {
        List<String> stayed = new ArrayList<>();
        try (Closeable busy = to.busy()) {
            // The whole list comes first. So what the move itself adds to the vault isn't on it.
            List<FileItem> all = new ArrayList<>();
            collect(from, from.stat(path, Stop.NEVER), all);
            String above = FilePath.parent(path);
            for (FileItem i : all) {
                String target = FilePath.clean(folder + "/" + i.path.substring(above.length()));
                if (i.folder) {
                    to.makeFolder(target, Stop.NEVER);
                    continue;
                }
                byte[] data = SourceContract.read(from, i.path);
                SourceContract.write(to, target, data, false);
                Check.same(data, SourceContract.read(to, target), target);
                remove(from, i, original, stayed);
            }
            for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).folder) remove(from, all.get(i), original, stayed);
        }
        return stayed;
    }

    private static void remove(FileSource from, FileItem i, Original original, List<String> stayed) throws IOException {
        try {
            original.remove(from, i, Stop.NEVER);
        } catch (SourceException e) {
            stayed.add(i.path);
        }
    }

    private static void collect(FileSource s, FileItem i, List<FileItem> out) throws IOException {
        out.add(i);
        if (i.folder) for (FileItem in : SourceContract.list(s, i.path).values()) collect(s, in, out);
    }

    /** Every file in a folder with its bytes. */
    private static Map<String, byte[]> files(FileSource s, String folder) throws IOException {
        List<FileItem> all = new ArrayList<>();
        collect(s, s.stat(folder, Stop.NEVER), all);
        Map<String, byte[]> files = new TreeMap<>();
        for (FileItem i : all) if (!i.folder) files.put(i.path, SourceContract.read(s, i.path));
        return files;
    }

    private static void same(Map<String, byte[]> wanted, FileSource s) throws IOException {
        for (Map.Entry<String, byte[]> f : wanted.entrySet()) Check.same(f.getValue(), SourceContract.read(s, f.getKey()), f.getKey());
    }

    private static void fill(VaultSource v) throws IOException {
        v.makeFolder("/Letters", Stop.NEVER);
        v.makeFolder("/Empty", Stop.NEVER);
        SourceContract.write(v, "/Letters/one.txt", SourceContract.bytes(300, 1), false);
        SourceContract.write(v, "/two.bin", SourceContract.bytes(150_000, 2), false);
    }

    /** The vault would be empty and without its key after that, with everything in it lost. */
    @Test
    public void anOpenVaultNeverGoesIntoItself() throws IOException {
        for (boolean card : new boolean[] {false, true}) {
            VaultSource v = open(card ? "On a card" : "Inside");
            fill(v);
            Map<String, byte[]> before = files(v, "/");
            Map<String, byte[]> pieces = files(device, "/" + v.name());
            try {
                move(device, "/" + v.name(), v, "/", new Original(f -> card));
                v.lock();
                Check.that(v.unlock(PASSWORD, null), "the password still opens it");
                same(before, v);
                same(pieces, device);
            } finally {
                Sources.drop(v.id());
            }
        }
    }

    /** With root, the storage also has other paths, such as /data/media. There are no plain files behind those. */
    @Test
    public void alsoNotByAnotherPath() throws IOException {
        VaultSource v = open("Inside");
        fill(v);
        Map<String, byte[]> pieces = files(device, "/Inside");
        FileSource root = (FileSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {FileSource.class}, (self, method, values) -> {
            try {
                return method.getName().equals("file") ? null : method.invoke(device, values);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
        try {
            move(root, "/Inside", v, "/", new Original(f -> false));
            same(pieces, device);
        } finally {
            Sources.drop(v.id());
        }
    }

    /** The vault's own pieces stay. What else is in the folder around it, or got into the vault's folder by mistake, can go. */
    @Test
    public void whatIsAroundItCanGo() throws IOException {
        device.makeFolder("/Papers", Stop.NEVER);
        VaultSource v = open("Papers/Inside");
        fill(v);
        Map<String, byte[]> pieces = files(device, "/Papers/Inside");
        byte[] note = SourceContract.bytes(99, 3), lost = SourceContract.bytes(88, 4);
        SourceContract.write(device, "/Papers/note.txt", note, false);
        SourceContract.write(device, "/Papers/Inside/lost.txt", lost, false);
        try {
            List<String> stayed = move(device, "/Papers", v, "/", new Original(f -> false));
            same(pieces, device);
            Check.same(null, device.stat("/Papers/note.txt", Stop.NEVER));
            Check.same(null, device.stat("/Papers/Inside/lost.txt", Stop.NEVER));
            Check.same(note, SourceContract.read(v, "/Papers/note.txt"));
            Check.same(lost, SourceContract.read(v, "/Papers/Inside/lost.txt"));
            Check.that(stayed.containsAll(pieces.keySet()), "what stayed: " + stayed);
        } finally {
            Sources.drop(v.id());
        }
    }

    /** A locked vault is only files, and those can go into another vault. */
    @Test
    public void aLockedVaultCanGoIntoAnother() throws IOException {
        VaultSource a = open("a"), b = open("b");
        fill(a);
        a.lock();
        Map<String, byte[]> pieces = files(device, "/a");
        try {
            Check.same(Arrays.asList(), move(device, "/a", b, "/", new Original(f -> false)));
            Check.same(null, device.stat("/a", Stop.NEVER));
            same(pieces, b);
        } finally {
            Sources.drop(a.id());
            Sources.drop(b.id());
        }
    }

    /** Somebody can lock the vault "now" while a move into it still works. Then it isn't open any more, but it is the same vault. */
    @Test
    public void lockedInTheMiddleItStaysToo() throws IOException {
        VaultSource v = open("Inside");
        Original original = new Original(f -> false);
        try (Closeable busy = v.busy()) {
            v.lock();
            Check.fails(Kind.DENIED, () -> original.remove(device, device.stat("/Inside/vault.key", Stop.NEVER), Stop.NEVER));
        } finally {
            Sources.drop(v.id());
        }
        original.remove(device, device.stat("/Inside/vault.key", Stop.NEVER), Stop.NEVER);
        Check.same(null, device.stat("/Inside/vault.key", Stop.NEVER));
    }

    @Test
    public void knowsThePiecesByTheirPlace() {
        for (String s : new String[] {"/a/vault.key", "/a/vault-copy.key", "/a/READ ME.txt", "/a/.nomedia", "/a/data", "/a/new", "/a/new/x", "/a/data/x", "/a/data/x/y"}) {
            Check.same("/a", Vault.home(s), s);
            Check.same("/", Vault.home(s.substring(2)), s.substring(2));
        }
        for (String s : new String[] {"/", "/a", "/a/b", "/a/note.txt", "/a/b/c/d", "/a/data/x/y/z", "/a/new/x/y"}) Check.same(null, Vault.home(s), s);
    }
}
