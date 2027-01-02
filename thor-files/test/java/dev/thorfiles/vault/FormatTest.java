package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** The format stays what VAULT.md says: for each later version of the app, and for a program that knows only that page. */
public class FormatTest {
    private static final String PASSWORD = "Grüße an 東京";
    /** The same one from a keyboard that gives the accents as signs of their own, and a space that doesn't break. */
    private static final String TYPED = "Gru\u0308ße an\u00a0東京";
    private static final long NEW_YEAR = 1_767_225_600_000L;
    private static final int FOLDER = -1;
    /** What {@link #fill} puts into a vault. A file's size also decides what is in it and its date. */
    private static final Map<String, Integer> THERE = new TreeMap<>();

    static {
        THERE.put("/nothing.txt", 0);
        THERE.put("/one piece.bin", 61_424);
        THERE.put("/two pieces.bin", 61_425);
        THERE.put("/Bücher", FOLDER);
        THERE.put("/Bücher/a folder with nothing in it", FOLDER);
        THERE.put("/Bücher/2026", FOLDER);
        THERE.put("/Bücher/2026/東京 🗼.txt", 5);
        THERE.put("/Bücher/2026/" + String.join("", Collections.nCopies(25, "long name ")) + ".txt", 2);
    }

    /** Some files are written where they belong. The others come from elsewhere, so they have two labels to choose from. */
    private static void fill(FileSource s) throws IOException {
        for (Map.Entry<String, Integer> e : THERE.entrySet()) {
            String path = e.getKey();
            int size = e.getValue();
            if (size == FOLDER) {
                s.makeFolder(path, Stop.NEVER);
                continue;
            }
            String first = size % 2 == 0 ? path : "/draft";
            try (FileSink out = s.write(first, size, false, Stop.NEVER)) {
                out.setTime(time(size));
                out.write(contents(size));
                out.commit();
            }
            if (!first.equals(path)) s.move(first, path, Stop.NEVER);
        }
    }

    private static byte[] contents(int size) {
        return SourceContract.bytes(size, size);
    }

    private static long time(int size) {
        return NEW_YEAR + size * 1000L;
    }

    /** What test/files/vault/version1.zip was made with. */
    static File make(File folder) throws IOException {
        Check.that(folder.mkdir(), "folder");
        Vault.create(new FolderDisk(folder), PASSWORD.toCharArray(), SlowKeyTest.QUICK, "What this is").close();
        VaultSource s = new VaultSource("vault-1", folder);
        Check.that(s.unlock(PASSWORD.toCharArray(), null), "the password");
        fill(s);
        s.lock();
        return folder;
    }

    private static File versionOne() throws IOException {
        File to = new File(Check.folder(), "version 1");
        try (ZipFile zip = new ZipFile(Check.sample("vault/version1.zip"))) {
            for (Enumeration<? extends ZipEntry> all = zip.entries(); all.hasMoreElements(); ) {
                ZipEntry e = all.nextElement();
                File f = new File(to, e.getName());
                Files.createDirectories((e.isDirectory() ? f : f.getParentFile()).toPath());
                if (e.isDirectory()) continue;
                try (InputStream in = zip.getInputStream(e)) {
                    Files.copy(in, f.toPath());
                }
            }
        }
        return to;
    }

    @Test
    public void opensAVaultOfVersionOne() throws IOException {
        VaultSource s = new VaultSource("vault-1", versionOne());
        Check.that(!s.unlock("Grusse an 東京".toCharArray(), null), "a wrong password");
        Check.that(s.unlock(TYPED.toCharArray(), null), "the password");
        compare(s);
        Check.that(s.check((path, bytes, of) -> { }, Stop.NEVER).whole(), "whole");

        SourceContract.write(s, "/Bücher/new.txt", contents(9), false);
        s.move("/one piece.bin", "/Bücher/one piece.bin", Stop.NEVER);
        s.lock();
        Check.that(s.unlock(PASSWORD.toCharArray(), null), "the password again");
        Check.same(contents(9), SourceContract.read(s, "/Bücher/new.txt"));
        Check.same(contents(61_424), SourceContract.read(s, "/Bücher/one piece.bin"));
        s.lock();
    }

    private static void compare(VaultSource s) throws IOException {
        Map<String, Integer> found = new TreeMap<>();
        collect(s, "/", found);
        Check.same(THERE, found);
    }

    private static void collect(VaultSource s, String folder, Map<String, Integer> found) throws IOException {
        for (FileItem i : SourceContract.list(s, folder).values()) {
            String path = FilePath.join(folder, i.name);
            found.put(path, i.folder ? FOLDER : (int) i.size);
            if (i.folder) {
                collect(s, path, found);
            } else {
                Check.same(contents((int) i.size), SourceContract.read(s, path), path);
                Check.same(time((int) i.size), i.modified, path);
            }
        }
    }

    /** dev/vault_reader.py. Where no Python with "cryptography" 44 is at hand, this only says so. PYTHON names another one. */
    @Test(seconds = 60)
    public void anotherProgramReadsIt() throws Exception {
        File out = new File(Check.folder(), "out");
        String said = read(versionOne(), TYPED, out);
        if (said == null) return;
        Check.that(said.contains("5 files in 3 folders"), said);
        compare(out);

        File today = make(new File(Check.folder(), "today")), again = new File(Check.folder(), "again");
        Check.that(read(today, PASSWORD, again).startsWith("0 "), "a vault of this version");
        compare(again);

        said = read(today, "Grusse an 東京", new File(Check.folder(), "not this"));
        Check.same("1 This is not the password of this vault.", said);

        // One byte in the second of the two pieces, and a key file that is gone.
        File big = null;
        for (File folder : new File(today, "data").listFiles()) {
            for (File f : folder.listFiles()) if (f.length() > Contents.sealedSize(61_424)) big = f;
        }
        byte[] b = Files.readAllBytes(big.toPath());
        b[65_536] ^= 1;
        Files.write(big.toPath(), b);
        Check.that(new File(today, Vault.KEY).delete(), "the key file");
        File rest = new File(Check.folder(), "rest");
        said = read(today, PASSWORD, rest);
        Check.that(said.startsWith("1 ") && said.contains("5 files in 3 folders") && said.contains("Not whole: two pieces.bin: is damaged. 1 byte of 61425"), said);
        Check.that(new File(rest, "one piece.bin").exists() && !new File(rest, "two pieces.bin").exists(), "only what is whole keeps its name");
        byte[] left = contents(61_425);
        left[61_424] = 0;
        Check.same(left, Files.readAllBytes(new File(rest, "two pieces (damaged).bin").toPath()));
    }

    private static void compare(File out) throws IOException {
        for (Map.Entry<String, Integer> e : THERE.entrySet()) {
            File f = new File(out, e.getKey());
            int size = e.getValue();
            Check.same(size == FOLDER, f.isDirectory(), e.getKey());
            if (size == FOLDER) continue;
            Check.same(contents(size), Files.readAllBytes(f.toPath()), e.getKey());
            Check.same(time(size), f.lastModified(), e.getKey());
        }
    }

    /** How the program ended and what it said. Null if it can't run here. */
    private static String read(File vault, String password, File to) throws Exception {
        File program = new File("dev/vault_reader.py");
        String python = System.getenv("PYTHON");
        Process p;
        try {
            if (!program.exists()) throw new IOException("there is no " + program);
            p = new ProcessBuilder(Arrays.asList(python == null ? "python3" : python, program.getPath(), vault.getPath(), to.getPath()))
                    .redirectErrorStream(true).start();
        } catch (IOException e) {
            System.out.println("      Not tried: " + e.getMessage());
            return null;
        }
        p.getOutputStream().write((password + "\n").getBytes(StandardCharsets.UTF_8));
        p.getOutputStream().close();
        String said = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        int end = p.waitFor();
        if (said.contains("pip install")) {
            System.out.println("      Not tried: " + said);
            return null;
        }
        return end + " " + said;
    }
}
